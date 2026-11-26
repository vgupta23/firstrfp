import { render, screen, waitFor, within } from '@testing-library/react';
import { ThemeProvider } from '../theme/ThemeProvider';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { authValue, WithAuth } from '../auth/testUtils';
import { routerFuture } from '../routerFuture';
import * as rfisApi from '../api/rfis';
import type { AuditEntry, Rfi, RfiVersion, StaffResponse } from '../api/rfis';
import { AuditTimeline } from '../components/AuditTimeline';
import ResponseViewer from '../components/ResponseViewer';
import { RfiList } from './RfiList';
import { RfiResponses } from './RfiResponses';
import * as client from '../api/client';
import * as saver from '../components/saveBlob';

vi.mock('../api/client', async (orig) => {
  const real = await orig<typeof import('../api/client')>();
  return { ...real, apiBlob: vi.fn() };
});
vi.mock('../components/saveBlob', () => ({ saveBlob: vi.fn() }));

vi.mock('../api/rfis', async (orig) => {
  const real = await orig<typeof import('../api/rfis')>();
  return { ...real, listRfis: vi.fn(), listResponses: vi.fn(), listVersions: vi.fn(), getRfi: vi.fn(), getHistory: vi.fn() };
});

const EVIL = '<img src=x onerror=alert(1)>';

const survey = (title: string) => JSON.stringify({ elements: [{ type: 'text', name: 'q1', title }] });
const version = (id: string, no: number, title: string): RfiVersion => ({
  id,
  versionNo: no,
  approvedAt: '2026-01-01T00:00:00Z',
  surveyJson: survey(title),
});
const response = (id: string, vendorName: string, versionId: string, answers: object): StaffResponse => ({
  id,
  rfiId: 'r1',
  vendorId: `v-${id}`,
  vendorName,
  versionId,
  submittedJson: JSON.stringify(answers),
  submittedAt: '2026-02-01T10:00:00Z',
  updatedAt: '2026-02-02T10:00:00Z',
});
const entry = (seq: number, action: string, actorId: string | null): AuditEntry => ({
  seq,
  at: '2026-03-0' + seq + 'T10:00:00Z',
  actorId,
  action,
  detail: null,
});

function wrap(ui: React.ReactNode, roles: string[] = ['legal_role'], path = '/rfis/r1/responses') {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <WithAuth value={authValue(roles)}>
      <QueryClientProvider client={qc}>
        <ThemeProvider><MemoryRouter future={routerFuture} initialEntries={[path]}>
          <Routes>
            <Route path="/rfis/:id/responses" element={ui} />
            <Route path="/rfis" element={ui} />
          </Routes>
        </MemoryRouter></ThemeProvider>
      </QueryClientProvider>
    </WithAuth>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(rfisApi.listVersions).mockResolvedValue([version('ver1', 1, 'Question one')]);
  vi.mocked(rfisApi.getRfi).mockResolvedValue({ id: 'r1', rfiNumber: 'RFI-2026-0007' } as Rfi);
});

