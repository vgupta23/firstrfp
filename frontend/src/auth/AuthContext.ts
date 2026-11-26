import { createContext, useContext } from 'react';

export interface AuthUser {
  userId: string;
  email: string;
  roles: string[];
}

export interface AuthState {
  user: AuthUser | null;
  loading: boolean;
  /** Set when the session could not be established (e.g. /api/me failed); prevents login loops. */
  error?: string | null;
  /** Starts the OIDC login; the user comes back to `returnTo` (default: the current page). */
  login(returnTo?: string): void;
  /** Clears the error state and reloads the session. */
  retry?(): void;
  /** The user clicked Sign in: like login() but exempt from the 30 s loop guard (which only stops automatic redirects). */
  signIn(returnTo?: string): void;
  logout(): void;
  token(): Promise<string>;
}

export const AuthContext = createContext<AuthState | null>(null);

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside <AuthProvider>');
  return ctx;
}
