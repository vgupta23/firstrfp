import { useEffect, type ReactNode } from 'react';
import { useAuth } from './AuthContext';

export function RequireRole({ roles, children }: { roles: string[]; children: ReactNode }) {
  const { user, loading, error, login } = useAuth();
  const needsLogin = !loading && !user && !error;

  useEffect(() => {
    if (needsLogin) login();
  }, [needsLogin, login]);

  if (loading) return <p role="status">Loading…</p>;
  if (error) return <p role="alert">Could not load your session: {error}</p>;
  if (!user) return <p role="status">Redirecting to sign in…</p>;
  if (!user.roles.some((r) => roles.includes(r))) {
    return <p role="alert">You are not allowed to view this page.</p>;
  }
  return <>{children}</>;
}
