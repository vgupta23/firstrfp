import { test, expect } from './support/fixtures';
import { loginAs } from './support/auth';
import { env } from './support/env';
import { RUN } from './support/data';
import { clearMailFor, firstLink, waitForMail } from './support/mailpit';

// Scenario H: admin user management. The seeded accounts are never disabled or demoted.

test('H. admin creates an SME user and cannot demote themselves', async ({ page, guard }) => {
  const email = `e2e-sme-${RUN}@example.test`;
  await clearMailFor(email);
  await loginAs(page, 'admin', { otp: true });
  await page.goto('/admin');
  await expect(page.getByRole('heading', { name: 'Admin', exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Internal users' })).toBeVisible();
  await expect(page.getByRole('row', { name: /sme/ }).first()).toBeVisible();

  await page.getByLabel('Email', { exact: true }).fill(email);
  await page.getByLabel('First name').fill('E2E');
  await page.getByLabel('Last name').fill(`Sme ${RUN}`);
  await page.getByLabel('Role', { exact: true }).selectOption('sme_role');
  await page.getByRole('button', { name: 'Create user' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'A set-password email was sent' })).toContainText(email);

  const mail = await waitForMail(email);
  expect(new URL(firstLink(mail)).host).toBe(new URL(env('E2E_KEYCLOAK_URL')).host); // not completed on purpose

  // Self-demotion: the admin role checkbox of the own row is locked in the UI ...
  const myEmail = (await page.locator('.topbar-email').textContent())!.trim();
  const own = page.getByRole('row').filter({ hasText: myEmail }).first();
  const lockedBox = own.getByRole('checkbox', { name: /admin_role/ });
  await expect(lockedBox).toBeDisabled();
  await expect(lockedBox).toHaveAttribute('title', /cannot remove your own admin role/);
  // ... and the API refuses it too (curated message), called with the browser session's own token.
  const status = await page.evaluate(async () => {
    const key = Object.keys(sessionStorage).find((k) => k.startsWith('oidc.user:'))!;
    const tok = JSON.parse(sessionStorage.getItem(key)!).access_token as string;
    const hdr = { authorization: `Bearer ${tok}`, 'content-type': 'application/json' };
    const users = (await (await fetch('/api/admin/users?first=0&max=50', { headers: hdr })).json()) as Array<{ id: string; email: string }>;
    const me = JSON.parse(atob(tok.split('.')[1])).email as string;
    const self = users.find((u) => u.email.toLowerCase() === me.toLowerCase())!;
    const res = await fetch(`/api/admin/users/${self.id}/roles`, { method: 'PUT', headers: hdr, body: JSON.stringify({ roles: ['sme_role'] }) });
    return { code: res.status, body: await res.text() };
  });
  expect(status.code).toBe(409);
  expect(status.body).toMatch(/own admin role|administrator must remain/i);
  expect(guard.fatal).toEqual([]);
});
