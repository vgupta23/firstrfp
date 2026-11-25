import { config } from '../config';
import { guardedLogin } from '../auth/loginGuard';

export class ApiError extends Error {
  readonly status: number;
  /** True when the message is the server's curated `message` field (not a generic status text). */
  readonly curated: boolean;
  constructor(status: number, message: string, curated = false) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.curated = curated;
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

async function errorMessage(res: Response): Promise<{ message: string; curated: boolean }> {
  try {
    const text = await res.text();
    if (text) {
      try {
        const body = JSON.parse(text) as { message?: unknown; error?: unknown };
        if (typeof body.message === 'string' && body.message) return { message: body.message, curated: true };
        if (typeof body.error === 'string' && body.error) return { message: body.error, curated: false };
      } catch {
        /* not JSON */
      }
      return { message: text.slice(0, 500), curated: false };
    }
  } catch {
    /* ignore */
  }
  return { message: res.statusText || `HTTP ${res.status}`, curated: false };
}

async function request(path: string, init: RequestInit): Promise<Response> {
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
  if (!res.ok) {
    const m = await errorMessage(res);
    throw new ApiError(res.status, m.message, m.curated);
  }
  return res;
}

export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await request(path, init);
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

/** Authenticated download: the bearer token goes in the header, never in the URL. */
export async function apiBlob(path: string, init: RequestInit = {}): Promise<Blob> {
  return (await request(path, init)).blob();
}
