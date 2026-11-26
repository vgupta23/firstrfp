import { StrictMode } from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from './AuthProvider';
import { useAuth } from './AuthContext';
import { api, ApiError } from '../api/client';
import { clearLoginGuard } from './loginGuard';
import { routerFuture } from '../routerFuture';

type Handler = () => void;

const mgr = vi.hoisted(() => ({
  signinRedirectCallback: vi.fn(),
  signinRedirect: vi.fn(),
  signoutRedirect: vi.fn(),
  signinSilent: vi.fn(),
  signinSilentCallback: vi.fn(),
  getUser: vi.fn(),
  handlers: {} as Record<string, Handler>,
  events: {
    addSilentRenewError: vi.fn(),
    removeSilentRenewError: vi.fn(),
    addUserSignedOut: vi.fn(),
    removeUserSignedOut: vi.fn(),
  },
}));

vi.mock('./oidc', () => ({ createUserManager: () => mgr }));

const fetchMock = vi.fn();
const storedUser = { access_token: 'tok', expired: false };
const me = (body: unknown = { email: 'a@b.c', roles: ['sme_role'] }, status = 200) =>
  new Response(JSON.stringify(body), { status });

function Probe() {
  const { user, loading, error, token, signIn, login } = useAuth();
  const loc = useLocation();
  return (
    <div>
      <p data-testid="loc">{loc.pathname + loc.search}</p>
      <p data-testid="state">
        {loading ? 'loading' : error ? `error:${error}` : user ? `user:${user.email}` : 'anon'}
      </p>
      <button onClick={() => signIn('/')}>signin</button>
      <button onClick={() => login()}>autologin</button>
      <button onClick={() => void token().catch((e: unknown) => (window.__tokErr = e))}>tok</button>
    </div>
  );
}

declare global {
  interface Window {
    __tokErr?: unknown;
  }
}

function renderAt(path: string, strict = false) {
  const tree = (
    <MemoryRouter future={routerFuture} initialEntries={[path]}>
      <AuthProvider>
        <Probe />
      </AuthProvider>
    </MemoryRouter>
  );
  return render(strict ? <StrictMode>{tree}</StrictMode> : tree);
}

beforeEach(() => {
  vi.clearAllMocks();
  clearLoginGuard();
  window.__tokErr = undefined;
  mgr.getUser.mockResolvedValue(storedUser);
  mgr.signinRedirectCallback.mockResolvedValue({ state: { returnTo: '/rfis?x=1' } });
  mgr.events.addSilentRenewError.mockImplementation((h: Handler) => (mgr.handlers.renew = h));
  mgr.events.addUserSignedOut.mockImplementation((h: Handler) => (mgr.handlers.out = h));
  vi.stubGlobal('fetch', fetchMock);
  fetchMock.mockReset();
  fetchMock.mockImplementation(() => Promise.resolve(me()));
});
afterEach(() => vi.unstubAllGlobals());

