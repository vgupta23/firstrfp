import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, configureApi } from './client';

const login = vi.fn();
const fetchMock = vi.fn();

beforeEach(() => {
  login.mockReset();
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  configureApi({ token: () => Promise.resolve('tok-123'), login });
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

  it('triggers login on 401', async () => {
    fetchMock.mockResolvedValue(new Response('', { status: 401 }));
    await expect(api('/api/x')).rejects.toMatchObject({ status: 401 });
    expect(login).toHaveBeenCalledTimes(1);
  });

  it('returns undefined for 204', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 204 }));
    await expect(api('/api/x', { method: 'DELETE' })).resolves.toBeUndefined();
  });
});
