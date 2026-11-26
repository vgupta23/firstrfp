import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ThemeProvider } from '../theme/ThemeProvider';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { routerFuture } from '../routerFuture';
import { Home } from './Home';
import { authValue, WithAuth } from '../auth/testUtils';

function renderHomeWith(value: ReturnType<typeof authValue>) {
  return render(
    <WithAuth value={value}>
      <ThemeProvider>
        <MemoryRouter future={routerFuture} initialEntries={['/']}>
          <Routes>
            <Route path="/" element={<Home />} />
            <Route path="/register" element={<p>at register</p>} />
            <Route path="/rfis" element={<p>at rfis</p>} />
            <Route path="/vendor" element={<p>at vendor</p>} />
            <Route path="/admin" element={<p>at admin</p>} />
          </Routes>
        </MemoryRouter>
      </ThemeProvider>
    </WithAuth>,
  );
}

const renderHome = (roles: string[]) => renderHomeWith(authValue(roles));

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

  describe('visitors (not signed in)', () => {
    it('see the landing page with both actions and do not start a login by themselves', () => {
      const value = authValue(null);
      renderHomeWith(value);
      expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument();
      expect(screen.getByRole('heading', { name: 'How it works' })).toBeInTheDocument();
      expect(screen.getByRole('heading', { name: 'For buyers' })).toBeInTheDocument();
      expect(screen.getByRole('heading', { name: 'For suppliers' })).toBeInTheDocument();
      expect(screen.getAllByRole('button', { name: 'Sign in' })).toHaveLength(2);
      expect(screen.getByRole('link', { name: 'Register your company as a supplier' })).toHaveAttribute('href', '/register');
      expect(value.login).not.toHaveBeenCalled();
      expect(value.signIn).not.toHaveBeenCalled();
    });

    it('start the login, returning to "/", from either Sign in control', async () => {
      const value = authValue(null);
      renderHomeWith(value);
      const buttons = screen.getAllByRole('button', { name: 'Sign in' });
      expect(buttons).toHaveLength(2); // primary action and the "Already registered?" text link
      await userEvent.setup().click(buttons[0]);
      await userEvent.setup().click(buttons[1]);
      expect(value.signIn).toHaveBeenCalledTimes(2);
      expect(value.signIn).toHaveBeenCalledWith('/');
    });

    it('reach the registration page through the register link', async () => {
      renderHomeWith(authValue(null));
      await userEvent.setup().click(screen.getByRole('link', { name: /register your company/i }));
      expect(screen.getByText('at register')).toBeInTheDocument();
    });
  });

  it('shows only a loading message (no landing page flash) while the session is resolved', () => {
    renderHomeWith(authValue(null, { loading: true }));
    expect(screen.getByRole('status')).toHaveTextContent(/loading/i);
    expect(screen.queryByRole('button', { name: 'Sign in' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /register/i })).not.toBeInTheDocument();
  });

  it('shows the session error instead of the landing page', () => {
    renderHomeWith(authValue(null, { error: 'boom' }));
    expect(screen.getByRole('alert')).toHaveTextContent(/boom/);
    expect(screen.queryByRole('heading', { name: 'How it works' })).not.toBeInTheDocument();
  });
});
