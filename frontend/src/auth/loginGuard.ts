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

/** An explicit click may retry after this long even if a redirect seems in flight (e.g. a page restored from the back/forward cache). */
const STALE_INFLIGHT_MS = 3_000;

/**
 * Starts a login redirect at most once at a time (single-flight). AUTOMATIC logins (API 401, route guard) also refuse to
 * start another redirect within 30 seconds of the previous one (loop guard: valid token but the server answers 401).
 * An EXPLICIT login (the user clicked Sign in) skips that time window: a person may sign in again right away.
 */
export function guardedLogin(
  redirect: () => void | Promise<unknown>,
  onBlocked: () => void,
  opts: { explicit?: boolean } = {},
): void {
  const sinceLast = Date.now() - lastRedirectAt();
  if (inFlight && !(opts.explicit && sinceLast >= STALE_INFLIGHT_MS)) return;
  if (!opts.explicit && sinceLast < WINDOW_MS) {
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
