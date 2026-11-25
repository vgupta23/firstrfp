import { config } from '../config';
import { guardedLogin } from '../auth/loginGuard';

export class ApiError extends Error {
  readonly status: number;
  constructor(status: number, message: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}

interface Session {
  token(): Promise<string>;
  /** Starts the OIDC redirect (callers go through guardedLogin). */
  login(): void;
  /** Called instead of login() when the loop guard refuses another redirect. */
  blocked(): void;
}

let session: Session | null = null;

/** Called by AuthProvider so the API client can obtain tokens and trigger login. */
export function configureApi(s: Session | null): void {
  session = s;
}

async function errorMessage(res: Response): Promise<string> {
  try {
    const text = await res.text();
    if (text) {
      try {
        const body = JSON.parse(text) as { message?: unknown; error?: unknown };
        if (typeof body.message === 'string' && body.message) return body.message;
        if (typeof body.error === 'string' && body.error) return body.error;
      } catch {
        /* not JSON */
      }
      return text.slice(0, 500);
    }
  } catch {
    /* ignore */
  }
  return res.statusText || `HTTP ${res.status}`;
}

export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  if (!/^\/(?![/\\])/.test(path)) throw new ApiError(400, 'Invalid API path');
  const s = session;
  if (!s) throw new Error('API client is not configured');
  const authFailed = (): ApiError => {
    guardedLogin(s.login, s.blocked);
    return new ApiError(401, 'Authentication required');
  };
  const headers = new Headers(init.headers);
  let bearer: string;
  try {
    bearer = await s.token();
  } catch {
    throw authFailed();
  }
  headers.set('Authorization', `Bearer ${bearer}`);
  const body = init.body;
  if (body instanceof FormData) {
    headers.delete('Content-Type'); // the browser sets the multipart boundary
  } else if (typeof body === 'string' && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json'); // string bodies are JSON (use JSON.stringify)
  }

  const res = await fetch(`${config.apiUrl}${path}`, { ...init, headers });
  if (res.status === 401) {
    throw authFailed();
  }
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res));
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}
