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
  await expect(page.getByRole('heading', { name: /station intelligence/i })).toBeVisible();
}

async function logout(page: Page) {
  await page.getByRole('button', { name: /log off station/i }).click();
  await expect(page).toHaveURL(/\/login/);
}

async function login(page: Page, callsign: string, password: string) {
  await page.goto('/login');
  await page.getByLabel(/^callsign/i).fill(callsign);
  await page.getByLabel(/^password/i).fill(password);
  await page.getByRole('button', { name: /establish uplink/i }).click();
  await page.waitForURL((url) => !url.pathname.endsWith('/login'));
}

test.describe('waterchip v1 user flows', () => {
  test('register, station, chip lifecycle, diagnostics, incident, decommission', async ({ page }) => {
    const callsign = uniqueCallsign('e2e_op');
    const password = 'e2e-password-123';
    const stationName = `Station ${callsign}`;
    const settlement = `Settlement ${callsign}`;

    await registerOperator(page, callsign, password);

    // Station create
    await page.goto('/stations/new');
    await page.getByLabel(/station name/i).fill(stationName);
    await page.getByLabel(/^region/i).fill('Northern Exclusion Zone');
    await page.getByRole('radio', { name: 'GROUNDWATER' }).check();
    await page.getByLabel(/reservoir capacity/i).fill('250000');
    await page.getByRole('button', { name: /register station/i }).click();
    await expect(page).toHaveURL(/\/stations\/\d+$/);
    await expect(page.getByText(stationName).first()).toBeVisible();

    // Station edit
    await page.getByLabel(/^name/i).fill(`${stationName} II`);
    await page.getByRole('button', { name: /save changes/i }).click();
    await expect(page.getByText('Station record updated.')).toBeVisible();

    // Chip create
    await page.goto('/chips/new');
    await page.getByLabel(/^model/i).selectOption('AQUAPUR_13');
    await page.getByLabel(/settlement/i).fill(settlement);
    await page.getByLabel(/purification mode/i).selectOption('REVERSE_OSMOSIS');
    await page.getByLabel(/recovery key/i).fill('FLAG{e2e_canary}');
    await page.getByRole('button', { name: /register chip/i }).click();
    await expect(page).toHaveURL(/\/chips\/\d+$/);

    // Maintenance view: recovery key hidden until reveal
    await page.getByRole('tab', { name: /maintenance mode/i }).click();
    const reveal = page.getByRole('button', { name: /reveal recovery key/i });
    await expect(reveal).toBeVisible();
    await reveal.click();
    await expect(page.getByText('FLAG{e2e_canary}')).toBeVisible();

    // Assign firmware
    await page.getByLabel(/firmware image/i).selectOption({ index: 1 });
    await page.getByRole('button', { name: /assign firmware/i }).click();
    await expect(page.getByText('Firmware assigned.')).toBeVisible();

    // Install on own station
    await page.getByLabel(/your station/i).selectOption({ index: 1 });
    await page.getByRole('button', { name: /^install$/i }).click();
    await expect(page.getByText('Chip installed.')).toBeVisible();

    // Activate
    await page.getByRole('button', { name: /^activate$/i }).click();
    await expect(page.getByText('Chip activated.')).toBeVisible();

    // Diagnostics with contamination -> incident
    const diagPanel = page.locator('section').filter({ hasText: 'Run diagnostics' });
    await diagPanel.getByLabel(/^ph/i).fill('7.12');
    await diagPanel.getByLabel(/turbidity/i).fill('8.4');
    await diagPanel.getByLabel(/radiation/i).fill('0.04');
    await diagPanel.getByLabel(/temperature/i).fill('18.2');
    await diagPanel.getByRole('button', { name: /run diagnostics/i }).click();
    await expect(page.getByText(/Incident #\d+ opened/)).toBeVisible();

    // Diagnostic history -> report page
    await page.getByRole('link', { name: /^#\d+$/ }).first().click();
    await expect(page).toHaveURL(/\/diagnostics\/\d+$/);
    await expect(page.getByText(/Elevated turbidity/)).toBeVisible();

    // Incident acknowledge + resolve
    await page.goto('/incidents');
    await page.getByRole('link', { name: /^#\d+$/ }).first().click();
    await expect(page).toHaveURL(/\/incidents\/\d+$/);
    await page.getByLabel(/comment/i).fill('Filter replaced; recheck scheduled');
    await page.getByRole('button', { name: /^acknowledge$/i }).click();
    await expect(page.getByText('Incident acknowledged.')).toBeVisible();
    await page.getByRole('button', { name: /^resolve$/i }).click();
    await expect(page.getByText('Incident resolved.')).toBeVisible();
    await expect(page.getByRole('button', { name: /^acknowledge$/i })).toHaveCount(0);

    // Back to chip, decommission with confirm
    await page.goto('/chips');
    await page.getByRole('link', { name: /^WC-/ }).first().click();
    await page.getByRole('button', { name: /decommission/i }).click();
    await page.getByRole('dialog').getByRole('button', { name: /^cancel$/i }).click();
    await page.getByRole('button', { name: /decommission/i }).click();
    await page.getByRole('dialog').getByRole('button', { name: /^decommission$/i }).click();
    await expect(page.getByText('Chip decommissioned.')).toBeVisible();

    // Logout and login again
    await logout(page);
    await login(page, callsign, password);
    await page.goto('/');
    await expect(page.getByText(/connected\./)).toBeVisible();
  });

  test('client validation blocks empty register form', async ({ page }) => {
    await page.goto('/register');
    await page.getByRole('button', { name: /register operator/i }).click();
    await expect(page.getByText(/callsign must be 3/i)).toBeVisible();
    await expect(page).toHaveURL(/\/register/);
  });

  test('firmware list renders reference data', async ({ page }) => {
    const callsign = uniqueCallsign('e2e_fw');
    await registerOperator(page, callsign, 'e2e-password-123');
    await page.goto('/firmware');
    await expect(page.getByText('FW-AQUA-2.0')).toBeVisible();
    await page.getByLabel(/compatible model/i).selectOption('MOLE_8');
    await expect(page.getByText('FW-MOLE-2.0')).toBeVisible();
    await expect(page.getByText('FW-AQUA-2.0')).toHaveCount(0);
  });
});
