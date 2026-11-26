import { render, screen, waitFor, within } from '@testing-library/react';
import { ThemeProvider } from '../../theme/ThemeProvider';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../../App';
import { ApiError } from '../../api/client';
import * as vendorApi from '../../api/vendor';
import * as attachmentsApi from '../../api/attachments';
import * as addendaApi from '../../api/addenda';
import * as clarApi from '../../api/clarifications';
import { saveBlob } from '../../components/saveBlob';
import type { ResponseSummary, VendorProfile, VendorRfi, VendorStatus } from '../../api/vendor';
import { authValue, WithAuth } from '../../auth/testUtils';
import { formatLocal } from '../../components/formatDate';
import { routerFuture } from '../../routerFuture';

vi.mock('../../api/vendor', async (orig) => ({
  ...(await orig<typeof import('../../api/vendor')>()),
  getVendorProfile: vi.fn(),
  updateVendorProfile: vi.fn(),
  uploadVendorDocument: vi.fn(),
  listVendorRfis: vi.fn(),
  getVendorRfi: vi.fn(),
  getVendorResponse: vi.fn(),
  getVendorResponseDetail: vi.fn(),
  saveVendorResponse: vi.fn(),
  submitVendorResponse: vi.fn(),
  withdrawVendorResponse: vi.fn(),
  listVendorResponses: vi.fn(),
}));

vi.mock('../../api/attachments', async (orig) => ({
  ...(await orig<typeof import('../../api/attachments')>()),
  listRfiAttachments: vi.fn(() => Promise.resolve([])),
  downloadAttachment: vi.fn(),
  uploadResponseFile: vi.fn(),
}));

vi.mock('../../api/addenda', async (orig) => ({
  ...(await orig<typeof import('../../api/addenda')>()),
  listVendorAddenda: vi.fn(() => Promise.resolve([])),
}));

vi.mock('../../api/clarifications', async (orig) => ({
  ...(await orig<typeof import('../../api/clarifications')>()),
  // the section hides itself on error, which keeps the survey's textbox the only one on the page
  listVendorClarifications: vi.fn(() => Promise.reject(new Error('not under test'))),
}));
vi.mock('../../components/saveBlob', () => ({ saveBlob: vi.fn() }));

const EVIL = '<img src=x onerror=alert(1)>';

const profile = (status: VendorStatus, over: Partial<VendorProfile> = {}): VendorProfile => ({
  id: 'v1',
  legalName: 'Acme Ltd',
  dba: null,
  contactEmail: 'cora@acme.example',
  entityType: 'LLC',
  taxIdLast4: '6789',
  duns: null,
  yearEstablished: 2001,
  employeeRange: '11-50',
  naics: null,
  website: null,
  addresses: {
    registeredAddress: { line1: '1 Main St', city: 'Springfield', state: 'IL', postalCode: '62701', country: 'US' },
  },
  owners: [{ name: 'Ann Owner', title: 'CEO', ownershipPercent: 60 }],
  competentAuthority: { firstName: 'Cora', lastName: 'Authority', title: 'CFO', phone: '+1 555 0100' },
  status,
  decisionNote: null,
  documents: [],
  ...over,
});

const rfi = (over: Partial<VendorRfi> = {}): VendorRfi => ({
  id: 'r1',
  rfiNumber: 'RFI-2026-001',
  title: 'Cloud hosting',
  description: null,
  surveyJson: JSON.stringify({ elements: [{ type: 'text', name: 'q1', title: 'Your name' }] }),
  closeAt: '2099-12-31T17:30:00Z',
  status: 'PUBLISHED',
  ...over,
});

const summary = (id: string, status: ResponseSummary['rfiStatus']): ResponseSummary => ({
  rfiId: id,
  rfiNumber: `RFI-${id}`,
  title: `Title ${id}`,
  rfiStatus: status,
  status: 'DRAFT',
  submittedAt: null,
  updatedAt: '2026-02-02T10:00:00Z',
});

function renderAt(path: string, status: VendorStatus = 'QUALIFIED', over: Partial<VendorProfile> = {}) {
  vi.mocked(vendorApi.getVendorProfile).mockResolvedValue(profile(status, over));
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <WithAuth value={authValue(['vendor_role'])}>
      <QueryClientProvider client={qc}>
        <ThemeProvider><MemoryRouter future={routerFuture} initialEntries={[path]}>
          <AppRoutes />
        </MemoryRouter></ThemeProvider>
      </QueryClientProvider>
    </WithAuth>,
  );
}

const nav = () => screen.getByRole('navigation', { name: 'Main' });

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(vendorApi.listVendorResponses).mockResolvedValue([]);
  vi.mocked(vendorApi.listVendorRfis).mockResolvedValue([]);
  vi.mocked(vendorApi.getVendorResponse).mockResolvedValue(null);
  vi.mocked(addendaApi.listVendorAddenda).mockResolvedValue([]);
});

