import { test, expect } from './support/fixtures';

// Scenario A: the public registration page and the theme toggle (no login, no registrations submitted).

test.describe('A. public page and theme', () => {
  test('register page is branded and free of CSP violations', async ({ page, guard }) => {
    await page.goto('/register');
    await expect(page).toHaveTitle(/FirstRFP/);
    await expect(page.getByRole('heading', { name: 'Vendor registration' })).toBeVisible();
    await expect(page.locator('.logo-name')).toContainText('FirstRFP');
    await expect(page.getByLabel(/^Legal business name/)).toBeVisible();
    expect(guard.fatal).toEqual([]);
  });

  test('theme toggle switches, persists after reload', async ({ page, guard }) => {
    await page.emulateMedia({ colorScheme: 'light' });
    await page.goto('/register');
    const html = page.locator('html');
    await expect(html).toHaveAttribute('data-theme', 'light');
    const toggle = page.getByRole('button', { name: 'Dark mode' });
    await expect(toggle).toHaveAttribute('aria-pressed', 'false');
    await toggle.click();
    await expect(html).toHaveAttribute('data-theme', 'dark');
    await expect(toggle).toHaveAttribute('aria-pressed', 'true');
    await page.reload();
    await expect(html).toHaveAttribute('data-theme', 'dark');
    await page.getByRole('button', { name: 'Dark mode' }).click();
    await expect(html).toHaveAttribute('data-theme', 'light');
    expect(guard.fatal).toEqual([]);
  });

  for (const scheme of ['dark', 'light'] as const) {
    test(`follows colorScheme emulation by default (${scheme})`, async ({ browser }) => {
      const context = await browser.newContext({ colorScheme: scheme });
      const page = await context.newPage();
      await page.goto('/register');
      await expect(page.locator('html')).toHaveAttribute('data-theme', scheme);
      await context.close();
    });
  }
});
