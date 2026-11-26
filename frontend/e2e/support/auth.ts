import { expect, type Page } from '@playwright/test';
import { env } from './env';
import { nextCode } from './totp';

export interface LoginOptions {
  /** The account has TOTP enrolled (sme, legal, admin). */
  otp?: boolean;
  /** Defaults to the seeded dev password from the environment. */
  password?: string;
}

/** Fills the Keycloak login form (and the one-time code when `otp`) and waits for the SPA shell. */
export async function submitLogin(page: Page, username: string, opts: LoginOptions = {}): Promise<void> {
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(opts.password ?? env('E2E_SEED_PASSWORD'));
  await page.locator('#kc-login').click();
  if (opts.otp) {
    await page.locator('#otp').waitFor({ timeout: 20_000 });
    await page.locator('#otp').fill(await nextCode(env('E2E_TOTP_SECRET_BASE32'), username));
    await page.locator('#kc-login').click();
  }
  await expect(page.locator('.topbar-email')).toBeVisible({ timeout: 30_000 });
  await expect(page).toHaveURL(new RegExp(`^${env('E2E_BASE_URL').replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`));
}

/**
 * Real Keycloak login through the themed form; resolves once the SPA shell is rendered. "/" shows the public landing
 * page for visitors, so the helper clicks its Sign in button (or goes straight on when a session already exists).
 */
export async function loginAs(page: Page, username: string, opts: LoginOptions = {}): Promise<void> {
  await page.goto('/');
  const landingSignIn = page.getByRole('button', { name: 'Sign in' }).first();
  // the landing page (visitor), the login form (SSO redirect) or the SPA shell (session exists)
  await page.locator('#username, .topbar-email').or(landingSignIn).first().waitFor({ timeout: 30_000 });
  if (await page.locator('.topbar-email').isVisible()) return;
  if (await landingSignIn.isVisible()) await landingSignIn.click();
  await page.locator('#username, .topbar-email').first().waitFor({ timeout: 30_000 });
  if (await page.locator('.topbar-email').isVisible()) return;
  await submitLogin(page, username, opts);
}

export async function logout(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Log out' }).click();
  // Keycloak ends the session and redirects back to the public landing page.
  await page.getByRole('button', { name: 'Sign in' }).first().waitFor({ timeout: 30_000 });
}
