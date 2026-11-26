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
});
