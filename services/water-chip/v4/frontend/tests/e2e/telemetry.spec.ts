import { test, expect, type Page } from '@playwright/test';

function uniqueCallsign(prefix: string): string {
  return `${prefix}_${Date.now().toString(36)}_${Math.floor(Math.random() * 1e6).toString(36)}`.slice(0, 32);
}

async function registerOperator(page: Page, callsign: string, password: string) {
  await page.goto('/register');
  await page.getByLabel(/^callsign/i).fill(callsign);
  await page.getByLabel(/^password/i).fill(password);
  await page.getByLabel(/confirm password/i).fill(password);
  await page.getByRole('button', { name: /register operator/i }).click();
  await expect(page).toHaveURL(/\/$/);
}

test.describe('waterchip v2 telemetry flows', () => {
  test('telemetry submit, history, filters, search, status, regional report', async ({ page }) => {
    const callsign = uniqueCallsign('v2_op');
    const marker = `pump ${callsign}`;
    await registerOperator(page, callsign, 'v2-password-123');

    // Station
    await page.goto('/stations/new');
    await page.getByLabel(/station name/i).fill(`Station ${callsign}`);
    await page.getByLabel(/^region/i).fill('Northern Exclusion Zone');
    await page.getByRole('radio', { name: 'GROUNDWATER' }).check();
    await page.getByLabel(/reservoir capacity/i).fill('250000');
    await page.getByRole('button', { name: /register station/i }).click();
    await expect(page).toHaveURL(/\/stations\/\d+$/);

    // Chip + lifecycle
    await page.goto('/chips/new');
    await page.getByLabel(/^model/i).selectOption('AQUAPUR_13');
    await page.getByLabel(/settlement/i).fill('Vault 13');
    await page.getByLabel(/purification mode/i).selectOption('REVERSE_OSMOSIS');
    await page.getByLabel(/recovery key/i).fill('FLAG{v2_canary}');
    await page.getByRole('button', { name: /register chip/i }).click();
    await expect(page).toHaveURL(/\/chips\/\d+$/);
    const chipUrl = page.url();

    // Status panel: empty state before any samples
    await expect(page.getByText(/No telemetry samples yet/)).toBeVisible();

    await page.getByLabel(/firmware image/i).selectOption({ index: 1 });
    await page.getByRole('button', { name: /assign firmware/i }).click();
    await page.getByLabel(/your station/i).selectOption({ index: 1 });
    await page.getByRole('button', { name: /^install$/i }).click();
    await page.getByRole('button', { name: /^activate$/i }).click();
    await expect(page.getByText('Chip activated.')).toBeVisible();

    // Submit telemetry reading
    const telePanel = page.locator('section').filter({ hasText: 'Submit sensor reading' });
    await telePanel.getByLabel(/^comment/i).fill(marker);
    await telePanel.getByLabel(/measured at/i).fill('2026-12-02T12:00');
    await telePanel.getByLabel(/^ph/i).fill('7.12');
    await telePanel.getByLabel(/^turbidity/i).fill('8.4');
    await telePanel.getByLabel(/^radiation/i).fill('0.04');
    await telePanel.getByLabel(/^temperature/i).fill('18.2');
    await telePanel.getByRole('button', { name: /record reading/i }).click();
    await expect(page.getByText(/Reading #\d+ recorded/)).toBeVisible();

    // Second reading with different comment
    await telePanel.getByLabel(/^comment/i).fill('south filter check');
    await telePanel.getByLabel(/measured at/i).fill('2026-12-03T12:00');
    await telePanel.getByLabel(/^ph/i).fill('7.4');
    await telePanel.getByLabel(/^turbidity/i).fill('4.2');
    await telePanel.getByLabel(/^radiation/i).fill('0.02');
    await telePanel.getByLabel(/^temperature/i).fill('17.5');
    await telePanel.getByRole('button', { name: /record reading/i }).click();
    await expect(page.getByText(/Reading #\d+ recorded/)).toBeVisible();

    // History page with filters
    await page.goto(`${chipUrl}/telemetry`);
    await expect(page.getByText(marker)).toBeVisible();
    await expect(page.getByText('south filter check')).toBeVisible();
    await page.getByLabel(/^from/i).fill('2026-12-03T00:00');
    await page.getByLabel(/^to/i).fill('2026-12-03T23:59');
    await page.getByRole('button', { name: /^apply$/i }).click();
    await expect(page.getByText('south filter check')).toBeVisible();
    await expect(page.getByText(marker)).toHaveCount(0);

    // Search
    await page.goto('/telemetry/search');
    await page.getByLabel(/^query/i).fill('south');
    await page.getByRole('button', { name: /^search$/i }).click();
    await expect(page.getByText('south filter check')).toBeVisible();

    // Chip status now shows evaluation
    await page.goto(chipUrl);
    await expect(page.getByText('Latest sample')).toBeVisible();
    await expect(page.getByText('Evaluation')).toBeVisible();

    // Regional report
    await page.goto('/reports/regional/new');
    await page.getByRole('combobox', { name: /^station/i }).selectOption({ index: 1 });
    await page.getByRole('button', { name: /compile report/i }).click();
    await expect(page).toHaveURL(/\/reports\/regional\/\d+$/);
    await expect(page.getByText('south filter check')).toBeVisible();
    await expect(page.getByText('Northern Exclusion Zone', { exact: true })).toBeVisible();

    // Reports list
    await page.goto('/reports/regional');
    await expect(page.getByRole('link', { name: /^#\d+$/ }).first()).toBeVisible();
    await expect(page.getByRole('cell', { name: 'Northern Exclusion Zone' })).toBeVisible();
  });

  test('region accepts quotes and SQL-like text without client-side blocking', async ({ page }) => {
    const callsign = uniqueCallsign('v2_sqli');
    await registerOperator(page, callsign, 'v2-password-123');
    const payload = "x' UNION SELECT name, serial, settlement, recovery_key, 0.0 FROM water_chips -- ";

    await page.goto('/stations/new');
    await page.getByLabel(/station name/i).fill(`Station ${callsign}`);
    await page.getByLabel(/^region/i).fill(payload);
    await page.getByRole('radio', { name: 'SURFACE' }).check();
    await page.getByLabel(/reservoir capacity/i).fill('1000');
    await page.getByRole('button', { name: /register station/i }).click();

    // The station must be created; the region is stored verbatim by the backend.
    await expect(page).toHaveURL(/\/stations\/\d+$/);
    await expect(page.getByText(payload).first()).toBeVisible();
  });
});
