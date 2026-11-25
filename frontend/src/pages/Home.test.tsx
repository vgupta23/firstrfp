import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { routerFuture } from '../routerFuture';
import { Home } from './Home';
import { authValue, WithAuth } from '../auth/testUtils';

function renderHome(roles: string[]) {
  return render(
    <WithAuth value={authValue(roles)}>
      <MemoryRouter future={routerFuture} initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<Home />} />
          <Route path="/rfis" element={<p>at rfis</p>} />
          <Route path="/vendor" element={<p>at vendor</p>} />
          <Route path="/admin" element={<p>at admin</p>} />
        </Routes>
      </MemoryRouter>
    </WithAuth>,
  );
}

describe('Home', () => {
  it.each([
    [['sme_role'], 'at rfis'],
    [['legal_role'], 'at rfis'],
    [['vendor_role'], 'at vendor'],
    [['admin_role'], 'at admin'],
    [['admin_role', 'vendor_role'], 'at admin'],
    [['vendor_role', 'sme_role'], 'at rfis'],
    [['admin_role', 'legal_role', 'sme_role'], 'at rfis'],
  ])('redirects %j to %s', (roles, text) => {
    renderHome(roles);
    expect(screen.getByText(text)).toBeInTheDocument();
  });

  it('shows a message when the user has no known role', () => {
    renderHome(['other']);
    expect(screen.getByRole('alert')).toHaveTextContent(/no role/i);
  });
});
