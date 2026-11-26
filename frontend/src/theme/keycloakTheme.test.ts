import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

// vitest runs with cwd = frontend/
const THEME = resolve('..', 'keycloak/themes/firstrfp/login');
const read = (p: string) => readFileSync(resolve(THEME, p), 'utf8');
const css = read('resources/css/firstrfp.css');
const spa = readFileSync('src/styles/theme.css', 'utf8');

/** The custom properties declared by the first rule whose selector matches `selector` inside `scope`. */
function vars(scope: string, selector: RegExp): Record<string, string> {
  const m = new RegExp(selector.source + '\\s*\\{([^}]*)\\}').exec(scope);
  if (!m) throw new Error(`no block for ${selector}`);
  const out: Record<string, string> = {};
  for (const d of m[m.length - 1].matchAll(/(--[\w-]+)\s*:\s*([^;]+);/g)) out[d[1]] = d[2].trim();
  return out;
}
const darkScope = /@media \(prefers-color-scheme: dark\)\s*\{([\s\S]*?)\n\}\n/.exec(css)?.[1] ?? '';
const light = vars(css, /(?:^|\n):root/);
const dark = vars(darkScope, /:root/);
const spaLight = vars(spa, /:root, \[data-theme="light"\]/);
const spaDark = vars(spa, /html\[data-theme="dark"\]/);

