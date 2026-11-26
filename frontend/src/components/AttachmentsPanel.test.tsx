import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/client';
import * as api from '../api/attachments';
import type { AttachmentInfo } from '../api/attachments';
import { AttachmentsPanel } from './AttachmentsPanel';
import * as saver from './saveBlob';

vi.mock('../api/attachments', async (orig) => ({
  ...(await orig<typeof import('../api/attachments')>()),
  listRfiAttachments: vi.fn(),
  uploadRfiAttachment: vi.fn(),
  deleteRfiAttachment: vi.fn(),
  downloadAttachment: vi.fn(),
}));
vi.mock('./saveBlob', () => ({ saveBlob: vi.fn() }));

const att = (id: string, name: string, size = 2048): AttachmentInfo => ({
  id,
  name,
  size,
  contentType: 'application/pdf',
  createdAt: '2026-01-01T00:00:00Z',
});

function renderPanel(canEdit: boolean) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <AttachmentsPanel rfiId="r1" canEdit={canEdit} />
    </QueryClientProvider>,
  );
}

const pdf = (name = 'spec.pdf') => new File(['%PDF-1.7'], name, { type: 'application/pdf' });

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(api.listRfiAttachments).mockResolvedValue([att('a1', 'Scope <b>doc</b>.pdf', 1536), att('a2', 'Prices.xlsx', 5 * 1024 * 1024)]);
});

