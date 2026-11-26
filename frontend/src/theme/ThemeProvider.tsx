import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';

export type Theme = 'light' | 'dark';
export const THEME_KEY = 'firstrfp-theme';
const DARK_QUERY = '(prefers-color-scheme: dark)';
const META_COLOR: Record<Theme, string> = { light: '#1d4ed8', dark: '#0a1226' };

interface ThemeValue {
  theme: Theme;
  toggleTheme(): void;
}

const FALLBACK: ThemeValue = { theme: 'light', toggleTheme: () => {} };
const ThemeContext = createContext<ThemeValue | null>(null);

function readStored(): Theme | null {
  try {
    const v = window.localStorage.getItem(THEME_KEY);
    return v === 'light' || v === 'dark' ? v : null;
  } catch {
    return null;
  }
}

function osPrefersDark(): boolean {
  try {
    return typeof window.matchMedia === 'function' && !!window.matchMedia(DARK_QUERY)?.matches;
  } catch {
    return false;
  }
}

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [explicit, setExplicit] = useState<Theme | null>(readStored);
  const [os, setOs] = useState<Theme>(() => (osPrefersDark() ? 'dark' : 'light'));
  const theme = explicit ?? os;

  // Follow OS changes (only matters while the user has not chosen explicitly).
  useEffect(() => {
    if (typeof window.matchMedia !== 'function') return;
    const mql = window.matchMedia(DARK_QUERY);
    if (!mql) return;
    const onChange = (e: { matches: boolean }) => setOs(e.matches ? 'dark' : 'light');
    if (mql.addEventListener) mql.addEventListener('change', onChange);
    else mql.addListener?.(onChange);
    return () => {
      if (mql.removeEventListener) mql.removeEventListener('change', onChange);
      else mql.removeListener?.(onChange);
    };
  }, []);

  // Another tab changed the stored choice (validated values only; a cleared key returns to the OS preference).
  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key !== null && e.key !== THEME_KEY) return;
      setExplicit(e.newValue === 'light' || e.newValue === 'dark' ? e.newValue : null);
    };
    window.addEventListener('storage', onStorage);
    return () => window.removeEventListener('storage', onStorage);
  }, []);

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    document.querySelector('meta[name="theme-color"]')?.setAttribute('content', META_COLOR[theme]);
  }, [theme]);

  const toggleTheme = useCallback(() => {
    const next: Theme = theme === 'dark' ? 'light' : 'dark';
    setExplicit(next);
    try {
      window.localStorage.setItem(THEME_KEY, next);
    } catch {
      /* storage unavailable: the choice lasts for this page view only */
    }
  }, [theme]);

  const value = useMemo(() => ({ theme, toggleTheme }), [theme, toggleTheme]);
  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}

export function useTheme(): ThemeValue {
  const value = useContext(ThemeContext);
  if (value) return value;
  // A missing provider is a programming error: fail loudly in dev/test, degrade safely in production.
  if (import.meta.env.DEV) throw new Error('useTheme must be used inside <ThemeProvider>');
  return FALLBACK;
}
