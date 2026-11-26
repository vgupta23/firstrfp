import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../api/addenda';
import type { Addendum, AddendumStatus, VendorAddendum } from '../api/addenda';
import { ApiError } from '../api/client';
import { rfiKeys } from '../api/rfis';
import { vendorKeys } from '../api/vendor';
import * as attachments from '../api/attachments';
import { AddendumPanel, VendorAddenda } from './AddendumPanel';
import { formatLocal } from './formatDate';
import { saveBlob } from './saveBlob';

vi.mock('../api/addenda', async (orig) => ({
  ...(await orig<typeof import('../api/addenda')>()),
  listAddenda: vi.fn(),
  listVendorAddenda: vi.fn(),
  createAddendum: vi.fn(),
  updateAddendum: vi.fn(),
  submitAddendum: vi.fn(),
  approveAddendum: vi.fn(),
  returnAddendum: vi.fn(),
  deleteAddendum: vi.fn(),
  uploadAddendumAttachment: vi.fn(),
  deleteAddendumAttachment: vi.fn(),
}));
vi.mock('../api/attachments', async (orig) => ({
  ...(await orig<typeof import('../api/attachments')>()),
  downloadAttachment: vi.fn(),
}));
vi.mock('./saveBlob', () => ({ saveBlob: vi.fn() }));

const EVIL = '<img src=x onerror=alert(1)>';

const add = (n: number, status: AddendumStatus, over: Partial<Addendum> = {}): Addendum => ({
  id: `a${n}`,
  rfiId: 'r1',
  number: n,
  title: `Title ${n}`,
  body: `Body ${n}`,
  newCloseAt: null,
  status,
  createdBy: 'user-1',
  returnComment: null,
  createdAt: '2026-02-01T10:00:00Z',
  submittedAt: null,
  publishedAt: status === 'PUBLISHED' ? '2026-02-02T10:00:00Z' : null,
  publishedBy: null,
  attachments: [],
  ...over,
});

const vend = (n: number, over: Partial<VendorAddendum> = {}): VendorAddendum => ({
  number: n,
  title: `Title ${n}`,
  body: `Body ${n}`,
  newCloseAt: null,
  publishedAt: `2026-02-0${n}T10:00:00Z`,
  attachments: [],
  ...over,
});

function client() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  vi.spyOn(qc, 'invalidateQueries');
  return qc;
}

function renderStaff(props: { isOwner?: boolean; isLegal?: boolean; rfiStatus?: 'PUBLISHED' | 'CLOSED' } = {}) {
  const qc = client();
  render(
    <QueryClientProvider client={qc}>
      <AddendumPanel
        rfiId="r1"
        rfiStatus={props.rfiStatus ?? 'PUBLISHED'}
        isOwner={props.isOwner ?? false}
        isLegal={props.isLegal ?? false}
      />
    </QueryClientProvider>,
  );
  return qc;
}

function renderVendor(closeAt: string | null = '2026-03-01T00:00:00Z') {
  const qc = client();
  render(
    <QueryClientProvider client={qc}>
      <VendorAddenda rfiId="r1" closeAt={closeAt} />
    </QueryClientProvider>,
  );
  return qc;
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(api.listAddenda).mockResolvedValue([]);
  vi.mocked(api.listVendorAddenda).mockResolvedValue([]);
});