describe('AttachmentsPanel', () => {
  it('lists files with human sizes, as text', async () => {
    renderPanel(false);
    const list = await screen.findByRole('list', { name: 'Attached files' });
    const items = within(list).getAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(items[0]).toHaveTextContent('Scope <b>doc</b>.pdf');
    expect(items[0]).toHaveTextContent('(1.5 KB)');
    expect(items[1]).toHaveTextContent('(5.0 MB)');
    expect(list.querySelector('b')).toBeNull();
  });

  it('read-only for non-editors: no upload and no delete', async () => {
    renderPanel(false);
    await screen.findByRole('list', { name: 'Attached files' });
    expect(screen.queryByLabelText(/Add a file/)).toBeNull();
    expect(screen.queryByRole('button', { name: /Delete/ })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Upload' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Download Prices.xlsx' })).toBeInTheDocument();
  });

  it('shows an empty state', async () => {
    vi.mocked(api.listRfiAttachments).mockResolvedValue([]);
    renderPanel(true);
    expect(await screen.findByText('No attachments.')).toBeInTheDocument();
  });

  it('uploads the chosen file and refreshes the list', async () => {
    const user = userEvent.setup();
    vi.mocked(api.uploadRfiAttachment).mockResolvedValue(att('a3', 'spec.pdf'));
    renderPanel(true);
    await screen.findByRole('list', { name: 'Attached files' });
    const file = pdf();
    await user.upload(screen.getByLabelText(/Add a file/), file);
    await user.click(screen.getByRole('button', { name: 'Upload' }));
    await waitFor(() => expect(api.uploadRfiAttachment).toHaveBeenCalledWith('r1', file));
    expect(await screen.findByText('Uploaded spec.pdf.')).toBeInTheDocument();
    await waitFor(() => expect(api.listRfiAttachments).toHaveBeenCalledTimes(2));
  });

  it('rejects an unsupported type or an oversized file before any request', async () => {
    const user = userEvent.setup({ applyAccept: false });
    renderPanel(true);
    await screen.findByRole('list', { name: 'Attached files' });
    await user.upload(screen.getByLabelText(/Add a file/), new File(['MZ'], 'setup.exe', { type: 'application/octet-stream' }));
    await user.click(screen.getByRole('button', { name: 'Upload' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Only PDF, DOC, DOCX, XLS, XLSX, CSV, PNG and JPG');
    const big = pdf('big.pdf');
    Object.defineProperty(big, 'size', { value: 25 * 1024 * 1024 + 1 });
    await user.upload(screen.getByLabelText(/Add a file/), big);
    await user.click(screen.getByRole('button', { name: 'Upload' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('larger than 25 MB');
    await user.click(screen.getByRole('button', { name: 'Upload' }));
    expect(api.uploadRfiAttachment).not.toHaveBeenCalled();
  });

  it('asks the user to choose a file first', async () => {
    const user = userEvent.setup();
    renderPanel(true);
    await screen.findByRole('list', { name: 'Attached files' });
    await user.click(screen.getByRole('button', { name: 'Upload' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Choose a file to upload.');
  });

  it.each([
    [400, 'The file was rejected because it contains malware'],
    [503, 'File scanning is temporarily unavailable, please try again later'],
    [400, 'An RFI can have at most 20 attachments'],
  ])('shows the server message for a %i upload failure', async (status, message) => {
    const user = userEvent.setup();
    vi.mocked(api.uploadRfiAttachment).mockRejectedValue(new ApiError(status, message, true));
    renderPanel(true);
    await screen.findByRole('list', { name: 'Attached files' });
    await user.upload(screen.getByLabelText(/Add a file/), pdf());
    await user.click(screen.getByRole('button', { name: 'Upload' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
  });

  it('a 409 explains the RFI can no longer be changed', async () => {
    const user = userEvent.setup();
    vi.mocked(api.uploadRfiAttachment).mockRejectedValue(new ApiError(409, 'x', true));
    renderPanel(true);
    await screen.findByRole('list', { name: 'Attached files' });
    await user.upload(screen.getByLabelText(/Add a file/), pdf());
    await user.click(screen.getByRole('button', { name: 'Upload' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('can no longer be changed');
  });

  it('delete asks for confirmation first', async () => {
    const user = userEvent.setup();
    vi.mocked(api.deleteRfiAttachment).mockResolvedValue(undefined);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
    renderPanel(true);
    await screen.findByRole('list', { name: 'Attached files' });
    await user.click(screen.getByRole('button', { name: 'Delete Prices.xlsx' }));
    expect(confirm).toHaveBeenCalledWith('Delete the attachment "Prices.xlsx"?');
    expect(api.deleteRfiAttachment).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: 'Delete Prices.xlsx' }));
    await waitFor(() => expect(api.deleteRfiAttachment).toHaveBeenCalledWith('r1', 'a2'));
    expect(await screen.findByText('Deleted Prices.xlsx.')).toBeInTheDocument();
    confirm.mockRestore();
  });

  it('downloads through the authenticated client and saves the blob', async () => {
    const user = userEvent.setup();
    const blob = new Blob(['x']);
    vi.mocked(api.downloadAttachment).mockResolvedValue(blob);
    renderPanel(false);
    await user.click(await screen.findByRole('button', { name: 'Download Prices.xlsx' }));
    await waitFor(() => expect(saver.saveBlob).toHaveBeenCalledWith(blob, 'Prices.xlsx'));
    expect(api.downloadAttachment).toHaveBeenCalledWith('a2');
  });

  it('shows download failures', async () => {
    const user = userEvent.setup();
    vi.mocked(api.downloadAttachment).mockRejectedValue(new ApiError(404, 'Attachment not found', true));
    renderPanel(false);
    await user.click(await screen.findByRole('button', { name: 'Download Prices.xlsx' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Attachment not found');
  });

  it('shows a list failure', async () => {
    vi.mocked(api.listRfiAttachments).mockRejectedValue(new ApiError(404, 'RFI not found', true));
    renderPanel(false);
    expect(await screen.findByRole('alert')).toHaveTextContent('RFI not found');
  });

  it('disables uploading at 20 attachments', async () => {
    vi.mocked(api.listRfiAttachments).mockResolvedValue(Array.from({ length: 20 }, (_, i) => att(`a${i}`, `f${i}.pdf`)));
    renderPanel(true);
    await screen.findByRole('list', { name: 'Attached files' });
    expect(screen.getByLabelText(/Add a file/)).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Upload' })).toBeDisabled();
  });
});
