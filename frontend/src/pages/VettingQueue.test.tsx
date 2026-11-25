import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/client';
import * as staff from '../api/staff';
import type { VendorSummary } from '../api/staff';
import type { VendorProfile, VendorStatus } from '../api/vendor';
import { authValue, WithAuth } from '../auth/testUtils';
import { routerFuture } from '../routerFuture';
import { VettingQueue } from './VettingQueue';

vi.mock('../api/staff', async (orig) => ({
  ...(await orig<typeof import('../api/staff')>()),
  listVendors: vi.fn(),
  getVendor: vi.fn(),
  qualifyVendor: vi.fn(),
  rejectVendor: vi.fn(),
  prevetVendor: vi.fn(),
  downloadVendorDocument: vi.fn(),
}));

const EVIL = '<img src=x onerror=alert(1)>';

const summary = (over: Partial<VendorSummary> = {}): VendorSummary => ({
  id: 'v1',
  legalName: 'Acme Ltd',
  contactEmail: 'cora@acme.example',
  status: 'DOCS_SUBMITTED',
  decisionNote: null,
  taxIdLast4: '6789',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-02T00:00:00Z',
  ...over,
});

const profile = (over: Partial<VendorProfile> = {}): VendorProfile => ({
  id: 'v1',
  legalName: 'Acme Ltd',
  dba: null,
  contactEmail: 'cora@acme.example',
  entityType: 'LLC',
  taxIdLast4: '6789',
  duns: null,
  yearEstablished: 2001,
  employeeRange: null,
  naics: null,
  website: null,
  addresses: {},
  owners: [{ name: 'Ann Owner', title: 'CEO', ownershipPercent: 60 }],
  competentAuthority: { firstName: 'Cora', lastName: 'Authority', title: 'CFO', phone: '+1 555 0100' },
  status: 'DOCS_SUBMITTED' as VendorStatus,
  decisionNote: null,
  documents: [
    { id: 'd1', docType: 'NDA', fileName: 'nda.pdf', contentType: 'application/pdf', sizeBytes: 1000, uploadedAt: '2026-01-01T00:00:00Z', current: true },
  ],
  ...over,
});

function wrap(roles: string[]) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <WithAuth value={authValue(roles)}>
      <QueryClientProvider client={qc}>
        <MemoryRouter future={routerFuture}>
          <VettingQueue />
        </MemoryRouter>
      </QueryClientProvider>
    </WithAuth>,
  );
}

