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

// Warm accent pairs: LIGHT theme only (the dark theme does not define or use the orange tokens).
const LIGHT_ACCENT_PAIRS: Array<[string, string, number]> = [
  ['--accent-text', '--surface', 4.5], // orange text on cards
  ['--accent-text', '--bg', 4.5], // orange text on the warm page background
  ['--accent-text', '--accent-soft', 4.5], // pending chips (tint + text)
  ['--accent-text', '--accent-wash', 4.5],
  ['--accent-text', '--row-hover', 4.5],
  ['--nav-active-text', '--nav-active-bg', 4.5], // navy text on the orange-tinted active nav item
  ['--text', '--nav-active-bg', 4.5],
  ['--on-accent', '--accent-strong', 4.5], // white on the filled orange call to action
  ['--on-accent', '--accent-strong-hover', 4.5],
  ['--on-primary', '--tab-active-bg', 4.5], // selected tab keeps white-on-blue
  ['--text', '--row-hover', 4.5],
  ['--text', '--row-zebra', 4.5],
  ['--text-muted', '--bg', 4.5],
  ['--accent', '--surface', 3], // orange bars/underlines/top rules
  ['--accent', '--bg', 3],
  ['--accent-strong', '--surface', 3],
  ['--border-strong', '--surface-2', 3],
];
describe('contrast of the warm accent (light)', () => {
  const vars = block('light');
  it.each(LIGHT_ACCENT_PAIRS)('%s on %s >= %f', (fg, bg, min) => {
    const r = ratio(vars[fg], vars[bg]);
    console.log(`CONTRAST light ${fg} on ${bg}: ${r.toFixed(2)} (min ${min})`);
    expect(r).toBeGreaterThanOrEqual(min);
  });
  it('the page background is a faint warm off-white (red >= blue, not yellowish) and cards stay white', () => {
    const rgb = (h: string) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16));
    const [r, g, b] = rgb(vars['--bg']);
    expect(r).toBeGreaterThanOrEqual(g);
    expect(g).toBeGreaterThan(b);
    expect(r - b).toBeLessThanOrEqual(14);
    expect(vars['--surface']).toBe('#ffffff');
  });
});

describe('the dark theme stays free of the warm accent', () => {
  const dark = block('dark');
  it('defines none of the orange tokens', () => {
    for (const k of Object.keys(dark)) expect(k, k).not.toMatch(/^--(orange|accent-(strong|soft|wash|border|sun)|on-accent|hero-warm)/);
  });
  it('every rule painting orange outside the token blocks is scoped to the non-dark theme', () => {
    const rules = css.split('/* ---------- warm accents').pop()!.split('\n').filter((l) => /var\(--(accent|hero-warm|on-accent)/.test(l));
    expect(rules.length).toBeGreaterThan(5);
    const before = css.split('/* ---------- warm accents')[0].split('/* ---------- base ---------- */')[1];
    expect(before).not.toMatch(/var\(--(accent(?!-text)|orange|hero-warm|on-accent)/);
  });
  it('the active nav item (NavLink class "active") gets the orange bar in light only; dark keeps the blue bar', () => {
    expect(css).toMatch(/html:not\(\[data-theme="dark"\]\) \.sidenav a\.active \{ box-shadow: inset 3px 0 var\(--accent\);/);
    expect(css).toMatch(/^\.sidenav a\.active \{[^}]*inset 3px 0 var\(--primary-bg\)/m);
  });
  it('dark logo sun and hero are the original sand values', () => {
    expect(dark['--logo-sun']).toBe('#f0c77a');
    expect(dark['--accent-text']).toBe('#f0c274');
    expect(block('light')['--logo-sun']).not.toBe(dark['--logo-sun']);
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
