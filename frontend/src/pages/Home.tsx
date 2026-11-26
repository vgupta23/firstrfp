import { useEffect } from 'react';
import { Navigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { AuthError } from '../auth/AuthError';
import { landingFor } from '../auth/roles';
import { Splash } from '../components/Splash';

export function Home() {
  const { user, loading, error, login } = useAuth();
  const needsLogin = !loading && !user && !error;

  useEffect(() => {
    if (needsLogin) login();
  }, [needsLogin, login]);

  if (loading) return (
      <Splash>
        <p role="status">Loading…</p>
      </Splash>
    );
  if (error) return <AuthError message={error} />;
  if (!user) return (
      <Splash>
        <p role="status">Redirecting to sign in…</p>
      </Splash>
    );
  const target = landingFor(user.roles);
  if (!target) return (
      <Splash>
        <p role="alert" className="error">
          Your account has no role assigned for this portal. Contact an administrator.
        </p>
      </Splash>
    );
  return <Navigate to={target} replace />;
}
