import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { configureApi } from './client';
import { downloadVendorDocument } from './staff';

const fetchMock = vi.fn();
beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  configureApi({ token: () => Promise.resolve('secret-token'), login: vi.fn(), blocked: vi.fn() });
});
afterEach(() => vi.unstubAllGlobals());

describe('downloadVendorDocument', () => {
  it('goes through api() with the token in the header, never in the URL', async () => {
    fetchMock.mockResolvedValue(new Response('PDFDATA', { status: 200 }));
    const blob = await downloadVendorDocument('v 1', 'd1');
    expect(blob.size).toBe(7);
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('/api/vendors/v%201/documents/d1');
    expect(url).not.toContain('secret-token');
    expect(new Headers(init.headers).get('Authorization')).toBe('Bearer secret-token');
  });
});
