import type { ReactNode } from 'react';

/** Centered wrapper for loading / redirecting / error messages (rendered inside the app shell, which has the logo). */
export function Splash({ children }: { children: ReactNode }) {
  return <div className="splash">{children}</div>;
}
