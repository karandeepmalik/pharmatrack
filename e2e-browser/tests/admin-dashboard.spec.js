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

  test('shows the low-stock bell, wired to the real alerts endpoint', async ({ page }) => {
    // The local seed has no Vasu/Riona/Atif/Dhairya users, so the real endpoint returns no alerts.
    await expect(page.getByRole('button', { name: /no low stock alerts/i })).toBeVisible();
    await expect(page.getByRole('dialog', { name: /low stock alerts/i })).toHaveCount(0);
  });

  test('pops up a bubble listing alerts when there are any, and it can be closed and reopened', async ({ page }) => {
    await page.route('**/api/stock-alerts', route => route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify([{
        groupLabel: 'Vasu + Riona', medicineId: 5, medicineName: 'Shield FX', medicineType: 'TABLET',
        specification: 50, combinedQuantity: 2, threshold: 3,
        members: [{ username: 'Vasu', quantity: 2 }, { username: 'Riona', quantity: 0 }],
      }]),
    }));
    await page.reload();

    const popup = page.getByRole('dialog', { name: /low stock alerts/i });
    await expect(popup).toBeVisible();
    await expect(popup).toContainText('Vasu + Riona: Shield FX 50 mg (10 Tablets)');
    await expect(popup).toContainText('2 left combined (alert at 3 or below)');
    await expect(page.getByTestId('stock-alert-count')).toHaveText('1');

    await page.getByRole('button', { name: /close alerts/i }).click();
    await expect(popup).toHaveCount(0);
    await page.getByRole('button', { name: /1 low stock alert/i }).click();
    await expect(popup).toBeVisible();
  });

  test('the alert bubble fits on a phone screen', async ({ page }) => {
    await page.setViewportSize({ width: 375, height: 740 });
    await page.route('**/api/stock-alerts', route => route.fulfill({
      status: 200, contentType: 'application/json',
      body: JSON.stringify([{ groupLabel: 'Atif + Dhairya', medicineId: 1, medicineName: 'Shield FX',
        medicineType: 'VIAL', specification: 2, combinedQuantity: 4, threshold: 5, members: [] }]),
    }));
    await page.reload();
    const box = await page.getByRole('dialog', { name: /low stock alerts/i }).boundingBox();
    expect(box.x).toBeGreaterThanOrEqual(0);
    expect(box.x + box.width).toBeLessThanOrEqual(375);
  });
});
