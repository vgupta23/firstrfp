import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { THEME_KEY, ThemeProvider, useTheme } from './ThemeProvider';
import { ThemeToggle } from './ThemeToggle';

type Listener = (e: { matches: boolean }) => void;

function mockMatchMedia(dark: boolean) {
  const listeners = new Set<Listener>();
  const mql = {
    matches: dark,
    media: '(prefers-color-scheme: dark)',
    addEventListener: (_: string, l: Listener) => listeners.add(l),
    removeEventListener: (_: string, l: Listener) => listeners.delete(l),
    addListener: (l: Listener) => listeners.add(l),
    removeListener: (l: Listener) => listeners.delete(l),
  };
  window.matchMedia = vi.fn().mockReturnValue(mql) as unknown as typeof window.matchMedia;
  return {
    setOs(next: boolean) {
      mql.matches = next;
      listeners.forEach((l) => l({ matches: next }));
    },
  };
}

function Probe() {
  const { theme } = useTheme();
  return <span data-testid="t">{theme}</span>;
}

const renderApp = () =>
  render(
    <ThemeProvider>
      <Probe />
      <ThemeToggle />
    </ThemeProvider>,
  );

describe('ThemeProvider', () => {
  beforeEach(() => {
    window.localStorage.clear();
    delete document.documentElement.dataset.theme;
  });
  afterEach(() => vi.restoreAllMocks());

  it('defaults to dark when the OS prefers dark', () => {
    mockMatchMedia(true);
    renderApp();
    expect(screen.getByTestId('t')).toHaveTextContent('dark');
    expect(document.documentElement.dataset.theme).toBe('dark');
  });

  it('defaults to light when the OS prefers light', () => {
    mockMatchMedia(false);
    renderApp();
    expect(document.documentElement.dataset.theme).toBe('light');
  });

  it('toggles, updates the document, the label and aria-pressed, and persists', async () => {
    mockMatchMedia(false);
    renderApp();
    const btn = screen.getByRole('button', { name: 'Dark mode' });
    expect(btn).toHaveAttribute('aria-pressed', 'false');
    expect(btn).toHaveAttribute('title', 'Switch to dark mode');
    await userEvent.click(btn);
    expect(document.documentElement.dataset.theme).toBe('dark');
    // one accessible name, state carried by aria-pressed only
    const back = screen.getByRole('button', { name: 'Dark mode' });
    expect(back).toHaveAttribute('aria-pressed', 'true');
    expect(back).toHaveAttribute('title', 'Switch to light mode');
    expect(window.localStorage.getItem('firstrfp-theme')).toBe('dark');
  });

  it('restores a stored choice on mount, over the OS preference', () => {
    mockMatchMedia(true);
    window.localStorage.setItem('firstrfp-theme', 'light');
    renderApp();
    expect(document.documentElement.dataset.theme).toBe('light');
  });

  it('follows OS changes until the user chooses explicitly', async () => {
    const os = mockMatchMedia(false);
    renderApp();
    act(() => os.setOs(true));
    expect(document.documentElement.dataset.theme).toBe('dark');
    await userEvent.click(screen.getByRole('button', { name: 'Dark mode' }));
    expect(document.documentElement.dataset.theme).toBe('light');
    act(() => os.setOs(true));
    expect(document.documentElement.dataset.theme).toBe('light');
  });

  it('works when localStorage throws', async () => {
    mockMatchMedia(false);
    vi.spyOn(window.localStorage, 'getItem').mockImplementation(() => {
      throw new Error('blocked');
    });
    vi.spyOn(window.localStorage, 'setItem').mockImplementation(() => {
      throw new Error('blocked');
    });
    renderApp();
    expect(document.documentElement.dataset.theme).toBe('light');
    await userEvent.click(screen.getByRole('button', { name: 'Dark mode' }));
    expect(document.documentElement.dataset.theme).toBe('dark');
  });

  it('updates when another tab changes the stored choice (validated values only)', () => {
    mockMatchMedia(false);
    renderApp();
    act(() => {
      window.dispatchEvent(new StorageEvent('storage', { key: THEME_KEY, newValue: 'dark' }));
    });
    expect(document.documentElement.dataset.theme).toBe('dark');
    act(() => {
      window.dispatchEvent(new StorageEvent('storage', { key: THEME_KEY, newValue: 'purple' }));
    });
    expect(document.documentElement.dataset.theme).toBe('light'); // invalid -> back to OS preference
    act(() => {
      window.dispatchEvent(new StorageEvent('storage', { key: 'other', newValue: 'dark' }));
    });
    expect(document.documentElement.dataset.theme).toBe('light');
  });

  it('keeps the theme-color meta in sync', async () => {
    mockMatchMedia(false);
    const meta = document.createElement('meta');
    meta.name = 'theme-color';
    meta.content = '#000000';
    document.head.appendChild(meta);
    renderApp();
    expect(meta.content).toBe('#1d4ed8');
    await userEvent.click(screen.getByRole('button', { name: 'Dark mode' }));
    expect(meta.content).toBe('#0a1226');
    meta.remove();
  });

  it('useTheme outside a provider throws in dev/test builds', () => {
    const spy = vi.spyOn(console, 'error').mockImplementation(() => {});
    expect(() => render(<Probe />)).toThrow(/ThemeProvider/);
    spy.mockRestore();
  });

  it('works without matchMedia', () => {
    // @ts-expect-error simulate an environment without matchMedia
    window.matchMedia = undefined;
    renderApp();
    expect(document.documentElement.dataset.theme).toBe('light');
  });
});
