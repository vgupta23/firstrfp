import { beforeEach, describe, expect, it, vi } from 'vitest';

async function freshGuard() {
  vi.resetModules(); // inFlight is module state
  return import('./loginGuard');
}

describe('guardedLogin', () => {
  beforeEach(() => {
    window.sessionStorage.clear();
  });

  it('starts one redirect at a time', async () => {
    const { guardedLogin } = await freshGuard();
    const redirect = vi.fn(() => new Promise<void>(() => {}));
    const blocked = vi.fn();
    guardedLogin(redirect, blocked);
    guardedLogin(redirect, blocked);
    expect(redirect).toHaveBeenCalledTimes(1);
    expect(blocked).not.toHaveBeenCalled();
  });

  it('resets in-flight and reports blocked when the redirect rejects, so a later attempt can start', async () => {
    const { guardedLogin } = await freshGuard();
    const blocked = vi.fn();
    guardedLogin(() => Promise.reject(new Error('discovery failed')), blocked);
    await vi.waitFor(() => expect(blocked).toHaveBeenCalledTimes(1));

    const retry = vi.fn(() => new Promise<void>(() => {}));
    guardedLogin(retry, blocked);
    expect(retry).toHaveBeenCalledTimes(1);
  });

  it('also recovers when the redirect throws synchronously', async () => {
    const { guardedLogin } = await freshGuard();
    const blocked = vi.fn();
    guardedLogin(() => {
      throw new Error('boom');
    }, blocked);
    expect(blocked).toHaveBeenCalledTimes(1);
    const retry = vi.fn();
    guardedLogin(retry, blocked);
    expect(retry).toHaveBeenCalledTimes(1);
  });

  describe('explicit sign-in (user click)', () => {
    it('skips the 30 s window: signing in again within 30 s (a new page load of the SPA) redirects again', async () => {
      const blocked = vi.fn();
      const first = vi.fn(() => Promise.resolve());
      (await freshGuard()).guardedLogin(first, blocked, { explicit: true });
      // Keycloak "Register your company" -> /register is a full page load: module state (inFlight) is gone, sessionStorage stays
      const second = vi.fn(() => Promise.resolve());
      (await freshGuard()).guardedLogin(second, blocked, { explicit: true });
      expect(first).toHaveBeenCalledTimes(1);
      expect(second).toHaveBeenCalledTimes(1);
      expect(blocked).not.toHaveBeenCalled();
    });

    it('is still single-flight: no second redirect while one has just started', async () => {
      const { guardedLogin } = await freshGuard();
      const blocked = vi.fn();
      const first = vi.fn(() => new Promise<void>(() => {}));
      const second = vi.fn();
      guardedLogin(first, blocked, { explicit: true });
      guardedLogin(second, blocked, { explicit: true });
      expect(first).toHaveBeenCalledTimes(1);
      expect(second).not.toHaveBeenCalled();
      expect(blocked).not.toHaveBeenCalled();
    });

    it('can retry after a redirect that never left the page (back button) once it is stale', async () => {
      const { guardedLogin } = await freshGuard();
      vi.useFakeTimers();
      try {
        const first = vi.fn(() => new Promise<void>(() => {}));
        const second = vi.fn(() => new Promise<void>(() => {}));
        guardedLogin(first, vi.fn(), { explicit: true });
        vi.advanceTimersByTime(5_000);
        guardedLogin(second, vi.fn(), { explicit: true });
        expect(second).toHaveBeenCalledTimes(1);
      } finally {
        vi.useRealTimers();
      }
    });

    it('automatic logins stay blocked within 30 s, even right after an explicit one', async () => {
      const blocked = vi.fn();
      (await freshGuard()).guardedLogin(() => Promise.resolve(), blocked, { explicit: true });
      const auto = vi.fn();
      (await freshGuard()).guardedLogin(auto, blocked);
      expect(auto).not.toHaveBeenCalled();
      expect(blocked).toHaveBeenCalledTimes(1);
    });
  });
});
