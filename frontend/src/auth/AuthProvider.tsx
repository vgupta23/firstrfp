import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import type { UserManager } from 'oidc-client-ts';
import { api, configureApi } from '../api/client';
import { AuthContext, type AuthState, type AuthUser } from './AuthContext';
import { createUserManager } from './oidc';

interface Me {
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

  const login = useCallback(() => {
    const returnTo = window.location.pathname + window.location.search;
    void mgr.signinRedirect({ state: { returnTo } });
  }, [mgr]);

  const logout = useCallback(() => {
    void mgr.signoutRedirect();
  }, [mgr]);

  const token = useCallback(async () => {
    let u = await mgr.getUser();
    if (!u || u.expired) {
      u = await mgr.signinSilent();
    }
    if (!u) throw new Error('Not signed in');
    return u.access_token;
  }, [mgr]);

  useEffect(() => {
    configureApi({ token, login });
    return () => configureApi(null);
  }, [token, login]);

  useEffect(() => {
    if (started.current) return;
    started.current = true;

    if (isSilent) {
      void mgr.signinSilentCallback();
      return;
    }

    const loadMe = async () => {
      const me = await api<Me>('/api/me');
      setUser({ email: me.email, roles: me.roles });
    };

    const run = async () => {
      try {
        let returnTo: string | null = null;
        if (location.pathname === '/auth/callback') {
          const signedIn = await mgr.signinRedirectCallback();
          const state = signedIn.state as { returnTo?: string } | undefined;
          returnTo = state?.returnTo && state.returnTo.startsWith('/') ? state.returnTo : '/';
        }
        const existing = await mgr.getUser();
        if (existing && !existing.expired) {
          configureApi({ token, login });
          await loadMe();
        }
        if (returnTo) navigate(returnTo, { replace: true }); // also strips ?code&state from the URL
      } catch (e) {
        setError(e instanceof Error ? e.message : 'Sign-in failed');
        if (location.pathname === '/auth/callback') navigate('/', { replace: true });
      } finally {
        setLoading(false);
      }
    };
    void run();
  }, [mgr, isSilent, location.pathname, navigate, token, login]);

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
    () => ({ user, loading, error, login, logout, token }),
    [user, loading, error, login, logout, token],
  );

  if (isSilent) return null;
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
