import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, configureApi } from './client';
import { clearLoginGuard } from '../auth/loginGuard';

const login = vi.fn();
const blocked = vi.fn();
const fetchMock = vi.fn();

beforeEach(() => {
  login.mockReset();
  blocked.mockReset();
  clearLoginGuard();
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  configureApi({ token: () => Promise.resolve('tok-123'), login, blocked });
});
afterEach(() => vi.unstubAllGlobals());

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

describe('api()', () => {
  it('adds the bearer token and parses JSON', async () => {
    fetchMock.mockResolvedValue(json(200, { ok: true }));
    const out = await api<{ ok: boolean }>('/api/me');
    expect(out).toEqual({ ok: true });
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('/api/me');
    expect(new Headers(init.headers).get('Authorization')).toBe('Bearer tok-123');
  });

  it('sends JSON bodies with a JSON content type', async () => {
    fetchMock.mockResolvedValue(json(200, {}));
    await api('/api/x', { method: 'POST', body: JSON.stringify({ a: 1 }) });
    const init = fetchMock.mock.calls[0][1] as RequestInit;
    expect(new Headers(init.headers).get('Content-Type')).toBe('application/json');
  });

  it('leaves Content-Type unset for FormData', async () => {
    fetchMock.mockResolvedValue(json(200, {}));
    const fd = new FormData();
    fd.append('f', 'v');
    await api('/api/upload', { method: 'POST', body: fd, headers: { 'Content-Type': 'application/json' } });
    const init = fetchMock.mock.calls[0][1] as RequestInit;
    expect(new Headers(init.headers).has('Content-Type')).toBe(false);
    expect(init.body).toBe(fd);
  });

  it('maps non-2xx responses to ApiError with the server message', async () => {
    fetchMock.mockResolvedValue(json(422, { message: 'bad input' }));
    const err = await api('/api/x').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect(err).toMatchObject({ status: 422, message: 'bad input' });
  });

  it('uses the curated message of the backend error body and marks it curated', async () => {
    fetchMock.mockResolvedValue(
      json(409, { status: 409, error: 'Conflict', message: 'This RFI is closed', path: '/api/x' }),
    );
    const err = await api('/api/x').catch((e: unknown) => e);
    expect(err).toMatchObject({ status: 409, message: 'This RFI is closed', curated: true });
  });

  it('falls back to the reason phrase (not curated) when the body has no message', async () => {
    fetchMock.mockResolvedValue(json(400, { status: 400, error: 'Bad Request', path: '/api/x' }));
    const err = await api('/api/x').catch((e: unknown) => e);
    expect(err).toMatchObject({ status: 400, message: 'Bad Request', curated: false });
  });

  it('triggers login on 401', async () => {
    fetchMock.mockResolvedValue(new Response('', { status: 401 }));
    await expect(api('/api/x')).rejects.toMatchObject({ status: 401 });
    expect(login).toHaveBeenCalledTimes(1);
  });

  it('returns undefined for 204', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 204 }));
    await expect(api('/api/x', { method: 'DELETE' })).resolves.toBeUndefined();
  });

  it('triggers exactly one login for concurrent 401s', async () => {
    fetchMock.mockImplementation(() => Promise.resolve(new Response('', { status: 401 })));
    const results = await Promise.allSettled([api('/api/a'), api('/api/b'), api('/api/c')]);
    expect(results.every((r) => r.status === 'rejected')).toBe(true);
    expect(login).toHaveBeenCalledTimes(1);
    expect(blocked).not.toHaveBeenCalled();
  });

  it('does not redirect again when a login was started recently; reports blocked instead', async () => {
    window.sessionStorage.setItem('rfi.loginRedirectAt', String(Date.now() - 5_000));
    fetchMock.mockResolvedValue(new Response('', { status: 401 }));
    await expect(api('/api/x')).rejects.toMatchObject({ status: 401 });
    expect(login).not.toHaveBeenCalled();
    expect(blocked).toHaveBeenCalledTimes(1);
  });

  it('redirects again once the guard window has passed', async () => {
    window.sessionStorage.setItem('rfi.loginRedirectAt', String(Date.now() - 60_000));
    fetchMock.mockResolvedValue(new Response('', { status: 401 }));
    await expect(api('/api/x')).rejects.toMatchObject({ status: 401 });
    expect(login).toHaveBeenCalledTimes(1);
  });

  it('treats a token failure as an authentication failure', async () => {
    configureApi({ token: () => Promise.reject(new Error('boom')), login, blocked });
    await expect(api('/api/x')).rejects.toMatchObject({ status: 401 });
    expect(fetchMock).not.toHaveBeenCalled();
    expect(login).toHaveBeenCalledTimes(1);
  });

  it.each(['https://evil.example/x', '//evil.example/x', 'api/x', '/\\evil.example'])(
    'rejects path %s without calling fetch or fetching a token',
    async (path) => {
      const token = vi.fn(() => Promise.resolve('t'));
      configureApi({ token, login, blocked });
      await expect(api(path)).rejects.toMatchObject({ status: 400 });
      expect(token).not.toHaveBeenCalled();
      expect(fetchMock).not.toHaveBeenCalled();
    },
  );
});