describe('AddendumPanel (staff)', () => {
  it('ownerSme_canCreate_withOptionalDeadline', async () => {
    vi.mocked(api.createAddendum).mockResolvedValue(add(1, 'DRAFT'));
    const user = userEvent.setup();
    renderStaff({ isOwner: true });
    await user.type(await screen.findByLabelText('Title'), 'Clarification');
    await user.type(screen.getByLabelText('Text'), 'Line one');
    await user.type(screen.getByLabelText(/new response deadline/i), '2030-05-01T10:00');
    await user.click(screen.getByRole('button', { name: /create addendum/i }));
    await waitFor(() => expect(api.createAddendum).toHaveBeenCalledTimes(1));
    const [id, input] = vi.mocked(api.createAddendum).mock.calls[0]!;
    expect(id).toBe('r1');
    expect(input.title).toBe('Clarification');
    expect(input.body).toBe('Line one');
    expect(input.newCloseAt).toBe(new Date('2030-05-01T10:00').toISOString());
  });

  it('create_requiresTitleAndBody_noRequest', async () => {
    const user = userEvent.setup();
    renderStaff({ isOwner: true });
    await user.click(await screen.findByRole('button', { name: /create addendum/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/title and text are required/i);
    expect(api.createAddendum).not.toHaveBeenCalled();
  });

  it.each([
    ['legal', { isLegal: true }],
    ['non-owner SME', { isOwner: false }],
    ['closed RFI', { isOwner: true, rfiStatus: 'CLOSED' as const }],
  ])('%s_cannotCreate', async (_name, props) => {
    renderStaff(props);
    expect(await screen.findByRole('region', { name: 'Addenda' })).toBeInTheDocument();
    await waitFor(() => expect(api.listAddenda).toHaveBeenCalled());
    expect(screen.queryByRole('button', { name: /create addendum/i })).toBeNull();
  });

  it('owner_draft_submitsDeletesAndSeesReturnComment', async () => {
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'DRAFT', { returnComment: 'Please clarify section 2' })]);
    vi.mocked(api.submitAddendum).mockResolvedValue(add(1, 'LEGAL_REVIEW'));
    vi.mocked(api.deleteAddendum).mockResolvedValue(undefined);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    const user = userEvent.setup();
    renderStaff({ isOwner: true });
    expect(await screen.findByText(/please clarify section 2/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^approve/i })).toBeNull();
    await user.click(screen.getByRole('button', { name: /submit for legal review/i }));
    await waitFor(() => expect(api.submitAddendum).toHaveBeenCalledWith('a1'));
    await user.click(screen.getByRole('button', { name: /delete draft/i }));
    expect(confirm).toHaveBeenCalled();
    await waitFor(() => expect(api.deleteAddendum).toHaveBeenCalledWith('a1'));
    confirm.mockRestore();
  });

  it('owner_canEditDraft', async () => {
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'DRAFT')]);
    vi.mocked(api.updateAddendum).mockResolvedValue(add(1, 'DRAFT'));
    const user = userEvent.setup();
    renderStaff({ isOwner: true });
    await user.click(await screen.findByRole('button', { name: /^edit addendum 1/i }));
    const title = screen.getByLabelText('Title');
    expect(title).toHaveValue('Title 1');
    await user.clear(title);
    await user.type(title, 'Changed');
    await user.click(screen.getByRole('button', { name: /save changes/i }));
    await waitFor(() => expect(api.updateAddendum).toHaveBeenCalledTimes(1));
    expect(vi.mocked(api.updateAddendum).mock.calls[0]![1].title).toBe('Changed');
  });

  it('owner_inReview_hasNoActions', async () => {
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'LEGAL_REVIEW')]);
    renderStaff({ isOwner: true });
    expect(await screen.findByRole('heading', { level: 3, name: 'Addendum 1: Title 1' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /submit|delete|approve|return|edit/i })).toBeNull();
  });

  it('legal_approvesWithConfirm_andRefreshesRfi', async () => {
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'LEGAL_REVIEW', { newCloseAt: '2030-01-01T00:00:00Z' })]);
    vi.mocked(api.approveAddendum).mockResolvedValue(add(1, 'PUBLISHED'));
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
    const user = userEvent.setup();
    const qc = renderStaff({ isLegal: true });
    expect(await screen.findByText(new RegExp(formatLocal('2030-01-01T00:00:00Z')))).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /submit|delete|edit/i })).toBeNull();
    await user.click(screen.getByRole('button', { name: /^approve addendum 1/i }));
    expect(api.approveAddendum).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: /^approve addendum 1/i }));
    await waitFor(() => expect(api.approveAddendum).toHaveBeenCalledWith('a1'));
    await waitFor(() => expect(qc.invalidateQueries).toHaveBeenCalledWith({ queryKey: rfiKeys.detail('r1') }));
    confirm.mockRestore();
  });

  it('legal_return_requiresComment', async () => {
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'LEGAL_REVIEW')]);
    vi.mocked(api.returnAddendum).mockResolvedValue(add(1, 'DRAFT'));
    const user = userEvent.setup();
    renderStaff({ isLegal: true });
    await user.click(await screen.findByRole('button', { name: /^return addendum 1/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/comment is required/i);
    expect(api.returnAddendum).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText(/comment for the author/i), 'Needs numbers');
    await user.click(screen.getByRole('button', { name: /^return addendum 1/i }));
    await waitFor(() => expect(api.returnAddendum).toHaveBeenCalledWith('a1', 'Needs numbers'));
  });

  it('showsServerRefusal_curated409', async () => {
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'LEGAL_REVIEW')]);
    vi.mocked(api.approveAddendum).mockRejectedValue(new ApiError(409, 'RFI is no longer open', true));
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    const user = userEvent.setup();
    renderStaff({ isLegal: true });
    await user.click(await screen.findByRole('button', { name: /^approve addendum 1/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('RFI is no longer open');
  });

  it('rendersTitleAndBodyAsText_neverMarkup', async () => {
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'PUBLISHED', { title: EVIL, body: `${EVIL}\nsecond line` })]);
    const { container } = { container: document.body };
    renderStaff({ isLegal: true });
    await screen.findByRole('heading', { level: 3, name: `Addendum 1: ${EVIL}` });
    expect(container.querySelector('img')).toBeNull();
    const body = container.querySelector('.addendum-body')!;
    expect(body.textContent).toContain(EVIL);
    expect(body.textContent).toContain('second line');
  });

  it('attachments_ownerUploadsAndDeletesOnDraft_othersOnlyDownload', async () => {
    const file = { id: 'f1', name: 'Plan.pdf', size: 2048, contentType: 'application/pdf', createdAt: '2026-02-01T10:00:00Z' };
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'DRAFT', { attachments: [file] })]);
    vi.mocked(api.uploadAddendumAttachment).mockResolvedValue(file);
    vi.mocked(api.deleteAddendumAttachment).mockResolvedValue(undefined);
    vi.mocked(attachments.downloadAttachment).mockResolvedValue(new Blob(['x']));
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    const user = userEvent.setup();
    renderStaff({ isOwner: true });
    await user.upload(await screen.findByLabelText(/add a file to addendum 1/i),
      new File(['%PDF-1.7'], 'new.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /^upload to addendum 1/i }));
    await waitFor(() => expect(api.uploadAddendumAttachment).toHaveBeenCalledTimes(1));
    expect(vi.mocked(api.uploadAddendumAttachment).mock.calls[0]![0]).toBe('a1');
    await user.click(screen.getByRole('button', { name: 'Delete Plan.pdf' }));
    await waitFor(() => expect(api.deleteAddendumAttachment).toHaveBeenCalledWith('a1', 'f1'));
    await user.click(screen.getByRole('button', { name: 'Download Plan.pdf' }));
    await waitFor(() => expect(saveBlob).toHaveBeenCalled());
  });

  it('attachments_legalSeesNoUploadControls', async () => {
    const file = { id: 'f1', name: 'Plan.pdf', size: 2048, contentType: 'application/pdf', createdAt: '2026-02-01T10:00:00Z' };
    vi.mocked(api.listAddenda).mockResolvedValue([add(1, 'LEGAL_REVIEW', { attachments: [file] })]);
    renderStaff({ isLegal: true });
    expect(await screen.findByRole('button', { name: 'Download Plan.pdf' })).toBeInTheDocument();
    expect(screen.queryByLabelText(/add a file/i)).toBeNull();
    expect(screen.queryByRole('button', { name: /^delete plan/i })).toBeNull();
  });
});

