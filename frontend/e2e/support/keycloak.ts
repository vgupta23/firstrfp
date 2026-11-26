import { expect, type Page } from '@playwright/test';
import { env } from './env';

/**
 * Follows a Keycloak action-token link (set password / verify email) and completes whatever required-action pages
 * appear, until the browser is back on the SPA or on Keycloak's "account updated" info page.
 */
export async function completeRequiredActions(page: Page, link: string, newPassword: string): Promise<void> {
  const kc = new URL(env('E2E_KEYCLOAK_URL')).host;
  expect(new URL(link).host, 'the mail link must point at Keycloak').toBe(kc);
  await page.goto(link);
  for (let step = 0; step < 10; step++) {
    await page.waitForLoadState('domcontentloaded');
    const proceed = page.getByRole('link', { name: /click here to proceed|proceed with action/i });
    if (await proceed.first().isVisible()) {
      await proceed.first().click();
      continue;
    }
    if (await page.locator('#password-new').isVisible()) {
      await page.locator('#password-new').fill(newPassword);
      await page.locator('#password-confirm').fill(newPassword);
      await page.locator('input[type=submit], button[type=submit]').first().click();
      continue;
    }
    if (page.url().startsWith(env('E2E_BASE_URL'))) return;
    const back = page.getByRole('link', { name: /back to application/i });
    if (await back.isVisible()) return;
    // Nothing recognisable yet (redirect in flight): give the next page a moment to render.
    await page.waitForTimeout(500); // short settle between required-action pages
    const body = (await page.locator('body').innerText()).slice(0, 200);
    if (/your account has been updated|email address has been verified|you are already logged in/i.test(body)) return;
  }
  throw new Error(`Required actions did not finish; stuck on ${page.url()}`);
}