describe('vendor shell', () => {
  it.each(['REGISTERED', 'DOCS_SUBMITTED', 'QUALIFIED', 'REJECTED', 'EXPIRED'] as const)(
    'landing_isDashboard_forEveryVendorStatus (%s)',
    async (status) => {
      renderAt('/', status);
      expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
      expect(within(nav()).getByRole('link', { name: 'Dashboard' })).toHaveAttribute('href', '/vendor');
    },
  );

  it('nav_activeRfisDisabled_untilQualified_andEnabledAfter', async () => {
    const { unmount } = renderAt('/vendor', 'DOCS_SUBMITTED');
    await screen.findByRole('heading', { name: 'Dashboard' });
    const links = within(nav()).getAllByRole('link').map((a) => a.textContent);
    expect(links).toEqual(['Dashboard', 'Vetting & Profile']);
    const disabled = within(nav()).getByText('Active RFIs');
    expect(disabled).toHaveAttribute('aria-disabled', 'true');
    expect(disabled).toHaveAttribute('title', 'Available once you are qualified');
    expect(disabled.closest('a')).toBeNull();
    const hint = document.getElementById(disabled.getAttribute('aria-describedby')!);
    expect(hint).toHaveTextContent('Available once you are qualified');
    unmount();

    renderAt('/vendor', 'QUALIFIED');
    const link = await within(nav()).findByRole('link', { name: 'Active RFIs' });
    expect(link).toHaveAttribute('href', '/vendor/rfis');
    expect(link).not.toHaveAttribute('aria-disabled');
  });

  it.each(['/vendor/rfis', '/vendor/rfis/r1'])('activeRfisUrl_redirectsToDashboard_whenNotQualified (%s)', async (path) => {
    renderAt(path, 'REGISTERED');
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(vendorApi.listVendorRfis).not.toHaveBeenCalled();
    expect(vendorApi.getVendorRfi).not.toHaveBeenCalled();
  });
});

describe('Dashboard', () => {
  it('Dashboard_showsDeadlineCountdown', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2026-06-01T00:00:00Z'));
    try {
      vi.mocked(vendorApi.listVendorRfis).mockResolvedValue([
        rfi({ id: 'soon', rfiNumber: 'RFI-SOON', closeAt: '2026-06-03T03:30:00Z' }),
        rfi({ id: 'gone', rfiNumber: 'RFI-GONE', closeAt: '2026-05-31T00:00:00Z' }),
      ]);
      renderAt('/vendor');
      const list = await screen.findByRole('list', { name: 'Open RFIs' });
      const [soon, gone] = within(list).getAllByRole('listitem');
      expect(soon).toHaveTextContent('closes in 2 days 3 h');
      expect(soon).toHaveTextContent(formatLocal('2026-06-03T03:30:00Z'));
      expect(gone).toHaveTextContent('closed');
    } finally {
      vi.useRealTimers();
    }
  });

  it.each([
    ['REGISTERED', /complete your profile and upload your nda and credit-check documents/i],
    ['DOCS_SUBMITTED', /under review by legal/i],
    ['QUALIFIED', /you are qualified/i],
    ['EXPIRED', /your qualification has expired — upload new nda and credit-check documents/i],
  ] as const)('banner for %s', async (status, text) => {
    renderAt('/vendor', status);
    expect(await screen.findByText(text)).toBeInTheDocument();
  });

  it('dashboard_listsRespondedRfis_withStatus_andEmptyStateOtherwise', async () => {
    const { unmount } = renderAt('/vendor');
    expect(await screen.findByText(/you have not responded to any rfi yet/i)).toBeInTheDocument();
    unmount();

    vi.mocked(vendorApi.listVendorResponses).mockResolvedValue([
      summary('1', 'PUBLISHED'),
      { ...summary('2', 'CLOSED'), status: 'SUBMITTED', submittedAt: '2026-02-01T10:00:00Z' },
    ]);
    renderAt('/vendor');
    const rows = await screen.findAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(within(rows[1]!).getByText('RFI-1')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('Title 1')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('Published')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('Draft')).toBeInTheDocument();
    expect(within(rows[1]!).getByRole('link', { name: /edit response/i })).toHaveAttribute('href', '/vendor/rfis/1');
    expect(within(rows[2]!).getByText('Closed')).toBeInTheDocument();
    expect(within(rows[2]!).getByText(`Submitted ${formatLocal('2026-02-01T10:00:00Z')}`)).toBeInTheDocument();
    expect(within(rows[2]!).getByRole('link', { name: /view response/i })).toHaveAttribute('href', '/vendor/responses/2');
  });

  it('REJECTED banner shows Legal note and links to Vetting & Profile', async () => {
    renderAt('/vendor', 'REJECTED', { decisionNote: 'Credit check unreadable' });
    expect(await screen.findByText(/credit check unreadable/i)).toBeInTheDocument();
    const banner = screen.getByText(/credit check unreadable/i).closest('.banner') as HTMLElement;
    expect(within(banner).getByRole('link', { name: /vetting & profile/i })).toHaveAttribute('href', '/vendor/profile');
  });
});

