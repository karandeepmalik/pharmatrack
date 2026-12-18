const { test, expect } = require('@playwright/test');
const { loginAsAdmin } = require('./helpers');

test.beforeEach(async ({ page }) => {
  await loginAsAdmin(page);
});

test.describe('Admin Dashboard', () => {
  test('renders nav cards in the requested sequence', async ({ page }) => {
    const links = page.locator('.nav-card');
    await expect(links).toHaveCount(9);

    const hrefs = await links.evaluateAll(els => els.map(el => el.getAttribute('href')));
    expect(hrefs).toEqual([
      '/admin/add-user-dispatch',
      '/admin/transactions',
      '/admin/reports',
      '/admin/dispatch-records',
      '/admin/modify-medicine-stock',
      '/admin/medicine-stock-adjustments',
      '/admin/audit-trail',
      '/admin/users',
      '/admin/medicines',
    ]);
  });

  test('clicking Review Adjustments navigates to the approval queue', async ({ page }) => {
    await page.getByRole('link', { name: /review adjustments/i }).click();
    await expect(page).toHaveURL(/\/admin\/transactions/);
    await expect(page.getByRole('heading', { name: /review adjustments/i })).toBeVisible();
  });

  test('clicking Add User Dispatches navigates to the admin on-behalf-of submission page', async ({ page }) => {
    await page.getByRole('link', { name: /add user dispatches/i }).click();
    await expect(page).toHaveURL(/\/admin\/add-user-dispatch/);
    await expect(page.getByRole('heading', { name: /add user dispatches/i })).toBeVisible();
  });

  test('clicking Modify or Delete a Medicine Dispatch Record navigates correctly', async ({ page }) => {
    await page.getByRole('link', { name: /modify or delete a medicine dispatch record/i }).click();
    await expect(page).toHaveURL(/\/admin\/dispatch-records/);
    await expect(page.getByRole('heading', { name: /modify or delete a medicine dispatch record/i })).toBeVisible();
  });
});
