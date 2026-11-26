const KEY = 'rfi.loginRedirectAt';
const WINDOW_MS = 30_000;

export const BLOCKED_MESSAGE = 'Your session could not be validated by the server. Sign out and try again.';

let inFlight = false;

function lastRedirectAt(): number {
  try {
    return Number(window.sessionStorage.getItem(KEY)) || 0;
  } catch {
    return 0;
  }
}

/**
 * Starts a login redirect at most once per page load (single-flight) and refuses to start another
 * one within 30 seconds of the previous one (loop guard: valid token but the server answers 401).
 */
export function guardedLogin(redirect: () => void | Promise<unknown>, onBlocked: () => void): void {
  if (inFlight) return;
  if (Date.now() - lastRedirectAt() < WINDOW_MS) {
    onBlocked();
    return;
  }
  inFlight = true;
  try {
    window.sessionStorage.setItem(KEY, String(Date.now()));
  } catch {
    /* sessionStorage unavailable: single-flight still applies */
  }
  // A redirect that fails (e.g. the identity provider is unreachable) must not leave the guard stuck: reset it so a
  // later attempt can start, and tell the caller.
  const failed = () => {
    inFlight = false;
    try {
      window.sessionStorage.removeItem(KEY);
    } catch {
      /* ignore */
    }
    onBlocked();
  };
  try {
    const result = redirect();
    if (result && typeof (result as Promise<unknown>).then === 'function') {
      (result as Promise<unknown>).then(undefined, failed);
    }
  } catch {
    failed();
  }
}

/** Call after the server accepted the session. */
export function clearLoginGuard(): void {
  inFlight = false;
  try {
    window.sessionStorage.removeItem(KEY);
  } catch {
    /* ignore */
  }
}