describe('Vetting & Profile', () => {
  it('profile_showsStatusAndRejectionNote', async () => {
    renderAt('/vendor/profile', 'REJECTED', { decisionNote: 'Please resubmit a signed NDA' });
    expect(await screen.findByText(/please resubmit a signed nda/i)).toBeInTheDocument();
    expect(screen.getByText('Rejected')).toBeInTheDocument();
    expect(screen.getByText('•••• 6789')).toBeInTheDocument();
    expect(screen.queryByText(/12-3456789/)).toBeNull();
    expect(screen.getByLabelText(/^Legal business name/)).toBeEnabled();
  });

  it('edit form is disabled with an explanation when QUALIFIED', async () => {
    renderAt('/vendor/profile', 'QUALIFIED');
    const name = await screen.findByLabelText(/^Legal business name/);
    expect(name).toBeDisabled();
    expect(screen.getByText(/can no longer be edited/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /save profile/i })).toBeNull();
  });

  it('saves the profile edit via PUT without tax ID or email', async () => {
    vi.mocked(vendorApi.updateVendorProfile).mockResolvedValue(profile('REGISTERED'));
    const user = userEvent.setup();
    renderAt('/vendor/profile', 'REGISTERED');
    const name = await screen.findByLabelText(/^Legal business name/);
    await user.clear(name);
    await user.type(name, 'Acme Inc');
    await user.click(screen.getByRole('button', { name: /save profile/i }));
    await waitFor(() => expect(vendorApi.updateVendorProfile).toHaveBeenCalledTimes(1));
    const sent = vi.mocked(vendorApi.updateVendorProfile).mock.calls[0]![0];
    expect(sent.legalName).toBe('Acme Inc');
    expect(sent).not.toHaveProperty('taxId');
    expect(sent.competentAuthority).not.toHaveProperty('email');
  });

  it('shows NDA and credit check requirement status and uploaded documents', async () => {
    renderAt('/vendor/profile', 'DOCS_SUBMITTED', {
      documents: [
        {
          id: 'd1',
          docType: 'NDA',
          fileName: 'nda.pdf',
          contentType: 'application/pdf',
          sizeBytes: 10,
          uploadedAt: '2026-02-02T10:00:00Z',
          current: true,
        },
      ],
    });
    expect(await screen.findByText('nda.pdf')).toBeInTheDocument();
    expect(screen.getByText(/NDA: ✓ uploaded/)).toBeInTheDocument();
    expect(screen.getByText(/credit check: missing/i)).toBeInTheDocument();
  });

  it('upload sends multipart fields type and file for an allowed file', async () => {
    vi.mocked(vendorApi.uploadVendorDocument).mockResolvedValue({} as vendorApi.VendorDocument);
    const user = userEvent.setup();
    renderAt('/vendor/profile', 'REGISTERED');
    await screen.findByLabelText(/^Legal business name/);
    await user.selectOptions(screen.getByLabelText(/document type/i), 'CREDIT_CHECK');
    const file = new File(['%PDF-1.4'], 'credit.pdf', { type: 'application/pdf' });
    await user.upload(screen.getByLabelText(/^file/i), file);
    await user.click(screen.getByRole('button', { name: /^upload$/i }));
    await waitFor(() => expect(vendorApi.uploadVendorDocument).toHaveBeenCalledWith('CREDIT_CHECK', file));
  });

  it.each([
    ['wrong extension', new File(['%PDF-1.4'], 'run.exe', { type: 'application/pdf' }), /only pdf, png or jpg/i],
    ['empty file type', new File(['%PDF-1.4'], 'a.pdf', { type: '' }), /genuine pdf, png or jpg/i],
    ['wrong magic bytes', new File(['MZ not a pdf'], 'a.pdf', { type: 'application/pdf' }), /genuine pdf, png or jpg/i],
    ['png named as pdf', new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])], 'a.pdf', { type: 'application/pdf' }), /genuine/i],
  ])('rejects %s client-side', async (_n, file, message) => {
    const user = userEvent.setup({ applyAccept: false });
    renderAt('/vendor/profile', 'REGISTERED');
    await screen.findByLabelText(/^Legal business name/);
    await user.upload(screen.getByLabelText(/^file/i), file);
    await user.click(screen.getByRole('button', { name: /^upload$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
    expect(vendorApi.uploadVendorDocument).not.toHaveBeenCalled();
  });

  it('rejects a too-large file client-side', async () => {
    const user = userEvent.setup({ applyAccept: false });
    renderAt('/vendor/profile', 'REGISTERED');
    await screen.findByLabelText(/^Legal business name/);
    const big = new File(['%PDF-1.4'], 'big.pdf', { type: 'application/pdf' });
    Object.defineProperty(big, 'size', { value: 10 * 1024 * 1024 + 1 });
    await user.upload(screen.getByLabelText(/^file/i), big);
    await user.click(screen.getByRole('button', { name: /^upload$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/10 MB/);
    expect(vendorApi.uploadVendorDocument).not.toHaveBeenCalled();
  });

  it.each([
    ['curated 400 message', new ApiError(400, 'File exceeds the 10 MB limit', true), /file exceeds the 10 mb limit/i],
    ['generic 400', new ApiError(400, 'Bad Request', false), /rejected: it must be a genuine pdf, png or jpg/i],
    ['413', new ApiError(413, 'Payload Too Large', false), /larger than 10 MB/],
  ])('maps a %s from the server', async (_n, error, message) => {
    vi.mocked(vendorApi.uploadVendorDocument).mockRejectedValue(error);
    const user = userEvent.setup();
    renderAt('/vendor/profile', 'REGISTERED');
    await screen.findByLabelText(/^Legal business name/);
    await user.upload(screen.getByLabelText(/^file/i), new File(['%PDF-1.4'], 'a.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /^upload$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
  });
});

describe('Response history', () => {
  const detail = (over: Partial<vendorApi.OwnResponseDetail> = {}): vendorApi.OwnResponseDetail => ({
    rfiId: '2',
    rfiNumber: 'RFI-2',
    title: 'Old RFI',
    rfiStatus: 'CLOSED',
    closeAt: null,
    versionId: 'ver',
    versionNo: 1,
    surveyJson: JSON.stringify({ elements: [{ type: 'text', name: 'q1', title: 'Your name' }] }),
    answersJson: JSON.stringify({ q1: 'Cora' }),
    status: 'SUBMITTED',
    submittedAt: '2026-02-01T10:00:00Z',
    updatedAt: '2026-02-02T10:00:00Z',
    ...over,
  });

  it('closed RFI row opens the read-only view of the frozen response', async () => {
    vi.mocked(vendorApi.listVendorResponses).mockResolvedValue([summary('2', 'CLOSED')]);
    vi.mocked(vendorApi.getVendorResponseDetail).mockResolvedValue(detail());
    const user = userEvent.setup();
    renderAt('/vendor');
    await user.click(await screen.findByRole('link', { name: /view response/i }));
    expect(await screen.findByDisplayValue('Cora')).toHaveAttribute('readonly');
    expect(vendorApi.getVendorResponseDetail).toHaveBeenCalledWith('2');
    expect(vendorApi.getVendorRfi).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: /^save$/i })).toBeNull();
  });

  it.each(['EXPIRED', 'REJECTED'] as const)('%s vendor can still open history (even for a published RFI)', async (status) => {
    vi.mocked(vendorApi.listVendorResponses).mockResolvedValue([summary('2', 'PUBLISHED')]);
    vi.mocked(vendorApi.getVendorResponseDetail).mockResolvedValue(detail({ rfiStatus: 'PUBLISHED' }));
    const user = userEvent.setup();
    renderAt('/vendor', status);
    const link = await screen.findByRole('link', { name: /view response/i });
    expect(link).toHaveAttribute('href', '/vendor/responses/2');
    await user.click(link);
    expect(await screen.findByDisplayValue('Cora')).toBeInTheDocument();
  });

  it('qualified vendor with a published RFI goes to the edit page', async () => {
    vi.mocked(vendorApi.listVendorResponses).mockResolvedValue([summary('2', 'PUBLISHED')]);
    renderAt('/vendor', 'QUALIFIED');
    expect(await screen.findByRole('link', { name: /edit response/i })).toHaveAttribute('href', '/vendor/rfis/2');
  });

  it('renders a malicious title as literal text in the read-only view', async () => {
    vi.mocked(vendorApi.getVendorResponseDetail).mockResolvedValue(
      detail({ surveyJson: JSON.stringify({ elements: [{ type: 'text', name: 'q1', title: EVIL }] }) }),
    );
    const { container } = renderAt('/vendor/responses/2', 'EXPIRED');
    await screen.findByRole('textbox');
    expect(container.textContent).toContain(EVIL);
    expect(container.querySelector('img')).toBeNull();
  });

  it('shows the server message when there is no such response', async () => {
    vi.mocked(vendorApi.getVendorResponseDetail).mockRejectedValue(new ApiError(404, 'RFI not found', true));
    renderAt('/vendor/responses/zzz', 'REGISTERED');
    expect(await screen.findByRole('alert')).toHaveTextContent('RFI not found');
  });
});

describe('Active RFIs', () => {
  it('rfiList_blockedMessage_whenNotQualified', async () => {
    const { VendorRfiList } = await import('./VendorRfiList');
    vi.mocked(vendorApi.getVendorProfile).mockResolvedValue(profile('REGISTERED'));
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <ThemeProvider><MemoryRouter future={routerFuture}>
          <VendorRfiList />
        </MemoryRouter></ThemeProvider>
      </QueryClientProvider>,
    );
    expect(await screen.findByText(/available once you are qualified/i)).toBeInTheDocument();
    expect(vendorApi.listVendorRfis).not.toHaveBeenCalled();
  });

  it('lists published RFIs with deadline and whether the vendor responded', async () => {
    vi.mocked(vendorApi.listVendorRfis).mockResolvedValue([rfi(), rfi({ id: 'r2', rfiNumber: 'RFI-2', title: 'Other' })]);
    vi.mocked(vendorApi.listVendorResponses).mockResolvedValue([{ ...summary('r1', 'PUBLISHED'), status: 'SUBMITTED' }]);
    renderAt('/vendor/rfis');
    const rows = await screen.findAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(within(rows[1]!).getByRole('link', { name: 'Cloud hosting' })).toHaveAttribute('href', '/vendor/rfis/r1');
    expect(within(rows[1]!).getByText(/Responded/)).toBeInTheDocument();
    expect(within(rows[1]!).getByText(formatLocal('2099-12-31T17:30:00Z'))).toBeInTheDocument();
    expect(within(rows[2]!).getByText(/Not yet/)).toBeInTheDocument();
  });
});

const ownResponse = (over: Partial<vendorApi.OwnResponse> = {}): vendorApi.OwnResponse => ({
  id: 'x',
  rfiId: 'r1',
  versionId: 'ver',
  draftJson: JSON.stringify({ q1: 'Cora' }),
  submittedJson: null,
  status: 'DRAFT',
  submittedAt: null,
  updatedAt: '2026-02-01T10:00:00Z',
  hasUnsubmittedChanges: false,
  ...over,
});

describe('Respond addenda', () => {
  it('Respond_showsPublishedAddendaAsPlainText_withNotice', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(addendaApi.listVendorAddenda).mockResolvedValue([
      { number: 1, title: 'Scope', body: `${EVIL}\nsecond`, newCloseAt: null, publishedAt: '2026-02-01T10:00:00Z', attachments: [] },
    ]);
    const { container } = renderAt('/vendor/rfis/r1');
    expect(await screen.findByText('1 addendum published')).toBeInTheDocument();
    expect(container.querySelector('img')).toBeNull();
    expect(container.querySelector('.addendum-body')!.textContent).toBe(`${EVIL}\nsecond`);
  });

  it('Respond_refetchesRfi_whenAnAddendumMovedTheDeadline', async () => {
    const later = '2099-12-31T17:30:00Z';
    vi.mocked(vendorApi.getVendorRfi)
      .mockResolvedValueOnce(rfi({ closeAt: '2098-01-01T09:00:00Z' }))
      .mockResolvedValue(rfi({ closeAt: later }));
    vi.mocked(addendaApi.listVendorAddenda).mockResolvedValue([
      { number: 1, title: 'Extension', body: 'More time', newCloseAt: later, publishedAt: '2026-02-01T10:00:00Z', attachments: [] },
    ]);
    renderAt('/vendor/rfis/r1');
    await waitFor(() => expect(vendorApi.getVendorRfi).toHaveBeenCalledTimes(2));
    expect(await screen.findByText(new RegExp(`Deadline: ${formatLocal(later)}`))).toBeInTheDocument();
  });
});

