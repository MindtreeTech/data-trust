import { expect, test } from '@playwright/test';
import { collectErrors, expectAccessible, signIn } from './helpers';

// The five screens of the design (section 7) against the mock API, signed in as the steward
// ("S. Steward · Data Office", as in the mock-ups).
test.describe('DataTrust screens', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page, /S\. Steward/);
  });

  test('1 data catalogue: search, facets and results', async ({ page }) => {
    const errors = collectErrors(page);
    await page.goto('/catalogue?q=vendor%20spend');
    await expect(page.getByRole('heading', { level: 1, name: 'Data catalogue' })).toBeVisible();
    await expect(page.getByText('Synthetic demo data')).toBeVisible();
    await expect(page.getByText('S. Steward · Data Office')).toBeVisible();
    await expect(page.getByRole('heading', { name: /Search results for "vendor spend" \(\d+\)/ })).toBeVisible();
    const grid = page.locator('.dt-grid');
    await expect(grid.getByText('gold.fact_vendor_spend')).toBeVisible();
    await expect(grid.getByText('Spend by invoice line')).toBeVisible();
    await expect(grid.locator('.ag-row').first()).toContainText('Certified');
    await expect(grid.locator('.ag-row').first()).toContainText('2 h');

    await page.getByRole('button', { name: /^In review/ }).click();
    await expect(page).toHaveURL(/certification=IN_REVIEW/);
    await expect(grid.getByText('silver.sap_invoice_line')).toBeVisible();
    await expect(grid.getByText('gold.fact_vendor_spend')).toHaveCount(0);

    await expectAccessible(page, ['.dt-grid']);
    expect(errors).toEqual([]);
  });

  test('dataset detail shows schema, rules and actions', async ({ page }) => {
    await page.goto('/datasets/gold.fact_vendor_spend');
    await expect(page.getByRole('heading', { level: 1, name: 'gold.fact_vendor_spend' })).toBeVisible();
    await expect(page.getByRole('heading', { name: /Schema \(8 columns\)/ })).toBeVisible();
    await expect(page.getByText('Total matches SAP ledger')).toBeVisible();
    await page.getByRole('button', { name: 'Request access' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('heading', { name: 'Request access' })).toBeVisible();
    await dialog.getByLabel('Justification').fill('Quarterly spend review');
    await dialog.getByRole('button', { name: 'Send request' }).click();
    await expect(page.getByText(/Request AR-\d+ sent to the owner/)).toBeVisible();
    await expectAccessible(page, ['.dt-chart', '.dt-dim-chart']);
  });

  test('2 quality scorecard for Finance', async ({ page }) => {
    const errors = collectErrors(page);
    await page.goto('/quality');
    await expect(page.getByRole('heading', { level: 1, name: 'Quality scorecard: Finance domain' })).toBeVisible();
    const kpis = page.getByRole('region', { name: 'Domain summary' }).or(page.locator('section[aria-label="Domain summary"]'));
    await expect(kpis).toContainText('93');
    await expect(kpis).toContainText('Target 95');
    await expect(kpis).toContainText('4,218');
    await expect(kpis).toContainText('97.1% passed');
    await expect(kpis).toContainText('2 past SLA');
    await expect(kpis).toContainText('76%');
    await expect(page.getByRole('img', { name: /Quality score trend/ })).toBeVisible();
    await expect(page.getByRole('img', { name: /Score by dimension: Completeness 97/ })).toBeVisible();
    const failing = page.locator('.dt-grid');
    await expect(failing.getByText('Total matches SAP ledger')).toBeVisible();
    await expect(failing.getByText('0.34% difference')).toBeVisible();
    await expectAccessible(page, ['.dt-grid', '.dt-chart', '.dt-dim-chart']);
    expect(errors).toEqual([]);
  });

  test('3 lineage view with graph, table, impact and changes', async ({ page }) => {
    const errors = collectErrors(page);
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Lineage' }).click();
    await expect(page).toHaveURL(/\/lineage\/gold\.fact_vendor_spend/);
    await expect(page.getByRole('heading', { level: 1, name: 'Lineage: gold.fact_vendor_spend' })).toBeVisible();
    await expect(page.locator('dt-lineage-graph canvas').first()).toBeVisible();

    const selected = page.locator('section[aria-labelledby="sel-title"]');
    await expect(selected).toContainText('Finance Data');
    await expect(selected).toContainText('Certified');
    await expect(selected).toContainText('18.4M');
    await expect(selected).toContainText('None');

    // Keyboard-friendly table version of the graph.
    const table = page.locator('section[aria-labelledby="table-title"] table');
    await expect(table.getByRole('rowheader', { name: 'SAP BKPF, BSEG' })).toBeVisible();
    await table.getByRole('button', { name: 'Select silver.vendor' }).focus();
    await page.keyboard.press('Enter');
    await expect(selected).toContainText('silver.vendor');

    const impact = page.locator('section[aria-labelledby="impact-title"]');
    await expect(impact).toContainText('Spend report');
    await expect(impact).toContainText('184');
    await expect(page.locator('section[aria-labelledby="changes-title"]')).toContainText('Added tax_amount, 21 Oct');
    await expectAccessible(page, ['dt-lineage-graph']);
    expect(errors).toEqual([]);
  });

  test('4 issue tracker: views, detail panel and new issue', async ({ page }) => {
    const errors = collectErrors(page);
    await page.goto('/issues');
    await expect(page.getByRole('heading', { level: 1, name: 'Data issues' })).toBeVisible();
    await expect(page.getByRole('button', { name: /Open \(\d+\)/ })).toBeVisible();
    await expect(page.getByRole('button', { name: 'My issues (5)' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Past SLA (4)' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Domain: All' })).toBeVisible();
    const grid = page.locator('.dt-grid');
    await expect(grid.getByText('DQ-1042')).toBeVisible();
    await expect(grid.getByText('Past by 3 h')).toBeVisible();

    await page.getByRole('button', { name: 'Past SLA (4)' }).click();
    await expect(page).toHaveURL(/view=pastSla/);
    await expect(grid.getByRole('row', { name: /DQ-\d+/ })).toHaveCount(4);

    await grid.getByText('DQ-1042').click();
    const panel = page.getByRole('region', { name: 'DQ-1042' });
    await expect(panel).toContainText('Spend total differs from ledger');
    // Resolving a critical issue needs a root cause.
    await panel.getByRole('combobox', { name: 'Status' }).click();
    await page.getByRole('option', { name: 'Resolved' }).click();
    await expect(panel.getByText('Add a root cause before resolving a critical issue.')).toBeVisible();
    await expect(panel.getByRole('button', { name: 'Save' })).toBeDisabled();

    await page.getByRole('button', { name: 'New issue' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Dataset').fill('dim_cost');
    await page.getByRole('option', { name: /gold\.dim_cost_centre/ }).click();
    await dialog.getByLabel('Title').fill('Cost centre 4410 has no parent');
    await dialog.getByRole('button', { name: 'Create issue' }).click();
    await expect(page.getByText(/Issue DQ-\d+ created/)).toBeVisible();
    await expectAccessible(page, ['.dt-grid', '.mat-mdc-snack-bar-container']);
    expect(errors).toEqual([]);
  });

  test('5 owner approvals with impact details', async ({ page }) => {
    const errors = collectErrors(page);
    await page.goto('/approvals');
    await expect(page.getByRole('heading', { level: 1, name: 'Owner approvals' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Waiting for your decision' })).toBeVisible();
    const queue = page.locator('table.dt-approvals');
    await expect(queue).toContainText('analyst role');
    await expect(queue).toContainText('gold.fact_contract_sla');

    await queue.getByRole('button', { name: /Schema change: remove column/ }).click();
    const panel = page.getByRole('region', { name: 'Schema change details' });
    await expect(panel).toContainText('Remove sla_band');
    await expect(panel).toContainText('4 of 6');
    await expect(panel).toContainText('Restore Delta version');
    await expect(panel).toContainText('The requester cannot approve their own change.');
    await expect(panel.getByRole('button', { name: 'Approve' })).toBeEnabled();
    await expect(panel.getByRole('button', { name: 'Reject' })).toBeEnabled();
    await expect(panel.getByRole('button', { name: 'Ask for details' })).toBeEnabled();

    // Certification approval is refused while checks are unmet (open critical issue).
    await queue.getByRole('button', { name: /^Certification/ }).click();
    const cert = page.getByRole('region', { name: 'Certification details' });
    await expect(cert.getByText('Certification checklist')).toBeVisible();
    await cert.getByRole('button', { name: 'Approve' }).click();
    await expect(cert.getByRole('alert')).toContainText('No open critical issues');
    await expectAccessible(page);
    // The refused approval (HTTP 422) is expected and shown to the user; nothing else may fail.
    expect(errors.filter((e) => !e.includes('422'))).toEqual([]);
  });

  test('admin screen shows integration messages, events and audit', async ({ page }) => {
    await page.goto('/admin');
    await expect(page.getByRole('tab', { name: 'Integration messages' })).toBeVisible();
    await expect(page.getByText(/P2 incident: Total matches SAP ledger/)).toBeVisible();
    await page.getByRole('tab', { name: 'Events' }).click();
    await expect(page.getByText('DataTrust.Quality.CheckFailed').first()).toBeVisible();
    await page.getByRole('tab', { name: 'Audit log' }).click();
    await expect(page.getByText('Rule sync').first()).toBeVisible();
  });
});
