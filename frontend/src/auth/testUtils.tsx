import type { ReactNode } from 'react';
import { vi } from 'vitest';
import { AuthContext, type AuthState } from './AuthContext';

export function authValue(
  roles: string[] | null,
  over: Partial<AuthState> = {},
  userId = 'user-1',
): AuthState {
  return {
    user: roles ? { userId, email: 'u@example.com', roles } : null,
    loading: false,
    login: vi.fn(),
    signIn: vi.fn(),
    logout: vi.fn(),
    token: () => Promise.resolve('tok'),
    ...over,
  };
}

export function WithAuth({ value, children }: { value: AuthState; children: ReactNode }) {
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