describe('RfiResponses', () => {
  it('lists_oneRowPerVendor_withCompanyName', async () => {
    vi.mocked(rfisApi.listResponses).mockResolvedValue([
      response('a', 'Acme Ltd', 'ver1', { q1: 'x' }),
      response('b', 'Globex GmbH', 'ver1', { q1: 'y' }),
    ]);
    wrap(<RfiResponses />);
    expect(await screen.findByText('Acme Ltd')).toBeInTheDocument();
    expect(screen.getByText('Globex GmbH')).toBeInTheDocument();
    expect(screen.getAllByRole('row')).toHaveLength(3); // header + one per vendor
    expect(rfisApi.listResponses).toHaveBeenCalledWith('r1');
  });

  it('shows the empty state', async () => {
    vi.mocked(rfisApi.listResponses).mockResolvedValue([]);
    wrap(<RfiResponses />);
    expect(await screen.findByText('No responses yet')).toBeInTheDocument();
  });

  it('shows an error state', async () => {
    vi.mocked(rfisApi.listResponses).mockRejectedValue(new Error('boom'));
    wrap(<RfiResponses />);
    expect(await screen.findByRole('alert')).toHaveTextContent('boom');
  });

  it('expands a row into a read-only view using the version the vendor answered', async () => {
    const user = userEvent.setup();
    vi.mocked(rfisApi.listVersions).mockResolvedValue([
      version('ver1', 1, 'Old wording'),
      version('ver2', 2, 'New wording'),
    ]);
    vi.mocked(rfisApi.listResponses).mockResolvedValue([response('a', 'Acme Ltd', 'ver1', { q1: 'my answer' })]);
    wrap(<RfiResponses />);
    await user.click(await screen.findByRole('button', { name: /view response from acme ltd/i }));
    expect(await screen.findByText('Old wording')).toBeInTheDocument();
    expect(screen.queryByText('New wording')).toBeNull();
    const input = await screen.findByDisplayValue('my answer');
    expect(input).toHaveAttribute('readonly');
  });

  it('says so when the answered version is missing', async () => {
    const user = userEvent.setup();
    vi.mocked(rfisApi.listResponses).mockResolvedValue([response('a', 'Acme Ltd', 'gone', {})]);
    wrap(<RfiResponses />);
    await user.click(await screen.findByRole('button', { name: /view response/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/not available/);
  });
});

describe('RfiResponses export', () => {
  it('hides the export buttons when there are no responses', async () => {
    vi.mocked(rfisApi.listResponses).mockResolvedValue([]);
    wrap(<RfiResponses />);
    await screen.findByText('No responses yet');
    expect(screen.queryByRole('button', { name: /export/i })).toBeNull();
  });

  it('falls back to a plain filename when the RFI number is unavailable', async () => {
    const user = userEvent.setup();
    vi.mocked(rfisApi.getRfi).mockRejectedValue(new Error('nope'));
    vi.mocked(client.apiBlob).mockResolvedValue(new Blob(['x']));
    vi.mocked(rfisApi.listResponses).mockResolvedValue([response('a', 'Acme Ltd', 'ver1', {})]);
    wrap(<RfiResponses />);
    await user.click(await screen.findByRole('button', { name: 'Export CSV' }));
    await waitFor(() => expect(saver.saveBlob).toHaveBeenCalled());
    expect(vi.mocked(saver.saveBlob).mock.calls[0]![1]).toMatch(/^responses-\d{8}\.csv$/);
  });

  it('exports csv and excel through apiBlob and saves the file', async () => {
    const user = userEvent.setup();
    const blob = new Blob(['x']);
    vi.mocked(client.apiBlob).mockResolvedValue(blob);
    vi.mocked(rfisApi.listResponses).mockResolvedValue([response('a', 'Acme Ltd', 'ver1', {})]);
    wrap(<RfiResponses />);
    await user.click(await screen.findByRole('button', { name: 'Export CSV' }));
    await waitFor(() => expect(saver.saveBlob).toHaveBeenCalledTimes(1));
    expect(client.apiBlob).toHaveBeenLastCalledWith('/api/rfis/r1/responses/export?format=csv');
    expect(vi.mocked(saver.saveBlob).mock.calls[0]![0]).toBe(blob);
    expect(vi.mocked(saver.saveBlob).mock.calls[0]![1]).toMatch(/^RFI-2026-0007-responses-\d{8}\.csv$/);
    await user.click(screen.getByRole('button', { name: 'Export Excel' }));
    await waitFor(() => expect(saver.saveBlob).toHaveBeenCalledTimes(2));
    expect(client.apiBlob).toHaveBeenLastCalledWith('/api/rfis/r1/responses/export?format=xlsx');
    expect(vi.mocked(saver.saveBlob).mock.calls[1]![1]).toMatch(/\.xlsx$/);
  });

  it('disables both buttons while downloading and announces it', async () => {
    const user = userEvent.setup();
    let done: (b: Blob) => void = () => {};
    vi.mocked(client.apiBlob).mockReturnValue(new Promise<Blob>((r) => (done = r)));
    vi.mocked(rfisApi.listResponses).mockResolvedValue([response('a', 'Acme Ltd', 'ver1', {})]);
    wrap(<RfiResponses />);
    await user.click(await screen.findByRole('button', { name: 'Export CSV' }));
    expect(screen.getByRole('button', { name: 'Export CSV' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Export Excel' })).toBeDisabled();
    expect(screen.getByRole('status')).toHaveTextContent(/preparing/i);
    done(new Blob(['x']));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Export CSV' })).toBeEnabled());
  });

  it('shows the curated message on 409', async () => {
    const user = userEvent.setup();
    vi.mocked(client.apiBlob).mockRejectedValue(new client.ApiError(409, 'Too many responses to export at once', true));
    vi.mocked(rfisApi.listResponses).mockResolvedValue([response('a', 'Acme Ltd', 'ver1', {})]);
    wrap(<RfiResponses />);
    await user.click(await screen.findByRole('button', { name: 'Export Excel' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Too many responses to export at once');
    expect(saver.saveBlob).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: 'Export Excel' })).toBeEnabled();
  });
});

describe('ResponseViewer', () => {
  it('renders malicious titles and answers as literal text through createSafeModel', async () => {
    const json = JSON.stringify({
      completedHtml: EVIL,
      elements: [{ type: 'comment', name: 'q1', title: EVIL }],
    });
    const { container } = render(<ResponseViewer surveyJson={json} answersJson={JSON.stringify({ q1: EVIL })} />, {
      wrapper: ThemeProvider,
    });
    expect(await screen.findByDisplayValue(EVIL)).toBeInTheDocument();
    expect(container.textContent).toContain(EVIL);
    expect(container.querySelector('img')).toBeNull();
    expect(container.querySelector('script')).toBeNull();
  });
});

describe('AuditTimeline', () => {
  it('timeline_showsActionsInOrder', async () => {
    vi.mocked(rfisApi.getHistory).mockResolvedValue([
      entry(1, 'RFI_CREATED', '11111111-aaaa-bbbb-cccc-000000000000'),
      entry(2, 'RFI_SUBMITTED', '22222222-aaaa-bbbb-cccc-000000000000'),
      entry(3, 'RFI_APPROVED', null),
    ]);
    wrap(<AuditTimeline rfiId="r1" />);
    const items = await screen.findAllByRole('listitem');
    expect(items.map((li) => within(li).getByText(/^RFI_/).textContent)).toEqual([
      'RFI_CREATED',
      'RFI_SUBMITTED',
      'RFI_APPROVED',
    ]);
    expect(items[0]).toHaveTextContent('by 11111111');
    expect(items[2]).toHaveTextContent('by system');
    expect(items[0]!.querySelector('time')).toHaveAttribute('dateTime', '2026-03-01T10:00:00Z');
  });

  it('shows an error when history fails', async () => {
    vi.mocked(rfisApi.getHistory).mockRejectedValue(new Error('nope'));
    wrap(<AuditTimeline rfiId="r1" />);
    expect(await screen.findByRole('alert')).toHaveTextContent('nope');
  });
});

describe('Responses link visibility', () => {
  const mk = (id: string, status: Rfi['status']): Rfi => ({
    id,
    rfiNumber: `RFI-${id}`,
    title: `T ${status}`,
    description: null,
    status,
    createdBy: 'u',
    surveyJson: null,
    createdAt: '2026-01-01T00:00:00Z',
    closeAt: null,
    lastReturnComment: null,
  });

  it.each([['sme_role'], ['legal_role'], ['admin_role']])('%s sees links only for PUBLISHED and CLOSED', async (role) => {
    vi.mocked(rfisApi.listRfis).mockResolvedValue([
      mk('1', 'DRAFT'),
      mk('2', 'APPROVED'),
      mk('3', 'PUBLISHED'),
      mk('4', 'CLOSED'),
    ]);
    wrap(<RfiList />, [role], '/rfis');
    await screen.findByText('T PUBLISHED');
    expect(screen.getAllByRole('link', { name: /^responses for/i }).map((a) => a.getAttribute('href'))).toEqual([
      '/rfis/3/responses',
      '/rfis/4/responses',
    ]);
  });

  it('hides links from non-staff roles', async () => {
    vi.mocked(rfisApi.listRfis).mockResolvedValue([mk('3', 'PUBLISHED')]);
    wrap(<RfiList />, ['vendor_role'], '/rfis');
    await screen.findByText('T PUBLISHED');
    expect(screen.queryByRole('link', { name: /responses/i })).toBeNull();
  });
});