describe('AuthProvider', () => {
  it('handles the callback exactly once under StrictMode and navigates to returnTo', async () => {
    renderAt('/auth/callback?code=c&state=s', true);
    await waitFor(() => expect(screen.getByTestId('loc')).toHaveTextContent('/rfis?x=1'));
    expect(mgr.signinRedirectCallback).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('user:a@b.c'));
    expect(mgr.signinRedirect).not.toHaveBeenCalled();
  });

  it.each(['https://evil.example', '//evil.example', 'rfis', 42, undefined])(
    'falls back to / for unsafe returnTo %s',
    async (returnTo) => {
      mgr.signinRedirectCallback.mockResolvedValue({ state: { returnTo } });
      renderAt('/auth/callback?code=c');
      await waitFor(() => expect(screen.getByTestId('loc')).toHaveTextContent(/^\/$/));
    },
  );

  it('callback failure sets error, goes home, and does not start a login', async () => {
    mgr.signinRedirectCallback.mockRejectedValue(new Error('bad state'));
    renderAt('/auth/callback?code=c');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('error:bad state'));
    expect(screen.getByTestId('loc')).toHaveTextContent(/^\/$/);
    expect(mgr.signinRedirect).not.toHaveBeenCalled();
  });

  it.each([
    ['500', () => Promise.resolve(me({ message: 'down' }, 500))],
    ['network failure', () => Promise.reject(new TypeError('Failed to fetch'))],
  ])('/api/me %s ends in an error state without a login loop', async (_n, impl) => {
    fetchMock.mockImplementation(impl);
    renderAt('/');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent(/^error:/));
    expect(mgr.signinRedirect).not.toHaveBeenCalled();
  });

  it('a 401 from /api/me right after a login redirect shows the loop-guard error instead of redirecting', async () => {
    window.sessionStorage.setItem('rfi.loginRedirectAt', String(Date.now() - 2_000));
    fetchMock.mockImplementation(() => Promise.resolve(new Response('', { status: 401 })));
    renderAt('/auth/callback?code=c');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent(/could not be validated/));
    expect(mgr.signinRedirect).not.toHaveBeenCalled();
  });

  it('clears the loop guard after a successful /api/me', async () => {
    window.sessionStorage.setItem('rfi.loginRedirectAt', String(Date.now() - 2_000));
    renderAt('/');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('user:a@b.c'));
    expect(window.sessionStorage.getItem('rfi.loginRedirectAt')).toBeNull();
  });

  it('explicit sign-in works again right after a previous redirect (Back button / Register page) and never shows the loop-guard error', async () => {
    mgr.getUser.mockResolvedValue(null);
    mgr.signinRedirect.mockImplementation(() => new Promise(() => {}));
    window.sessionStorage.setItem('rfi.loginRedirectAt', String(Date.now() - 2_000)); // a redirect started 2 s ago
    renderAt('/');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('anon'));
    act(() => screen.getByText('signin').click());
    expect(mgr.signinRedirect).toHaveBeenCalledTimes(1);
    expect(mgr.signinRedirect).toHaveBeenCalledWith({ state: { returnTo: '/' } });
    expect(screen.getByTestId('state')).toHaveTextContent('anon');
  });

  it('an automatic login within 30 s of a redirect is still blocked and reports the loop-guard error', async () => {
    mgr.getUser.mockResolvedValue(null);
    window.sessionStorage.setItem('rfi.loginRedirectAt', String(Date.now() - 2_000));
    renderAt('/');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('anon'));
    act(() => screen.getByText('autologin').click());
    expect(mgr.signinRedirect).not.toHaveBeenCalled();
    expect(screen.getByTestId('state')).toHaveTextContent(/could not be validated/);
  });

  it('silent-renew error clears the user', async () => {
    renderAt('/');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('user:a@b.c'));
    act(() => mgr.handlers.renew());
    expect(screen.getByTestId('state')).toHaveTextContent('anon');
  });

  it('userSignedOut clears the user', async () => {
    renderAt('/');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('user:a@b.c'));
    act(() => mgr.handlers.out());
    expect(screen.getByTestId('state')).toHaveTextContent('anon');
  });

  it('token() with no user rejects with ApiError 401', async () => {
    mgr.getUser.mockResolvedValue(null);
    mgr.signinSilent.mockResolvedValue(null);
    renderAt('/');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('anon'));
    act(() => screen.getByText('tok').click());
    await waitFor(() => expect(window.__tokErr).toBeInstanceOf(ApiError));
    expect(window.__tokErr).toMatchObject({ status: 401 });
  });

  it('api() treats a missing user as an auth failure with a single login', async () => {
    mgr.getUser.mockResolvedValue(null);
    mgr.signinSilent.mockResolvedValue(null);
    renderAt('/');
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('anon'));
    const results = await Promise.allSettled([api('/api/a'), api('/api/b')]);
    expect(results.map((r) => r.status)).toEqual(['rejected', 'rejected']);
    expect(mgr.signinRedirect).toHaveBeenCalledTimes(1);
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
