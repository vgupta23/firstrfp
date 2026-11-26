import type { BrowserContext, ConsoleMessage, Page } from '@playwright/test';

/**
 * Collects browser problems for every page of a context. Fatal: CSP violations and unhandled page errors.
 * Plain console errors are only kept for the report (they are mostly resource-status noise such as expected 4xx).
 */
export interface ConsoleGuard {
  fatal: string[];
  errors: string[];
  /** Returns and clears the fatal problems seen so far. */
  drain(): string[];
}

// Known benign noise, matched against console ERROR texts only (never against CSP or page errors).
const BENIGN_CONSOLE_ERRORS: RegExp[] = [
  // expected 4xx answers that tests provoke on purpose (409 closed RFI, 400 rejected upload, 401 logged-out probe)
  /Failed to load resource: the server responded with a status of (400|401|403|404|409|413|422)\b/,
];

const CSP = /Content Security Policy|Refused to (load|execute|apply|connect|frame|send|run|create)/i;

function onConsole(g: ConsoleGuard, m: ConsoleMessage, where: string): void {
  const text = m.text();
  if (CSP.test(text)) g.fatal.push(`CSP violation at ${where}: ${text}`);
  else if (m.type() === 'error' && !BENIGN_CONSOLE_ERRORS.some((r) => r.test(text))) g.errors.push(`${where}: ${text}`);
}

export function watchPage(page: Page, g: ConsoleGuard): void {
  page.on('console', (m) => onConsole(g, m, page.url()));
  page.on('pageerror', (e) => g.fatal.push(`Unhandled page error at ${page.url()}: ${e.message}`));
}

export function newGuard(): ConsoleGuard {
  const g: ConsoleGuard = {
    fatal: [],
    errors: [],
    drain() {
      const out = [...g.fatal];
      g.fatal.length = 0;
      return out;
    },
  };
  return g;
}

/** Watches every current and future page of the context. */
export function guardContext(ctx: BrowserContext): ConsoleGuard {
  const g = newGuard();
  ctx.pages().forEach((p) => watchPage(p, g));
  ctx.on('page', (p) => watchPage(p, g));
  return g;
}
