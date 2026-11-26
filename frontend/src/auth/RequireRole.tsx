import { useEffect, type ReactNode } from 'react';
import { useAuth } from './AuthContext';
import { Splash } from '../components/Splash';
import { AuthError } from './AuthError';

export function RequireRole({ roles, children }: { roles: string[]; children: ReactNode }) {
  const { user, loading, error, login } = useAuth();
  const needsLogin = !loading && !user && !error;

  useEffect(() => {
    if (needsLogin) login();
  }, [needsLogin, login]);

  if (loading)
    return (
      <Splash>
        <p role="status">Loading…</p>
      </Splash>
    );
  if (error) return <AuthError message={error} />;
  if (!user)
    return (
      <Splash>
        <p role="status">Redirecting to sign in…</p>
      </Splash>
    );
  if (!user.roles.some((r) => roles.includes(r))) {
    return (
      <Splash>
        <p role="alert" className="error">
          You are not allowed to view this page.
        </p>
      </Splash>
    );
  }
  return <>{children}</>;
}
