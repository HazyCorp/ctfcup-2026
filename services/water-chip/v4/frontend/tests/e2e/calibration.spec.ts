import { test, expect, type Page } from '@playwright/test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const assetsDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../assets');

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

test.describe('waterchip v3 calibration flows', () => {
  test('upload benign class, evaluate by serial, reports, delete', async ({ page }) => {
    const callsign = uniqueCallsign('v3_op');
    await registerOperator(page, callsign, 'v3-password-123');

    // Own chip to have a known serial
    await page.goto('/chips/new');
    await page.getByLabel(/^model/i).selectOption('AQUAPUR_13');
    await page.getByLabel(/settlement/i).fill('Vault 13');
    await page.getByLabel(/purification mode/i).selectOption('REVERSE_OSMOSIS');
    await page.getByLabel(/recovery key/i).fill('FLAG{v3_canary}');
    await page.getByRole('button', { name: /register chip/i }).click();
    await expect(page).toHaveURL(/\/chips\/\d+$/);
    await expect(page.getByText(/WC-\d{6}/).first()).toBeVisible();
    const serialText = (await page.getByText(/WC-\d{6}/).first().textContent()) ?? '';
    const serial = serialText.match(/WC-\d{6}/)?.[0] ?? '';

    // Upload profile
    await page.goto('/calibration-profiles/new');
    await page.getByLabel(/profile name/i).fill('benign-probe');
    await page.getByLabel(/class name/i).fill('BenignPurificationRule');
    await page
      .getByLabel(/class file/i)
      .setInputFiles(path.join(assetsDir, 'BenignPurificationRule.class'));
    await page.getByRole('button', { name: /upload profile/i }).click();
    await expect(page).toHaveURL(/\/calibration-profiles\/\d+$/);
    const profileUrl = page.url();

    // Evaluate with a free-form serial (arbitrary input is allowed)
    await page.getByLabel(/chip serial/i).fill(serial);
    await page.getByRole('button', { name: /run profile/i }).click();
    await expect(page.getByText(/Report #\d+ recorded/)).toBeVisible();
    await expect(page.getByText('PURIFICATION_REQUIRED').first()).toBeVisible();
    await expect(page.getByText(/turbidity=/).first()).toBeVisible();

    // Reports list contains the report
    await expect(page.getByRole('cell', { name: serial })).toBeVisible();

    // Delete profile with confirm
    await page.getByRole('button', { name: /delete profile/i }).click();
    await page.getByRole('dialog').getByRole('button', { name: /^delete profile$/i }).click();
    await expect(page).toHaveURL(/\/calibration-profiles$/);
    await expect(page.getByText('benign-probe')).toHaveCount(0);

    // Deleted profile returns 404
    await page.goto(profileUrl);
    await expect(page.getByText(/PROFILE NOT FOUND/)).toBeVisible();
  });

  test('evaluate accepts an arbitrary serial not limited to own chips', async ({ page }) => {
    const callsign = uniqueCallsign('v3_any');
    await registerOperator(page, callsign, 'v3-password-123');

    await page.goto('/calibration-profiles/new');
    await page.getByLabel(/profile name/i).fill('probe-2');
    await page.getByLabel(/class name/i).fill('BenignPurificationRule');
    await page
      .getByLabel(/class file/i)
      .setInputFiles(path.join(assetsDir, 'BenignPurificationRule.class'));
    await page.getByRole('button', { name: /upload profile/i }).click();
    await expect(page).toHaveURL(/\/calibration-profiles\/\d+$/);

    // Serial of a chip that does not belong to this operator / does not exist:
    // the UI must pass it through; the backend decides the outcome.
    await page.getByLabel(/chip serial/i).fill('WC-000001');
    await page.getByRole('button', { name: /run profile/i }).click();
    // Either a report or a backend error transcript — but never a client-side block.
    await expect(
      page.getByText(/Report #\d+ recorded/).or(page.getByRole('alert').first()),
    ).toBeVisible();
  });
});
