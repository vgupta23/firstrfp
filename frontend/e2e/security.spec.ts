import { test, expect } from './support/fixtures';
import { loginAs } from './support/auth';
import { env } from './support/env';

// Scenario I: security and regression checks through the browser and the public endpoints.

test.describe('I. security checks', () => {
  test('unauthenticated /api/me is 401 through the SPA origin', async ({ request }) => {
    const res = await request.get('/api/me');
    expect(res.status()).toBe(401);
  });

  test('Keycloak login page is themed and free of CSP violations', async ({ page, guard }) => {
    await page.goto('/rfis'); // a protected route sends the visitor to the login page
    await page.locator('#username').waitFor({ timeout: 30_000 });
    await expect(page).toHaveTitle(/FirstRFP/);
    expect(guard.fatal).toEqual([]);
  });

  test('direct grant via admin-cli is rejected', async () => {
    const res = await fetch(`${env('E2E_KEYCLOAK_URL')}/realms/rfi/protocol/openid-connect/token`, {
      method: 'POST',
      headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        grant_type: 'password',
        client_id: 'admin-cli',
        username: 'sme',
        password: env('E2E_SEED_PASSWORD'),
      }),
    });
    const body = (await res.json()) as Record<string, unknown>;
    expect(res.ok).toBe(false);
    expect(body.access_token).toBeUndefined();
    expect(typeof body.error).toBe('string');
  });

  test('API refuses a foreign Origin preflight', async () => {
    const res = await fetch(`${env('E2E_BASE_URL')}/api/me`, {
      method: 'OPTIONS',
      headers: {
        origin: 'http://evil.example',
        'access-control-request-method': 'GET',
        'access-control-request-headers': 'authorization',
      },
    });
    expect(res.headers.get('access-control-allow-origin')).toBeNull();
    expect(res.status).toBeGreaterThanOrEqual(400);
  });

  test('a vendor sees the not-allowed page on /rfis', async ({ page, guard }) => {
    await loginAs(page, 'vendor');
    await page.goto('/rfis');
    await expect(page.getByRole('alert')).toHaveText(/You are not allowed to view this page/);
    expect(guard.fatal).toEqual([]);
  });
});
