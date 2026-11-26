import type { ReactNode } from 'react';
import { Logo } from './Logo';
import { DuneHero } from './DuneHero';
import { ThemeToggle } from '../theme/ThemeToggle';

/** Frame of the pages that need no sign-in (landing, registration): logo, theme toggle, dune hero and a card. */
export function PublicShell({ children, wide = false }: { children: ReactNode; wide?: boolean }) {
  return (
    <div className={`public-wrap${wide ? ' public-wide' : ''}`}>
      <header className="public-top">
        <Logo size={40} showWordmark />
        <ThemeToggle />
      </header>
      <DuneHero large />
      <main className="public">
        <div className="public-card">{children}</div>
      </main>
    </div>
  );
}
