import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../api/client';
import * as staff from '../../api/staff';
import type { AdminUser } from '../../api/staff';
import { authValue, WithAuth } from '../../auth/testUtils';
import { routerFuture } from '../../routerFuture';
import { AdminHome } from './AdminHome';

vi.mock('../../api/staff', async (orig) => ({
  ...(await orig<typeof import('../../api/staff')>()),
  listAdminUsers: vi.fn(),
  createAdminUser: vi.fn(),
  setAdminUserRoles: vi.fn(),
  setAdminUserEnabled: vi.fn(),
}));

const EVIL = '<img src=x onerror=alert(1)>';
const user = (over: Partial<AdminUser>): AdminUser => ({
  id: 'k1', email: 'sme@example.com', firstName: 'Sam', lastName: 'Sme', enabled: true, roles: ['sme_role'], ...over,
});
const me = user({ id: 'k-me', email: 'u@example.com', firstName: 'Ada', lastName: 'Admin', roles: ['admin_role'] });

function wrap() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <WithAuth value={authValue(['admin_role'])}>
      <QueryClientProvider client={qc}>
        <MemoryRouter future={routerFuture}>
          <AdminHome />
        </MemoryRouter>
      </QueryClientProvider>
    </WithAuth>,
  );
}

const rowOf = async (email: string) => (await screen.findByText(email)).closest('tr') as HTMLElement;

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(staff.listAdminUsers).mockResolvedValue([me, user({}), user({ id: 'k2', email: 'e@example.com', firstName: EVIL, roles: ['legal_role'] })]);
});
afterEach(() => vi.restoreAllMocks());

describe('AdminHome', () => {
  it('lists users and renders names as text', async () => {
    const { container } = wrap();
    expect(await screen.findByText('sme@example.com')).toBeInTheDocument();
    expect(container.querySelector('img')).toBeNull();
    expect(screen.getByText(new RegExp(EVIL.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')))).toBeInTheDocument();
  });

  it('own row: admin role and disable controls are disabled with a tooltip', async () => {
    wrap();
    const row = await rowOf('u@example.com');
    const admin = within(row).getByRole('checkbox', { name: /admin_role/ });
    expect(admin).toBeDisabled();
    expect(admin).toHaveAttribute('title', expect.stringMatching(/own/i));
    const disable = within(row).getByRole('button', { name: 'Disable' });
    expect(disable).toBeDisabled();
    expect(disable).toHaveAttribute('title', expect.stringMatching(/own/i));
    const other = await rowOf('sme@example.com');
    expect(within(other).getByRole('button', { name: 'Disable' })).toBeEnabled();
  });

  it('changes roles, requiring at least one', async () => {
    vi.mocked(staff.setAdminUserRoles).mockResolvedValue(user({ roles: ['legal_role'] }));
    wrap();
    const row = await rowOf('sme@example.com');
    await userEvent.click(within(row).getByRole('checkbox', { name: /sme_role/ }));
    await userEvent.click(within(row).getByRole('button', { name: 'Save roles' }));
    expect(await within(row).findByRole('alert')).toHaveTextContent(/at least one role/i);
    expect(staff.setAdminUserRoles).not.toHaveBeenCalled();
    await userEvent.click(within(row).getByRole('checkbox', { name: /legal_role/ }));
    await userEvent.click(within(row).getByRole('button', { name: 'Save roles' }));
    await waitFor(() => expect(staff.setAdminUserRoles).toHaveBeenCalledWith('k1', ['legal_role']));
  });

  it('disabling asks for confirmation', async () => {
    vi.mocked(staff.setAdminUserEnabled).mockResolvedValue(user({ enabled: false }));
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
    wrap();
    const row = await rowOf('sme@example.com');
    await userEvent.click(within(row).getByRole('button', { name: 'Disable' }));
    expect(staff.setAdminUserEnabled).not.toHaveBeenCalled();
    await userEvent.click(within(row).getByRole('button', { name: 'Disable' }));
    await waitFor(() => expect(staff.setAdminUserEnabled).toHaveBeenCalledWith('k1', false));
    expect(confirm).toHaveBeenCalledTimes(2);
  });

  it('create user validates input client-side', async () => {
    wrap();
    await screen.findByText('sme@example.com');
    await userEvent.type(screen.getByLabelText('Email'), 'nope');
    await userEvent.click(screen.getByRole('button', { name: 'Create user' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/valid email/i);
    expect(staff.createAdminUser).not.toHaveBeenCalled();
  });

  it('create user sends the form and shows the curated 409 message', async () => {
    vi.mocked(staff.createAdminUser).mockRejectedValue(new ApiError(409, 'A user with this email already exists', true));
    wrap();
    await screen.findByText('sme@example.com');
    await userEvent.type(screen.getByLabelText('Email'), 'new@example.com');
    await userEvent.type(screen.getByLabelText('First name'), 'New');
    await userEvent.type(screen.getByLabelText('Last name'), 'Person');
    await userEvent.selectOptions(screen.getByLabelText('Role'), 'legal_role');
    await userEvent.click(screen.getByRole('button', { name: 'Create user' }));
    await waitFor(() =>
      expect(staff.createAdminUser).toHaveBeenCalledWith({
        email: 'new@example.com', firstName: 'New', lastName: 'Person', role: 'legal_role',
      }),
    );
    expect(await screen.findByRole('alert')).toHaveTextContent('A user with this email already exists');
  });

  it('pages through users with first/max', async () => {
    const full = Array.from({ length: 50 }, (_, i) => user({ id: `p${i}`, email: `p${i}@example.com` }));
    vi.mocked(staff.listAdminUsers).mockImplementation((first = 0) => Promise.resolve(first === 0 ? full : [user({ id: 'last', email: 'last@example.com' })]));
    wrap();
    await screen.findByText('p0@example.com');
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Next' }));
    await screen.findByText('last@example.com');
    expect(staff.listAdminUsers).toHaveBeenCalledWith(50, 50);
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Previous' }));
    await screen.findByText('p0@example.com');
  });

  it('shows the last-admin 409 message on disable', async () => {
    vi.mocked(staff.setAdminUserEnabled).mockRejectedValue(new ApiError(409, 'At least one enabled administrator must remain', true));
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    wrap();
    const row = await rowOf('sme@example.com');
    await userEvent.click(within(row).getByRole('button', { name: 'Disable' }));
    expect(await within(row).findByRole('alert')).toHaveTextContent('At least one enabled administrator must remain');
  });
});
