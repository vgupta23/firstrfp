import { useEffect } from 'react';
import { Navigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { AuthError } from '../auth/AuthError';
import { landingFor } from '../auth/roles';

export function Home() {
  const { user, loading, error, login } = useAuth();
  const needsLogin = !loading && !user && !error;

  useEffect(() => {
    if (needsLogin) login();
  }, [needsLogin, login]);

  if (loading) return <p role="status">Loading…</p>;
  if (error) return <AuthError message={error} />;
  if (!user) return <p role="status">Redirecting to sign in…</p>;
  const target = landingFor(user.roles);
  if (!target) return <p role="alert">Your account has no role assigned for this portal. Contact an administrator.</p>;
  return <Navigate to={target} replace />;
}