async function open(name = 'Acme Ltd') {
  await userEvent.click(await screen.findByRole('button', { name: new RegExp(`review ${name}`, 'i') }));
  await screen.findByRole('heading', { name: new RegExp(name) });
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(staff.listVendors).mockResolvedValue([summary()]);
  vi.mocked(staff.getVendor).mockResolvedValue(profile());
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('VettingQueue', () => {
  it('lists DOCS_SUBMITTED by default and switches the status filter', async () => {
    wrap(['legal_role']);
    expect(await screen.findByText('Acme Ltd')).toBeInTheDocument();
    expect(staff.listVendors).toHaveBeenCalledWith('DOCS_SUBMITTED');
    await userEvent.selectOptions(screen.getByLabelText('Status'), 'ALL');
    await waitFor(() => expect(staff.listVendors).toHaveBeenCalledWith('ALL'));
  });

  it('Queue_rejectRequiresNote', async () => {
    vi.mocked(staff.rejectVendor).mockResolvedValue(profile({ status: 'REJECTED' }));
    wrap(['legal_role']);
    await open();
    await userEvent.click(screen.getByRole('button', { name: 'Reject' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/note is required/i);
    expect(staff.rejectVendor).not.toHaveBeenCalled();

    await userEvent.click(screen.getByLabelText('Decision note'));
    await userEvent.paste('x'.repeat(4001));
    await userEvent.click(screen.getByRole('button', { name: 'Reject' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/4000/);
    expect(staff.rejectVendor).not.toHaveBeenCalled();

    await userEvent.clear(screen.getByLabelText('Decision note'));
    await userEvent.type(screen.getByLabelText('Decision note'), 'Missing NDA');
    await userEvent.click(screen.getByRole('button', { name: 'Reject' }));
    await waitFor(() => expect(staff.rejectVendor).toHaveBeenCalledWith('v1', 'Missing NDA'));
  });

  it('legal can qualify with an optional note', async () => {
    vi.mocked(staff.qualifyVendor).mockResolvedValue(profile({ status: 'QUALIFIED' }));
    wrap(['legal_role']);
    await open();
    await userEvent.click(screen.getByRole('button', { name: 'Qualify' }));
    await waitFor(() => expect(staff.qualifyVendor).toHaveBeenCalledWith('v1', ''));
  });

  it('admin sees no Qualify or Reject, only Pre-vet', async () => {
    wrap(['admin_role']);
    await open();
    expect(screen.queryByRole('button', { name: 'Qualify' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Reject' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Pre-vet' })).toBeInTheDocument();
  });

  it('pre-vet asks for confirmation', async () => {
    vi.mocked(staff.prevetVendor).mockResolvedValue(profile({ status: 'QUALIFIED' }));
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
    wrap(['admin_role']);
    await open();
    await userEvent.click(screen.getByRole('button', { name: 'Pre-vet' }));
    expect(staff.prevetVendor).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Pre-vet' }));
    await waitFor(() => expect(staff.prevetVendor).toHaveBeenCalledWith('v1'));
    expect(confirm).toHaveBeenCalledTimes(2);
  });

  it('shows the curated 409 message', async () => {
    vi.mocked(staff.qualifyVendor).mockRejectedValue(new ApiError(409, 'Cannot QUALIFY a vendor in status EXPIRED', true));
    wrap(['legal_role']);
    await open();
    await userEvent.click(screen.getByRole('button', { name: 'Qualify' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Cannot QUALIFY a vendor in status EXPIRED');
  });

  it('shows tax id last 4 only, owners, authority and renders user text as text', async () => {
    vi.mocked(staff.listVendors).mockResolvedValue([summary({ legalName: EVIL })]);
    vi.mocked(staff.getVendor).mockResolvedValue(
      profile({ legalName: EVIL, decisionNote: EVIL, owners: [{ name: EVIL, title: 'CEO', ownershipPercent: 60 }] }),
    );
    const { container } = wrap(['legal_role']);
    await userEvent.click(await screen.findByRole('button', { name: /review/i }));
    expect(await screen.findByText(/6789/)).toBeInTheDocument();
    expect(screen.getByText(/Cora Authority/)).toBeInTheDocument();
    expect(screen.getAllByText(EVIL).length).toBeGreaterThan(0);
    expect(container.querySelector('img')).toBeNull();
  });

  it('download fetches a Blob through the api client and saves it without a token in the URL', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const blob = new Blob(['x'], { type: 'application/pdf' });
    vi.mocked(staff.downloadVendorDocument).mockResolvedValue(blob);
    const create = vi.fn(() => 'blob:abc');
    const revoke = vi.fn();
    Object.assign(URL, { createObjectURL: create, revokeObjectURL: revoke });
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    wrap(['legal_role']);
    await open();
    const row = screen.getByText('nda.pdf').closest('li') as HTMLElement;
    await userEvent.click(within(row).getByRole('button', { name: /download/i }));
    await waitFor(() => expect(staff.downloadVendorDocument).toHaveBeenCalledWith('v1', 'd1'));
    await waitFor(() => expect(click).toHaveBeenCalled());
    expect(create).toHaveBeenCalledWith(blob);
    expect(revoke).not.toHaveBeenCalled();
    vi.advanceTimersByTime(30_000);
    expect(revoke).toHaveBeenCalledWith('blob:abc');
  });
});