function lum(hex: string): number {
  const h = hex.replace('#', '');
  const [r, g, b] = [0, 2, 4].map((i) => {
    const c = parseInt(h.slice(i, i + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
function ratio(a: string, b: string): number {
  const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
}

describe('keycloak login theme files', () => {
  it('theme.properties extends keycloak.v2 and declares the stylesheet', () => {
    const props = read('theme.properties');
    expect(props).toMatch(/^parent=keycloak\.v2$/m);
    expect(props).toMatch(/^styles=.*css\/firstrfp\.css/m);
  });
  it('ships the css, logo, favicon and message overrides', () => {
    for (const f of ['resources/css/firstrfp.css', 'resources/img/logo.svg', 'resources/img/favicon.svg', 'resources/img/favicon.ico', 'resources/img/ridges.svg', 'messages/messages_en.properties'])
      expect(existsSync(resolve(THEME, f)), f).toBe(true);
  });
  it('css has the OS-driven dark block and no JavaScript hooks', () => {
    expect(css).toMatch(/@media \(prefers-color-scheme: dark\)/);
    expect(Object.keys(dark).length).toBeGreaterThan(20);
    expect(read('theme.properties')).not.toMatch(/^scripts=/m);
  });
  it('uses no remote URLs (comments and the SVG xmlns excepted)', () => {
    for (const f of ['resources/css/firstrfp.css', 'resources/img/logo.svg', 'resources/img/favicon.svg', 'resources/img/ridges.svg', 'theme.properties']) {
      const text = read(f).replace(/\/\*[\s\S]*?\*\//g, '').replace(/<!--[\s\S]*?-->/g, '').replace(/xmlns(:\w+)?="[^"]*"/g, '')
        .replace(/^#.*$/gm, '');
      expect(text, f).not.toMatch(/https?:\/\//i);
      expect(text, f).not.toMatch(/@import|\/\/cdn\./i);
    }
  });
});

describe('keycloak theme tokens stay in sync with the SPA', () => {
  const same = ['--bg', '--surface', '--surface-2', '--border', '--border-strong', '--text', '--text-muted', '--link', '--placeholder', '--input-bg',
    '--primary-bg', '--primary-bg-hover', '--on-primary', '--danger-solid', '--focus-ring-color', '--success-fg', '--success-bg', '--warning-fg',
    '--warning-bg', '--danger-fg', '--danger-bg', '--info-fg', '--info-bg', '--hero-from', '--hero-to'];
  it.each(same)('%s equals the SPA value in both schemes', (t) => {
    expect(light[t], `light ${t}`).toBe(spaLight[t]);
    expect(dark[t], `dark ${t}`).toBe(spaDark[t]);
  });
});

describe('keycloak warm accent (light only)', () => {
  const orange = ['--accent', '--accent-strong', '--accent-strong-hover', '--accent-soft', '--accent-border', '--on-accent', '--accent-sun', '--hero-warm', '--accent-text'];
  it.each(orange)('%s equals the SPA light value', (t) => {
    expect(light[t], t).toBe(spaLight[t]);
  });
  it('the keycloak dark block defines no orange tokens other than the original sand --accent-text', () => {
    for (const k of Object.keys(dark)) expect(k, k).not.toMatch(/^--(accent(?!-text$)|on-accent|hero-warm)/);
    expect(dark['--accent-text']).toBe(spaDark['--accent-text']);
  });
  it('orange rules live inside @media not (prefers-color-scheme: dark)', () => {
    const tail = css.split('/* ---------- warm accents')[1] ?? '';
    expect(tail).toMatch(/^[^\n]*\n@media not \(prefers-color-scheme: dark\)/);
    expect(tail).toContain('#kc-supplier-register a');
  });
  it('orange text and filled buttons reach AA', () => {
    for (const [fg, bg] of [['--on-accent', '--accent-strong'], ['--on-accent', '--accent-strong-hover'], ['--accent-text', '--accent-soft']] as const)
      expect(ratio(light[fg], light[bg]), `${fg} on ${bg}`).toBeGreaterThanOrEqual(4.5);
    expect(ratio(light['--accent'], light['--surface'])).toBeGreaterThanOrEqual(3);
  });
});

const PAIRS: Array<[string, string, number]> = [
  ['--text', '--surface', 4.5], ['--text-muted', '--surface', 4.5], ['--text', '--surface-2', 4.5],
  ['--link', '--surface', 4.5], ['--link', '--surface-2', 4.5],
  ['--on-primary', '--primary-bg', 4.5], ['--on-primary', '--primary-bg-hover', 4.5],
  ['--text', '--input-bg', 4.5], ['--placeholder', '--input-bg', 4.5],
  ['--danger-fg', '--surface', 4.5], // inline field error text
  ['--success-fg', '--success-bg', 4.5], ['--warning-fg', '--warning-bg', 4.5], ['--danger-fg', '--danger-bg', 4.5], ['--info-fg', '--info-bg', 4.5],
  ['--hero-text', '--hero-from', 4.5], ['--hero-text', '--hero-to', 4.5],
  // UI boundaries / focus (3:1)
  ['--border-strong', '--surface', 3], ['--border-strong', '--input-bg', 3], ['--focus-ring-color', '--surface', 3], ['--primary-bg', '--surface', 3],
];
describe.each([['light', light], ['dark', dark]] as const)('keycloak theme contrast (%s)', (name, v) => {
  it.each(PAIRS)('%s on %s >= %f', (fg, bg, min) => {
    const r = ratio(v[fg], v[bg]);
    console.log(`KC-CONTRAST ${name} ${fg} on ${bg}: ${r.toFixed(2)} (min ${min})`);
    expect(r).toBeGreaterThanOrEqual(min);
  });
});

describe('supplier registration link on the login page', () => {
  const ftl = read('login.ftl');
  const template = JSON.parse(readFileSync(resolve('..', 'keycloak/rfi-realm.template.json'), 'utf8')) as {
    clients: { clientId: string; rootUrl?: string; baseUrl?: string }[];
  };

  it('login.ftl links to <client baseUrl>/register with a fallback and adds no script', () => {
    expect(ftl).toContain("client.baseUrl?remove_ending('/')}/register");
    expect(ftl).toContain('supplierRegisterFallback');
    expect(ftl).toContain('displayInfo=true');
    expect(ftl.match(/<script/g)?.length).toBe(1); // only the stock password-visibility module
    expect(ftl).toContain('passwordVisibility.js');
    expect(read('messages/messages_en.properties')).toMatch(/supplierRegisterLink=Register your company/);
  });

  it('the realm template gives the SPA client a base URL (fresh installs)', () => {
    const spaClient = template.clients.find((c) => c.clientId === 'rfi-portal-spa');
    expect(spaClient?.rootUrl).toBe('http://localhost:5173');
    expect(spaClient?.baseUrl).toBe('http://localhost:5173/');
  });
});
