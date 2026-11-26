import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import type { UserManager } from 'oidc-client-ts';
import { api, ApiError, configureApi } from '../api/client';
import { AuthContext, type AuthState, type AuthUser } from './AuthContext';
import { BLOCKED_MESSAGE, clearLoginGuard, guardedLogin } from './loginGuard';
import { createUserManager } from './oidc';

interface Me {
  userId: string;
  email: string;
  roles: string[];
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const location = useLocation();
  const navigate = useNavigate();
  const manager = useRef<UserManager | null>(null);
  if (!manager.current) manager.current = createUserManager();
  const mgr = manager.current;

  const [user, setUser] = useState<AuthUser | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const started = useRef(false);
  const isSilent = location.pathname === '/auth/silent';

  const redirectToLogin = useCallback((to?: string) => {
    const returnTo = to ?? window.location.pathname + window.location.search;
    return mgr.signinRedirect({ state: { returnTo } });
  }, [mgr]);

  const blocked = useCallback(() => setError(BLOCKED_MESSAGE), []);

  const login = useCallback(
    (returnTo?: string) => guardedLogin(() => redirectToLogin(returnTo), blocked),
    [redirectToLogin, blocked],
  );

  const signIn = useCallback(
    (returnTo?: string) => guardedLogin(() => redirectToLogin(returnTo), blocked, { explicit: true }),
    [redirectToLogin, blocked],
  );

  const logout = useCallback(() => {
    void mgr.signoutRedirect();
  }, [mgr]);

  const token = useCallback(async () => {
    let u = await mgr.getUser();
    if (!u || u.expired) {
      u = await mgr.signinSilent();
    }
    if (!u) throw new ApiError(401, 'Not signed in');
    return u.access_token;
  }, [mgr]);

  useEffect(() => {
    configureApi({ token, login: redirectToLogin, blocked });
    return () => configureApi(null);
  }, [token, redirectToLogin, blocked]);

  /** Loads /api/me when a (non-expired) user is stored. Throws on failure. */
  const loadSession = useCallback(async () => {
    const existing = await mgr.getUser();
    if (existing && !existing.expired) {
      const me = await api<Me>('/api/me');
      setUser({ userId: me.userId, email: me.email, roles: me.roles });
      clearLoginGuard();
    }
  }, [mgr]);

  const describe = (e: unknown): string | null => {
    // A 401 is handled by the API client (redirect or loop-guard error); don't overwrite it.
    if (e instanceof ApiError && e.status === 401) return null;
    return e instanceof Error ? e.message : 'Sign-in failed';
  };

  useEffect(() => {
    if (started.current) return;
    started.current = true;

    if (isSilent) {
      void mgr.signinSilentCallback();
      return;
    }

    const run = async () => {
      let returnTo: string | null = null;
      const onCallback = location.pathname === '/auth/callback';
      try {
        if (onCallback) {
          const signedIn = await mgr.signinRedirectCallback();
          const state = signedIn.state as { returnTo?: unknown } | undefined;
          const r = state?.returnTo;
          returnTo = typeof r === 'string' && /^\/(?![/\\])/.test(r) ? r : '/';
        }
        await loadSession();
      } catch (e) {
        const msg = describe(e);
        if (msg) setError(msg);
        if (onCallback && returnTo === null) returnTo = '/';
      } finally {
        setLoading(false);
      }
      if (returnTo) navigate(returnTo, { replace: true }); // also strips ?code&state from the URL
    };
    void run();
  }, [mgr, isSilent, location.pathname, navigate, loadSession]);

  const retry = useCallback(() => {
    clearLoginGuard();
    setError(null);
    setLoading(true);
    loadSession()
      .catch((e: unknown) => {
        const msg = describe(e);
        if (msg) setError(msg);
      })
      .finally(() => setLoading(false));
  }, [loadSession]);

  useEffect(() => {
    const onExpired = () => setUser(null);
    mgr.events.addSilentRenewError(onExpired);
    mgr.events.addUserSignedOut(onExpired);
    return () => {
      mgr.events.removeSilentRenewError(onExpired);
      mgr.events.removeUserSignedOut(onExpired);
    };
  }, [mgr]);

  const value = useMemo<AuthState>(
    () => ({ user, loading, error, login, signIn, logout, token, retry }),
    [user, loading, error, login, signIn, logout, token, retry],
  );

  if (isSilent) return null;
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
