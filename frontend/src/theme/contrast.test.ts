import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const css = readFileSync('src/styles/theme.css', 'utf8');

function block(theme: 'light' | 'dark'): Record<string, string> {
  const re = new RegExp(`\\[data-theme="${theme}"\\][^{]*\\{([^}]*)\\}`);
  const m = re.exec(css);
  if (!m) throw new Error(`no ${theme} block`);
  const vars: Record<string, string> = {};
  for (const d of m[1].matchAll(/(--[\w-]+)\s*:\s*([^;]+);/g)) vars[d[1]] = d[2].trim();
  return vars;
}

function lum(hex: string): number {
  const h = hex.replace('#', '');
  const [r, g, b] = [0, 2, 4].map((i) => {
    const c = parseInt(h.slice(i, i + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
export function ratio(a: string, b: string): number {
  const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
}

// [foreground token, background token, minimum]
const PAIRS: Array<[string, string, number]> = [
  ['--text', '--bg', 4.5],
  ['--text', '--surface', 4.5],
  ['--text', '--surface-2', 4.5],
  ['--text-muted', '--bg', 4.5],
  ['--text-muted', '--surface', 4.5],
  // Disabled controls are exempt from WCAG 1.4.3; held to the 3:1 large-text/UI threshold anyway.
  ['--text-disabled', '--surface', 3],
  ['--text-disabled', '--surface-2', 3], // disabled button label on its background
  // Hero strip text (white on the gradient, both ends) and the logo wordmark/tagline.
  ['--hero-text', '--hero-from', 4.5],
  ['--hero-text', '--hero-to', 4.5],
  ['--logo-name', '--surface', 4.5],
  ['--logo-name', '--bg', 4.5],
  ['--logo-rfp', '--surface', 4.5],
  ['--logo-rfp', '--bg', 4.5],
  ['--link', '--bg', 4.5],
  ['--link', '--surface', 4.5],
  ['--on-primary', '--primary-bg', 4.5],
  ['--on-primary', '--primary-bg-hover', 4.5],
  ['--on-danger', '--danger-solid', 4.5],
  ['--nav-active-text', '--nav-active-bg', 4.5],
  ['--on-primary', '--tab-active-bg', 4.5],
  ['--success-fg', '--success-bg', 4.5],
  ['--warning-fg', '--warning-bg', 4.5],
  ['--danger-fg', '--danger-bg', 4.5],
  ['--info-fg', '--info-bg', 4.5],
  ['--badge-neutral-fg', '--badge-neutral-bg', 4.5],
  ['--accent-text', '--surface', 4.5],
  ['--text', '--input-bg', 4.5],
  ['--placeholder', '--input-bg', 4.5],
  // UI boundaries / focus (3:1)
  ['--border-strong', '--surface', 3],
  ['--border-strong', '--bg', 3],
  ['--focus-ring-color', '--surface', 3],
  ['--focus-ring-color', '--bg', 3],
  ['--primary-bg', '--surface', 3],
];

describe.each(['light', 'dark'] as const)('contrast (%s)', (theme) => {
  const vars = block(theme);
  const rows: string[] = [];
  it.each(PAIRS)('%s on %s >= %f', (fg, bg, min) => {
    expect(vars[fg], fg).toMatch(/^#[0-9a-f]{6}$/i);
    expect(vars[bg], bg).toMatch(/^#[0-9a-f]{6}$/i);
    const r = ratio(vars[fg], vars[bg]);
    rows.push(`${theme} ${fg} on ${bg}: ${r.toFixed(2)} (min ${min})`);
    console.log(`CONTRAST ${theme} ${fg} on ${bg}: ${r.toFixed(2)} (min ${min})`);
    expect(r).toBeGreaterThanOrEqual(min);
  });
});

describe('theme.css structure', () => {
  it('sets color-scheme per theme and has a primary scale', () => {
    expect(css).toMatch(/\[data-theme="light"\][^{]*\{[^}]*color-scheme:\s*light/);
    expect(css).toMatch(/\[data-theme="dark"\][^{]*\{[^}]*color-scheme:\s*dark/);
    // Any subtree marked data-theme=light (the Creator paper) gets the light palette, not just <html>.
    expect(css).toMatch(/:root,\s*\[data-theme="light"\]\s*\{/);
    for (const n of [50, 100, 200, 300, 400, 500, 600, 700, 800, 900]) expect(css).toContain(`--primary-${n}:`);
  });
});