describe('Respond', () => {
  it('Respond_savesDraft_keepingEdits', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.saveVendorResponse).mockResolvedValue(ownResponse());
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByText('Cloud hosting')).toBeInTheDocument();
    expect(screen.getByText(/deadline/i)).toBeInTheDocument();
    await user.type(await screen.findByRole('textbox'), 'Cora');
    await user.click(screen.getByRole('button', { name: /^save draft$/i }));
    await waitFor(() => expect(vendorApi.saveVendorResponse).toHaveBeenCalledTimes(1));
    const [id, json] = vi.mocked(vendorApi.saveVendorResponse).mock.calls[0]!;
    expect(id).toBe('r1');
    expect(JSON.parse(json)).toEqual({ q1: 'Cora' });
    expect(await screen.findByText(/draft saved/i)).toBeInTheDocument();
    expect(screen.getByRole('textbox')).toHaveValue('Cora'); // edits survive the save
    expect(vendorApi.submitVendorResponse).not.toHaveBeenCalled();
  });

  it('Respond_showsSaveDraftAndSubmitButtons_andConfirmDialog', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.submitVendorResponse).mockResolvedValue(
      ownResponse({ status: 'SUBMITTED', submittedJson: JSON.stringify({ q1: 'Cora' }), submittedAt: '2026-02-01T10:00:00Z' }),
    );
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByRole('button', { name: /^save draft$/i })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /withdraw/i })).toBeNull(); // nothing submitted yet
    expect(screen.getByText('Draft')).toBeInTheDocument();
    await user.type(await screen.findByRole('textbox'), 'Cora');
    await user.click(screen.getByRole('button', { name: /^submit response$/i }));
    expect(confirm).toHaveBeenCalledTimes(1);
    expect(vendorApi.submitVendorResponse).not.toHaveBeenCalled(); // cancelled
    await user.click(screen.getByRole('button', { name: /^submit response$/i }));
    await waitFor(() => expect(vendorApi.submitVendorResponse).toHaveBeenCalledTimes(1));
    const [id, json] = vi.mocked(vendorApi.submitVendorResponse).mock.calls[0]!;
    expect(id).toBe('r1');
    expect(JSON.parse(json!)).toEqual({ q1: 'Cora' }); // unsaved edits travel with the submit
    expect(await screen.findByText(new RegExp(`Response submitted ${formatLocal('2026-02-01T10:00:00Z')}`))).toBeInTheDocument();
    expect(screen.getByText(`Submitted ${formatLocal('2026-02-01T10:00:00Z')}`)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /withdraw/i })).toBeInTheDocument();
    confirm.mockRestore();
  });

  it('Respond_submitValidatesFirst_noConfirmNoRequest', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(
      rfi({ surveyJson: JSON.stringify({ elements: [{ type: 'text', name: 'q1', title: 'Your name', isRequired: true }] }) }),
    );
    const confirm = vi.spyOn(window, 'confirm');
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    await screen.findByRole('textbox'); // the lazily loaded form registers its validation
    await user.click(screen.getByRole('button', { name: /^submit response$/i }));
    expect(await screen.findByText(/correct the highlighted answers/i)).toBeInTheDocument();
    expect(confirm).not.toHaveBeenCalled();
    expect(vendorApi.submitVendorResponse).not.toHaveBeenCalled();
    confirm.mockRestore();
  });

  it('Respond_serverRejectsMissingRequired_showsItsMessage', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.submitVendorResponse).mockRejectedValue(
      new ApiError(400, 'Please answer the required questions: Your name', true),
    );
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    await user.click(await screen.findByRole('button', { name: /^submit response$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Please answer the required questions: Your name');
    vi.mocked(window.confirm).mockRestore();
  });

  it('Respond_showsUnsubmittedChangesBanner_andRevisedChip', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.getVendorResponse).mockResolvedValue(
      ownResponse({
        status: 'SUBMITTED',
        submittedAt: '2026-02-01T10:00:00Z',
        submittedJson: JSON.stringify({ q1: 'Old' }),
        draftJson: JSON.stringify({ q1: 'New' }),
        hasUnsubmittedChanges: true,
      }),
    );
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByDisplayValue('New')).toBeInTheDocument();
    expect(screen.getByText(/you have unsubmitted changes/i)).toBeInTheDocument();
    expect(screen.getByText('Submitted — revised draft pending')).toBeInTheDocument();
  });

  it('Respond_withdraw_confirmsThenShowsWithdrawn', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.getVendorResponse).mockResolvedValue(
      ownResponse({ status: 'SUBMITTED', submittedAt: '2026-02-01T10:00:00Z', submittedJson: JSON.stringify({ q1: 'Cora' }) }),
    );
    vi.mocked(vendorApi.withdrawVendorResponse).mockResolvedValue(
      ownResponse({ status: 'WITHDRAWN', submittedAt: '2026-02-01T10:00:00Z', submittedJson: JSON.stringify({ q1: 'Cora' }) }),
    );
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    await user.click(await screen.findByRole('button', { name: /^withdraw$/i }));
    expect(vendorApi.withdrawVendorResponse).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: /^withdraw$/i }));
    await waitFor(() => expect(vendorApi.withdrawVendorResponse).toHaveBeenCalledWith('r1'));
    expect(await screen.findByText('Withdrawn')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^withdraw$/i })).toBeNull();
    expect(screen.getByRole('button', { name: /^submit response$/i })).toBeInTheDocument(); // can submit again
    confirm.mockRestore();
  });

  it('prefills from the existing draft and reports save errors', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.getVendorResponse).mockResolvedValue(ownResponse({ draftJson: JSON.stringify({ q1: 'Earlier' }) }));
    vi.mocked(vendorApi.saveVendorResponse).mockRejectedValue(new ApiError(500, 'boom'));
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByDisplayValue('Earlier')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /^save draft$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('boom');
  });

  it('respond_readOnly_whenClosed', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi({ status: 'CLOSED' }));
    vi.mocked(vendorApi.getVendorResponse).mockResolvedValue(
      ownResponse({ status: 'SUBMITTED', draftJson: JSON.stringify({ q1: 'Final' }), submittedAt: '2026-02-01T10:00:00Z' }),
    );
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByDisplayValue('Final')).toHaveAttribute('readonly');
    for (const name of [/^save draft$/i, /^submit response$/i, /^withdraw$/i]) {
      expect(screen.queryByRole('button', { name })).toBeNull();
    }
    expect(screen.getByText(/this rfi is closed/i)).toBeInTheDocument();
  });

  it('respond_readOnly_afterTheDeadline_evenWhileStillPublished', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi({ closeAt: '2020-01-01T00:00:00Z' }));
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByText(/response deadline has passed/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^save draft$/i })).toBeNull();
  });

  it.each([
    ['save draft', /^save draft$/i, 'saveVendorResponse'],
    ['submit', /^submit response$/i, 'submitVendorResponse'],
  ] as const)('turns read-only when %s is rejected with 409 (closed meanwhile)', async (_n, button, fn) => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi[fn]).mockRejectedValue(new ApiError(409, 'The response deadline has passed'));
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    await user.type(await screen.findByRole('textbox'), 'x');
    await user.click(screen.getByRole('button', { name: button }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/closed/i);
    await waitFor(() => expect(screen.queryByRole('button', { name: /^save draft$/i })).toBeNull());
    vi.mocked(window.confirm).mockRestore();
  });

  it('renders a survey title containing HTML as text', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(
      rfi({ surveyJson: JSON.stringify({ completedHtml: EVIL, elements: [{ type: 'text', name: 'q1', title: EVIL }] }) }),
    );
    const { container } = renderAt('/vendor/rfis/r1');
    await screen.findByRole('textbox');
    expect(container.textContent).toContain(EVIL);
    expect(container.querySelector('img')).toBeNull();
  });

  it('shows a not-available message when the RFI cannot be loaded (404)', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockRejectedValue(new ApiError(404, 'RFI not found'));
    renderAt('/vendor/rfis/zzz');
    expect(await screen.findByRole('alert')).toHaveTextContent(/not available/i);
  });
});

