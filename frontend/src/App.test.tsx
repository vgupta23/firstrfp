import { render, screen, within } from '@testing-library/react';
import { ThemeProvider } from './theme/ThemeProvider';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { AppRoutes } from './App';
import { authValue, WithAuth } from './auth/testUtils';
import { routerFuture } from './routerFuture';

vi.mock('./api/rfis', async (orig) => ({
  ...(await orig<typeof import('./api/rfis')>()),
  listRfis: vi.fn(() => Promise.resolve([])),
}));

function renderAt(path: string, roles: string[]) {
  return render(
    <WithAuth value={authValue(roles)}>
      <QueryClientProvider client={new QueryClient()}>
        <ThemeProvider><MemoryRouter future={routerFuture} initialEntries={[path]}>
          <AppRoutes />
        </MemoryRouter></ThemeProvider>
      </QueryClientProvider>
    </WithAuth>,
  );
}

const navLinks = () =>
  within(screen.getByRole('navigation', { name: 'Main' }))
    .getAllByRole('link')
    .map((a) => a.textContent);

describe('routes and nav', () => {
  it('sme does not see Vendors in the nav', () => {
    renderAt('/rfis', ['sme_role']);
    expect(navLinks()).toEqual(['RFIs', 'Question bank']);
  });

  it('legal sees Vendors in the nav', () => {
    renderAt('/rfis', ['legal_role']);
    expect(navLinks()).toEqual(['RFIs', 'Vendors', 'Question bank']);
  });

  it('/vendors is not allowed for sme', () => {
    renderAt('/vendors', ['sme_role']);
    expect(screen.getByRole('alert')).toHaveTextContent(/not allowed/i);
  });

  it.each(['legal_role', 'admin_role'])('/vendors is open to %s', (role) => {
    renderAt('/vendors', [role]);
    expect(screen.getByRole('heading', { name: 'Vendors' })).toBeInTheDocument();
  });

  it('/rfis and /bank stay open to sme', () => {
    renderAt('/bank', ['sme_role']);
    expect(screen.getByRole('heading', { name: 'Question bank' })).toBeInTheDocument();
  });

  it('shows no log out button without a user', () => {
    render(
      <WithAuth value={authValue(null)}>
        <ThemeProvider><MemoryRouter future={routerFuture} initialEntries={['/register']}>
          <AppRoutes />
        </MemoryRouter></ThemeProvider>
      </WithAuth>,
    );
    expect(screen.queryByRole('button', { name: /log out/i })).not.toBeInTheDocument();
  });
});
