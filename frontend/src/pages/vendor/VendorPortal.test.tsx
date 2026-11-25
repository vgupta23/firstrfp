import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../../App';
import { ApiError } from '../../api/client';
import * as vendorApi from '../../api/vendor';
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
  saveVendorResponse: vi.fn(),
  listVendorResponses: vi.fn(),
}));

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
  closeAt: '2026-12-31T17:30:00Z',
  status: 'PUBLISHED',
  ...over,
});

const summary = (id: string, status: ResponseSummary['rfiStatus']): ResponseSummary => ({
  rfiId: id,
  rfiNumber: `RFI-${id}`,
  title: `Title ${id}`,
  rfiStatus: status,
  updatedAt: '2026-02-02T10:00:00Z',
});

function renderAt(path: string, status: VendorStatus = 'QUALIFIED', over: Partial<VendorProfile> = {}) {
  vi.mocked(vendorApi.getVendorProfile).mockResolvedValue(profile(status, over));
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <WithAuth value={authValue(['vendor_role'])}>
      <QueryClientProvider client={qc}>
        <MemoryRouter future={routerFuture} initialEntries={[path]}>
          <AppRoutes />
        </MemoryRouter>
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
  it.each([
    ['REGISTERED', /complete your profile and upload your nda and credit-check documents/i],
    ['DOCS_SUBMITTED', /under review by legal/i],
    ['QUALIFIED', /you are qualified/i],
    ['EXPIRED', /your qualification has expired — upload updated documents/i],
  ] as const)('banner for %s', async (status, text) => {
    renderAt('/vendor', status);
    expect(await screen.findByText(text)).toBeInTheDocument();
  });

  it('dashboard_listsRespondedRfis_withStatus_andEmptyStateOtherwise', async () => {
    const { unmount } = renderAt('/vendor');
    expect(await screen.findByText(/you have not responded to any rfi yet/i)).toBeInTheDocument();
    unmount();

    vi.mocked(vendorApi.listVendorResponses).mockResolvedValue([summary('1', 'PUBLISHED'), summary('2', 'CLOSED')]);
    renderAt('/vendor');
    const rows = await screen.findAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(within(rows[1]!).getByText('RFI-1')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('Title 1')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('Published')).toBeInTheDocument();
    expect(within(rows[1]!).getByRole('link', { name: /edit response/i })).toHaveAttribute('href', '/vendor/rfis/1');
    expect(within(rows[2]!).getByText('Closed')).toBeInTheDocument();
    expect(within(rows[2]!).getByRole('link', { name: /view response/i })).toHaveAttribute('href', '/vendor/rfis/2');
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

  it('rejects wrong type and too-large files client-side', async () => {
    const user = userEvent.setup({ applyAccept: false });
    renderAt('/vendor/profile', 'REGISTERED');
    await screen.findByLabelText(/^Legal business name/);
    const input = screen.getByLabelText(/^file/i);
    await user.upload(input, new File(['x'], 'run.exe', { type: 'application/x-msdownload' }));
    await user.click(screen.getByRole('button', { name: /^upload$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/only pdf, png or jpg/i);

    const big = new File(['x'], 'big.pdf', { type: 'application/pdf' });
    Object.defineProperty(big, 'size', { value: 10 * 1024 * 1024 + 1 });
    await user.upload(input, big);
    await user.click(screen.getByRole('button', { name: /^upload$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/10 MB/);
    expect(vendorApi.uploadVendorDocument).not.toHaveBeenCalled();
  });
});

describe('Active RFIs', () => {
  it('rfiList_blockedMessage_whenNotQualified', async () => {
    const { VendorRfiList } = await import('./VendorRfiList');
    vi.mocked(vendorApi.getVendorProfile).mockResolvedValue(profile('REGISTERED'));
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter future={routerFuture}>
          <VendorRfiList />
        </MemoryRouter>
      </QueryClientProvider>,
    );
    expect(await screen.findByText(/available once you are qualified/i)).toBeInTheDocument();
    expect(vendorApi.listVendorRfis).not.toHaveBeenCalled();
  });

  it('lists published RFIs with deadline and whether the vendor responded', async () => {
    vi.mocked(vendorApi.listVendorRfis).mockResolvedValue([rfi(), rfi({ id: 'r2', rfiNumber: 'RFI-2', title: 'Other' })]);
    vi.mocked(vendorApi.listVendorResponses).mockResolvedValue([summary('r1', 'PUBLISHED')]);
    renderAt('/vendor/rfis');
    const rows = await screen.findAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(within(rows[1]!).getByRole('link', { name: 'Cloud hosting' })).toHaveAttribute('href', '/vendor/rfis/r1');
    expect(within(rows[1]!).getByText(/Responded/)).toBeInTheDocument();
    expect(within(rows[1]!).getByText(formatLocal('2026-12-31T17:30:00Z'))).toBeInTheDocument();
    expect(within(rows[2]!).getByText(/Not yet/)).toBeInTheDocument();
  });
});

describe('Respond', () => {
  it('respond_submitsAnswers', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.saveVendorResponse).mockResolvedValue({} as vendorApi.OwnResponse);
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByText('Cloud hosting')).toBeInTheDocument();
    expect(screen.getByText(/deadline/i)).toBeInTheDocument();
    await user.type(await screen.findByRole('textbox'), 'Cora');
    await user.click(screen.getByRole('button', { name: /^save$/i }));
    await waitFor(() => expect(vendorApi.saveVendorResponse).toHaveBeenCalledTimes(1));
    const [id, json] = vi.mocked(vendorApi.saveVendorResponse).mock.calls[0]!;
    expect(id).toBe('r1');
    expect(JSON.parse(json)).toEqual({ q1: 'Cora' });
    expect(await screen.findByRole('status', { name: '' })).toBeTruthy();
    expect(screen.getByText(/response saved/i)).toBeInTheDocument();
  });

  it('prefills from the existing response and reports save errors', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.getVendorResponse).mockResolvedValue({
      id: 'x',
      rfiId: 'r1',
      versionId: 'ver',
      answersJson: JSON.stringify({ q1: 'Earlier' }),
      submittedAt: '2026-02-01T10:00:00Z',
      updatedAt: '2026-02-01T10:00:00Z',
    });
    vi.mocked(vendorApi.saveVendorResponse).mockRejectedValue(new ApiError(500, 'boom'));
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByDisplayValue('Earlier')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /^save$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('boom');
  });

  it('respond_readOnly_whenClosed', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi({ status: 'CLOSED' }));
    vi.mocked(vendorApi.getVendorResponse).mockResolvedValue({
      id: 'x',
      rfiId: 'r1',
      versionId: 'ver',
      answersJson: JSON.stringify({ q1: 'Final' }),
      submittedAt: '2026-02-01T10:00:00Z',
      updatedAt: '2026-02-01T10:00:00Z',
    });
    renderAt('/vendor/rfis/r1');
    expect(await screen.findByDisplayValue('Final')).toHaveAttribute('readonly');
    expect(screen.queryByRole('button', { name: /^save$/i })).toBeNull();
    expect(screen.getByText(/this rfi is closed/i)).toBeInTheDocument();
  });

  it('turns read-only when the save is rejected with 409 (closed meanwhile)', async () => {
    vi.mocked(vendorApi.getVendorRfi).mockResolvedValue(rfi());
    vi.mocked(vendorApi.saveVendorResponse).mockRejectedValue(new ApiError(409, 'This RFI is closed'));
    const user = userEvent.setup();
    renderAt('/vendor/rfis/r1');
    await user.type(await screen.findByRole('textbox'), 'x');
    await user.click(screen.getByRole('button', { name: /^save$/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/closed/i);
    await waitFor(() => expect(screen.queryByRole('button', { name: /^save$/i })).toBeNull());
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
