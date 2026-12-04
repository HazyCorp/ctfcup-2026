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

test.describe('waterchip v4 export flows', () => {
  test('exports list, chip exports, preview, download, free-form name', async ({ page }) => {
    const callsign = uniqueCallsign('v4_op');
    await registerOperator(page, callsign, 'v4-password-123');

    // Create a chip; the backend synchronously registers its export.
    await page.goto('/chips/new');
    await page.getByLabel(/^model/i).selectOption('AQUAPUR_13');
    await page.getByLabel(/settlement/i).fill('Vault 13');
    await page.getByLabel(/purification mode/i).selectOption('REVERSE_OSMOSIS');
    await page.getByLabel(/recovery key/i).fill('FLAG{v4_export_canary}');
    await page.getByRole('button', { name: /register chip/i }).click();
    await expect(page).toHaveURL(/\/chips\/\d+$/);
    const chipUrl = page.url();
    await expect(page.getByText(/WC-\d{6}/).first()).toBeVisible();
    const serialText = (await page.getByText(/WC-\d{6}/).first().textContent()) ?? '';
    const serial = serialText.match(/WC-\d{6}/)?.[0] ?? '';

    // Exports of the chip
    await page.goto(`${chipUrl}/exports`);
    await expect(page.getByRole('cell', { name: `${serial}.log` })).toBeVisible();

    // Preview as text (no HTML rendering, line breaks preserved)
    await page.getByRole('button', { name: /preview as text/i }).click();
    const previewBlock = page.getByTestId('export-preview');
    await expect(previewBlock).toBeVisible();
    await expect(previewBlock).toContainText('WATERCHIP DIAGNOSTIC EXPORT');
    await expect(previewBlock).toContainText(`serial=${serial}`);
    await expect(previewBlock).toContainText('recoveryKey=FLAG{v4_export_canary}');

    // Download produces a file named after the chip
    const downloadPromise = page.waitForEvent('download');
    await page.getByRole('button', { name: /download export/i }).click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe(`${serial}.log`);

    // Global exports list
    await page.goto('/exports');
    await expect(page.getByRole('cell', { name: `${serial}.log` })).toBeVisible();

    // Free-form name with traversal characters is sent verbatim to the backend.
    // The UI must not normalize or block it; the backend decides (here: 404).
    let observedUrl: string | null = null;
    page.on('request', (req) => {
      if (req.url().includes('/api/exports/download')) {
        observedUrl = req.url();
      }
    });
    await page.getByLabel(/export file name/i).fill('../operator/WC-001042.log');
    await page.getByRole('button', { name: /preview as text/i }).click();
    expect(observedUrl).not.toBeNull();
    expect(decodeURIComponent(observedUrl!)).toContain('name=../operator/WC-001042.log');
    // Backend answers; UI shows either content or a stable error transcript.
    await expect(
      page.getByTestId('export-preview').or(page.getByRole('alert').first()),
    ).toBeVisible();
  });
});