describe('Respond clarifications', () => {
  const data = {
    published: [{ publicQuestionText: '<b>Q?</b>', answerText: 'An answer', answeredAt: '2026-02-02T10:00:00Z' }],
    mine: [{ questionText: 'Mine', status: 'PENDING' as const, askedAt: '2026-02-01T10:00:00Z' }],
  };

  it('Respond_showsClarificationsSection_askEnabledWhileOpen', async () => {
    vi.mocked(clarApi.listVendorClarifications).mockResolvedValue(data);
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    renderAt('/vendor/rfis/r1');
    const region = await screen.findByRole('region', { name: 'Clarifications' });
    expect(within(region).getByText('<b>Q?</b>')).toBeInTheDocument();
    expect(within(region).getByText('Mine')).toBeInTheDocument();
    expect(within(region).getByLabelText(/^your question$/i)).toBeEnabled();
  });

  it('Respond_clarificationsReadOnly_afterTheDeadline', async () => {
    vi.mocked(clarApi.listVendorClarifications).mockResolvedValue(data);
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi({ closeAt: '2020-01-01T00:00:00Z' }));
    renderAt('/vendor/rfis/r1');
    const region = await screen.findByRole('region', { name: 'Clarifications' });
    expect(within(region).getByLabelText(/^your question$/i)).toBeDisabled();
    expect(within(region).getByText(/no longer accepting questions/i)).toBeInTheDocument();
    expect(within(region).getByText('An answer')).toBeInTheDocument();
  });
});

