import source from '../../public/theme-init.js?raw';
import { describe, expect, it } from 'vitest';


function run(opts: { stored?: string | null; dark?: boolean; storageThrows?: boolean; noMatchMedia?: boolean }) {
  const attrs: Record<string, string> = {};
  const win: Record<string, unknown> = {
    localStorage: {
      getItem: () => {
        if (opts.storageThrows) throw new Error('blocked');
        return opts.stored ?? null;
      },
    },
  };
  if (!opts.noMatchMedia) win.matchMedia = () => ({ matches: !!opts.dark });
  const document = { documentElement: { setAttribute: (k: string, v: string) => (attrs[k] = v) } };
  new Function('window', 'document', source)(win, document);
  return attrs['data-theme'];
}

describe('public/theme-init.js', () => {
  it('uses the stored choice first', () => {
    expect(run({ stored: 'light', dark: true })).toBe('light');
    expect(run({ stored: 'dark', dark: false })).toBe('dark');
  });
  it('falls back to the OS preference', () => {
    expect(run({ dark: true })).toBe('dark');
    expect(run({ dark: false })).toBe('light');
  });
  it('ignores invalid stored values', () => {
    expect(run({ stored: 'purple', dark: true })).toBe('dark');
  });
  it('survives storage and matchMedia failures', () => {
    expect(run({ storageThrows: true, dark: true })).toBe('dark');
    expect(run({ storageThrows: true, noMatchMedia: true })).toBe('light');
  });
});
