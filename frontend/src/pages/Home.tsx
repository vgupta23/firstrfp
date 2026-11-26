import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { AuthError } from '../auth/AuthError';
import { landingFor } from '../auth/roles';
import { PublicShell } from '../components/PublicShell';
import { Splash } from '../components/Splash';
import { Landing } from './Landing';

function Shell({ children }: { children: ReactNode }) {
  return (
    <PublicShell>
      <Splash>{children}</Splash>
    </PublicShell>
  );
}

/**
 * "/": signed-in users go to their landing page by role; visitors see the public landing page (no auto-redirect).
 * While the session is being resolved only a loading message is shown, so a valid session never flashes the landing page.
 */
export function Home() {
  const { user, loading, error } = useAuth();

  if (loading) return <Shell><p role="status">Loading…</p></Shell>;
  if (error) return <PublicShell><AuthError message={error} /></PublicShell>;
  if (!user) return <Landing />;
  const target = landingFor(user.roles);
  if (!target)
    return (
      <Shell>
        <p role="alert" className="error">
          Your account has no role assigned for this portal. Contact an administrator.
        </p>
      </Shell>
    );
  return <Navigate to={target} replace />;
}