describe('Respond attachments', () => {
  const FILE_ID = '6f1c2d3e-0000-4000-8000-000000000001';

  it('lists the RFI attachments read-only and downloads through the authenticated client', async () => {
    const blob = new Blob(['x']);
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(attachmentsApi.listRfiAttachments).mockResolvedValue([
      { id: 'a1', name: 'Scope.pdf', size: 2048, contentType: 'application/pdf', createdAt: '2026-01-01T00:00:00Z' },
    ]);
    vi.mocked(attachmentsApi.downloadAttachment).mockResolvedValue(blob);
    URL.createObjectURL = vi.fn(() => 'blob:x');
    URL.revokeObjectURL = vi.fn();
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    const list = await screen.findByRole('list', { name: 'Attached files' });
    expect(within(list).getByText('(2.0 KB)')).toBeInTheDocument();
    expect(screen.queryByLabelText(/Add a file/)).toBeNull();
    expect(screen.queryByRole('button', { name: /Delete/ })).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Download Scope.pdf' }));
    await waitFor(() => expect(attachmentsApi.downloadAttachment).toHaveBeenCalledWith('a1'));
    await waitFor(() => expect(saveBlob).toHaveBeenCalledWith(blob, 'Scope.pdf'));
    expect(attachmentsApi.listRfiAttachments).toHaveBeenCalledWith('r1');
  });

  it('a file question uploads through onUploadFiles and saves only attachment:<id> references', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(
      rfi({ surveyJson: JSON.stringify({ elements: [{ type: 'file', name: 'proof', title: 'Proof', storeDataAsText: true }] }) }),
    );
    vi.mocked(attachmentsApi.uploadResponseFile).mockResolvedValue({
      fileId: FILE_ID,
      name: 'proof.pdf',
      size: 5,
      contentType: 'application/pdf',
    });
    vi.mocked(attachmentsApi.downloadAttachment).mockResolvedValue(new Blob(['%PDF-']));
    URL.createObjectURL = vi.fn(() => 'blob:preview');
    URL.revokeObjectURL = vi.fn();
    vi.mocked(vendorApi.saveVendorResponse).mockResolvedValue(ownResponse({ draftJson: '{}' }));
    const user = userEvent.setup();
    const { container } = renderAt('/vendor/rfis/r1');
    await screen.findByText('Proof');
    await waitFor(() => expect(container.querySelector('input[type="file"]')).not.toBeNull());
    const file = new File(['%PDF-'], 'proof.pdf', { type: 'application/pdf' });
    // SurveyJS attaches its change handler when the respondent presses its file-chooser button
    await user.click((await screen.findAllByText(/select file/i))[0]);
    await user.upload(container.querySelector('input[type="file"]') as HTMLInputElement, file);
    await waitFor(() => expect(attachmentsApi.uploadResponseFile).toHaveBeenCalledWith('r1', file));
    await user.click(screen.getByRole('button', { name: /^save draft$/i }));
    await waitFor(() => expect(vendorApi.saveVendorResponse).toHaveBeenCalledTimes(1));
    const [, json] = vi.mocked(vendorApi.saveVendorResponse).mock.calls[0]!;
    expect(JSON.parse(json)).toEqual({ proof: [{ name: 'proof.pdf', type: 'application/pdf', content: `attachment:${FILE_ID}` }] });
    expect(json).not.toContain('data:');
  });
});

