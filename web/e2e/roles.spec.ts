import { expect, test } from '@playwright/test';
import { signIn } from './helpers';

test('consumers see no Admin and no approval decisions', async ({ page }) => {
  await signIn(page, /L\. Analyst/);
  const nav = page.getByRole('navigation', { name: 'Main' });
  await expect(nav.getByRole('link', { name: 'Catalogue' })).toBeVisible();
  await expect(nav.getByRole('link', { name: 'Admin' })).toHaveCount(0);
  await page.goto('/admin');
  await expect(page).toHaveURL(/\/forbidden/);
  await page.goto('/approvals');
  await expect(page.getByRole('button', { name: 'Approve' })).toHaveCount(0);
});

test('an owner only sees their domain in the catalogue', async ({ page }) => {
  await signIn(page, /F\. Owner/);
  await page.goto('/catalogue');
  const domains = page.locator('dt-facet-list').first();
  await expect(domains).toContainText('Finance');
  await expect(domains).not.toContainText('Procurement');
});

test('the requester cannot approve their own change', async ({ page }) => {
  await signIn(page, /D\. Engineer/);
  await page.goto('/approvals?show=all&id=AR-2003');
  const panel = page.getByRole('region', { name: 'Schema change details' });
  await expect(panel.locator('.dt-self-note--active')).toHaveText('The requester cannot approve their own change.');
});

test('the persona switcher changes the signed-in user', async ({ page }) => {
  await signIn(page, /S\. Steward/);
  await page.getByRole('button', { name: /Account menu/ }).click();
  await page.getByRole('menuitem', { name: /L\. Analyst/ }).click();
  await expect(page.getByText(/Signed in as L\. Analyst/)).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Admin' })).toHaveCount(0);
});
