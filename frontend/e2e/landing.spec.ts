import { test, expect } from './support/fixtures';
import { submitLogin } from './support/auth';

// Scenario L: public landing page, the supplier-registration entry points and deep links (no registration submitted).

test.describe('L. landing page and entry points', () => {
  test('the landing page offers Sign in and supplier registration without redirecting', async ({ page, guard }) => {
    await page.goto('/');
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'How it works' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Sign in' }).first()).toBeVisible();
    await expect(page.getByRole('link', { name: 'Register your company as a supplier' })).toBeVisible();
    await expect(page).toHaveURL(/\/$/);
    expect(guard.fatal).toEqual([]);
  });

  test('Register your company opens the registration page, which links back and to sign in', async ({ page }) => {
    await page.goto('/');
    await page.getByRole('link', { name: 'Register your company as a supplier' }).click();
    await expect(page).toHaveURL(/\/register$/);
    await expect(page.getByRole('heading', { name: 'Vendor registration' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();
    await page.getByRole('link', { name: 'Back to the start page' }).click();
    await expect(page.getByRole('heading', { name: 'How it works' })).toBeVisible();
  });

  test('Sign in starts the Keycloak login, whose page links to the SPA registration page', async ({ page, guard }) => {
    await page.goto('/');
    await page.getByRole('button', { name: 'Sign in' }).first().click();
    await page.locator('#username').waitFor({ timeout: 30_000 });
    const link = page.locator('#kc-supplier-register-link');
    await expect(link).toHaveText('Register your company');
    await expect(link).toHaveAttribute('href', /^http:\/\/localhost:5173\/register$/);
    await link.click();
    await expect(page).toHaveURL(/localhost:5173\/register$/);
    await expect(page.getByRole('heading', { name: 'Vendor registration' })).toBeVisible();
    expect(guard.fatal).toEqual([]);
  });

  test('a deep link still goes to the login and returns to the page afterwards', async ({ page }) => {
    await page.goto('/rfis');
    await page.locator('#username').waitFor({ timeout: 30_000 });
    await submitLogin(page, 'sme', { otp: true });
    await expect(page).toHaveURL(/\/rfis$/);
    await expect(page.getByRole('heading', { name: 'RFIs' })).toBeVisible();
  });

  test('Landing -> Sign in -> Register your company -> Already registered? Sign in reaches the login again', async ({ page }) => {
    await page.goto('/');
    await page.getByRole('button', { name: 'Sign in' }).first().click();
    await page.locator('#username').waitFor({ timeout: 30_000 });
    await page.locator('#kc-supplier-register-link').click();
    await expect(page).toHaveURL(/localhost:5173\/register$/);
    // within the 30 s loop-guard window: an explicit click must still start the login
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.locator('#username').waitFor({ timeout: 30_000 });
    await expect(page.locator('#kc-supplier-register-link')).toBeVisible();
  });
});
