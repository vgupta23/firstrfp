import { test as base, expect } from '@playwright/test';
import { guardContext, type ConsoleGuard } from './console';

/**
 * `test` with a `guard` fixture: collects CSP violations and unhandled page errors on the test's context and fails
 * the test when any occurred. (Lifecycle specs with long-lived contexts call guardContext/drain themselves.)
 */
export const test = base.extend<{ guard: ConsoleGuard }>({
  guard: async ({ context }, use) => {
    const g = guardContext(context);
    await use(g);
    expect(g.drain(), 'CSP violations / unhandled page errors').toEqual([]);
  },
});
export { expect };