describe('VendorAddenda', () => {
  it('rendersNothing_whenNoAddenda', async () => {
    renderVendor();
    await waitFor(() => expect(api.listVendorAddenda).toHaveBeenCalled());
    expect(screen.queryByRole('region', { name: 'Addenda' })).toBeNull();
  });

  it('listsNewestFirst_withVisibleNotice_andPlainTextBody', async () => {
    vi.mocked(api.listVendorAddenda).mockResolvedValue([
      vend(1, { body: 'Older' }),
      vend(2, { title: EVIL, body: `${EVIL}\nline two`, newCloseAt: '2026-04-01T09:00:00Z' }),
    ]);
    const { container } = { container: document.body };
    renderVendor();
    const region = await screen.findByRole('region', { name: 'Addenda' });
    expect(within(region).getByRole('status')).toHaveTextContent('2 addenda published');
    const headings = within(region).getAllByRole('heading', { level: 3 });
    expect(headings[0]).toHaveTextContent(`Addendum 2: ${EVIL}`);
    expect(headings[1]).toHaveTextContent('Addendum 1: Title 1');
    expect(container.querySelector('img')).toBeNull();
    const bodies = container.querySelectorAll('.addendum-body');
    expect(bodies[0]!.textContent).toBe(`${EVIL}\nline two`);
    expect(within(region).getByText(new RegExp(`New response deadline: ${formatLocal('2026-04-01T09:00:00Z')}`))).toBeInTheDocument();
    expect(within(region).getByText(formatLocal('2026-02-02T10:00:00Z'))).toBeInTheDocument();
    expect(within(region).queryByRole('button', { name: /approve|return|edit|delete|submit/i })).toBeNull();
  });

  it('singularNotice', async () => {
    vi.mocked(api.listVendorAddenda).mockResolvedValue([vend(1)]);
    renderVendor();
    expect(await screen.findByRole('status')).toHaveTextContent('1 addendum published');
  });

  it('attachments_downloadViaAuthenticatedBlob', async () => {
    const file = { id: 'f9', name: 'Plan.pdf', size: 2048, contentType: 'application/pdf', createdAt: '2026-02-01T10:00:00Z' };
    vi.mocked(api.listVendorAddenda).mockResolvedValue([vend(1, { attachments: [file] })]);
    const blob = new Blob(['x']);
    vi.mocked(attachments.downloadAttachment).mockResolvedValue(blob);
    const user = userEvent.setup();
    renderVendor();
    await user.click(await screen.findByRole('button', { name: 'Download Plan.pdf' }));
    await waitFor(() => expect(saveBlob).toHaveBeenCalledWith(blob, 'Plan.pdf'));
    expect(attachments.downloadAttachment).toHaveBeenCalledWith('f9');
  });

  it('newerDeadline_refetchesRfi', async () => {
    vi.mocked(api.listVendorAddenda).mockResolvedValue([vend(1, { newCloseAt: '2026-04-01T09:00:00Z' })]);
    const qc = renderVendor('2026-03-01T00:00:00Z');
    await waitFor(() => expect(qc.invalidateQueries).toHaveBeenCalledWith({ queryKey: vendorKeys.rfi('r1') }));
  });

  it('sameOrEarlierDeadline_doesNotRefetch', async () => {
    vi.mocked(api.listVendorAddenda).mockResolvedValue([vend(1, { newCloseAt: '2026-03-01T00:00:00Z' })]);
    const qc = renderVendor('2026-03-01T00:00:00Z');
    await screen.findByRole('region', { name: 'Addenda' });
    expect(qc.invalidateQueries).not.toHaveBeenCalled();
  });
});
