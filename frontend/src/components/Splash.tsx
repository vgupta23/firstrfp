import type { ReactNode } from 'react';
import { Logo } from './Logo';

/** Centered branded wrapper for loading / redirecting / error screens. */
export function Splash({ children }: { children: ReactNode }) {
  return (
    <div className="splash">
      <Logo size={56} showWordmark />
      {children}
    </div>
  );
}