describe('qualification expiry (vendor)', () => {
  const inDays = (n: number) => new Date(Date.now() + n * 86_400_000).toISOString();

  it('QUALIFIED banner shows the valid-until date, without a warning when far away', async () => {
    renderAt('/vendor', 'QUALIFIED', { qualifiedUntil: inDays(200) });
    expect(await screen.findByText(/^you are qualified - valid until/i)).toBeInTheDocument();
    expect(screen.queryByText(/expires in/i)).toBeNull();
  });

  it('QUALIFIED banner warns when the qualification ends within 30 days', async () => {
    renderAt('/vendor', 'QUALIFIED', { qualifiedUntil: inDays(10) });
    expect(await screen.findByText(/valid until/i)).toBeInTheDocument();
    expect(screen.getByText(/your qualification expires in \d+ days?/i)).toBeInTheDocument();
  });

  it('a QUALIFIED vendor past qualifiedUntil is treated as not qualified (nav disabled)', async () => {
    renderAt('/vendor', 'QUALIFIED', { qualifiedUntil: inDays(-1) });
    await screen.findByRole('heading', { name: 'Dashboard' });
    const disabled = within(nav()).getByText('Active RFIs');
    expect(disabled.closest('a')).toBeNull();
  });

  it('QUALIFIED vendors cannot upload NDA or credit check, with an explanation; OTHER stays enabled', async () => {
    renderAt('/vendor/profile', 'QUALIFIED', { qualifiedUntil: inDays(100) });
    await screen.findByLabelText(/document type/i);
    const docType = screen.getByLabelText(/document type/i);
    expect(within(docType).getByRole('option', { name: /nda/i })).toBeDisabled();
    expect(within(docType).getByRole('option', { name: /credit/i })).toBeDisabled();
    expect(within(docType).getByRole('option', { name: 'Other' })).toBeEnabled();
    expect(screen.getByLabelText(/document type/i)).toHaveValue('OTHER');
    expect(
      screen.getByText(/your qualification is active; upload new documents after it expires or when legal asks you to/i),
    ).toBeInTheDocument();
  });

  it('EXPIRED vendors can upload NDA and credit check; documents from before the expiry show as missing', async () => {
    renderAt('/vendor/profile', 'EXPIRED', {
      expiredAt: '2026-03-01T00:00:00Z',
      documents: [
        { id: 'd1', docType: 'NDA', fileName: 'old-nda.pdf', contentType: 'application/pdf', sizeBytes: 10, uploadedAt: '2025-01-01T00:00:00Z', current: true },
        { id: 'd2', docType: 'CREDIT_CHECK', fileName: 'new-credit.pdf', contentType: 'application/pdf', sizeBytes: 10, uploadedAt: '2026-04-01T00:00:00Z', current: true },
      ],
    });
    await screen.findByLabelText(/document type/i);
    const docType = screen.getByLabelText(/document type/i);
    expect(within(docType).getByRole('option', { name: /nda/i })).toBeEnabled();
    expect(within(docType).getByRole('option', { name: /credit/i })).toBeEnabled();
    expect(screen.queryByText(/your qualification is active/i)).toBeNull();
    expect(screen.getByText(/NDA: missing/)).toBeInTheDocument();
    expect(screen.getByText(/credit check: ✓ uploaded/i)).toBeInTheDocument();
  });
});
