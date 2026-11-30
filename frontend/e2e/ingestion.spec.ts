import { expect, test } from '@playwright/test';
import { resolve } from 'node:path';
import { mkdir } from 'node:fs/promises';

const output = resolve(process.env['FINEDATA_P3_SCREENSHOTS'] ?? '../local-data/p3-qualification/screenshots');

test('explorer, protection, lancement, suivi et résultat vérifié', async ({ page, request }) => {
  await mkdir(output, { recursive: true });
  const sourcesResponse = await request.get('/api/v1/sources?size=100');
  expect(sourcesResponse.ok()).toBeTruthy();
  const source = (await sourcesResponse.json()).items.find((item: { host: string; database: string }) =>
    item.host === 'demo-sqlserver' && item.database === 'FineDataDemo');
  expect(source, 'Configurez une connexion de lecture SQL Server FineDataDemo').toBeTruthy();

  await page.goto('/explorer/' + source.id);
  await page.getByRole('combobox', { name: 'Schéma' }).selectOption('dbo');
  await page.getByRole('button', { name: 'Customer', exact: true }).click();
  await page.getByRole('link', { name: 'Nouvelle ingestion' }).click();
  await expect(page.getByRole('heading', { name: 'Nouvelle ingestion' })).toBeVisible();
  await expect(page.getByText('Colonnes disponibles')).toBeVisible();
  await page.screenshot({ path: resolve(output, '01-assistant.png'), fullPage: true });

  const next = page.getByRole('button', { name: 'Continuer' });
  await next.click();
  await expect(page.getByRole('heading', { name: 'Colonnes et protection', exact: true })).toBeFocused();
  await page.getByLabel('Protection de last_name').selectOption({ label: 'Masquage total' });
  await page.getByLabel('Protection de email').selectOption({ label: 'HMAC-SHA-256' });
  await page.getByRole('button', { name: 'Afficher l’aperçu protégé' }).click();
  const preview = page.getByRole('region', { name: 'Aperçu protégé', exact: true });
  await expect(preview.getByRole('cell', { name: '****', exact: true }).first()).toBeVisible();
  await expect(preview.getByRole('cell', { name: /^[a-f0-9]{64}$/ }).first()).toBeVisible();
  await expect(preview.getByText('@', { exact: false })).toHaveCount(0);
  await page.screenshot({ path: resolve(output, '02-protection.png'), fullPage: true });

  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  const policyOverflow = await page.getByRole('region', { name: 'Colonnes et politiques' })
    .evaluate(node => node.scrollWidth - node.clientWidth);
  expect(policyOverflow).toBeLessThanOrEqual(1);
  expect(await preview.evaluate(node => node.scrollWidth)).toBeGreaterThan(390);
  await page.screenshot({ path: resolve(output, '06-protection-mobile.png'), fullPage: true });
  await page.setViewportSize({ width: 1440, height: 960 });

  await next.click();
  const destination = 'customer-demo-' + Date.now().toString();
  await page.getByLabel('Nom de destination').fill(destination);
  await expect(page.getByText('ingestion/' + destination + '/', { exact: true })).toBeVisible();
  await page.screenshot({ path: resolve(output, '03-stockage.png'), fullPage: true });
  await next.click();
  await page.getByLabel('Taille de lot').fill('0');
  await expect(next).toBeDisabled();
  await expect(page.getByLabel('Taille de lot')).toHaveAttribute('aria-invalid', 'true');
  await page.getByLabel('Taille de lot').fill('25');
  await page.screenshot({ path: resolve(output, '07-performance.png'), fullPage: true });
  await next.click();
  await page.screenshot({ path: resolve(output, '08-verification.png'), fullPage: true });
  await page.getByRole('button', { name: 'Lancer l’ingestion' }).click();
  await expect(page.getByRole('heading', { name: destination })).toBeVisible({ timeout: 30000 });
  await expect(page.getByRole('heading', { name: 'Résultat vérifié' })).toBeVisible({ timeout: 90000 });
  await expect(page.getByText(/Taille et SHA-256 vérifiés/)).toBeVisible();
  const jobPath = new URL(page.url()).pathname;
  const result = await request.get('/api/v1' + jobPath + '/result');
  expect(result.ok()).toBeTruthy();
  const bytes = new Intl.NumberFormat('fr-FR').format((await result.json()).metrics.bytes);
  await expect(page.getByText(bytes + ' octets', { exact: true })).toBeVisible();
  await page.screenshot({ path: resolve(output, '05-detail.png'), fullPage: true });
  await page.getByRole('link', { name: 'Storage Jobs', exact: true }).last().click();
  await expect(page.getByRole('heading', { name: 'Storage Jobs' })).toBeVisible();
  await page.getByRole('searchbox', { name: 'Rechercher' }).fill(destination);
  await page.getByLabel('Statut').selectOption('COMPLETED');
  await page.getByRole('button', { name: 'Appliquer' }).click();
  await expect(page.getByRole('row', { name: new RegExp(destination) })).toBeVisible();
  await page.getByRole('button', { name: 'Appliquer' }).press('Tab');
  await expect(page.getByRole('region', { name: 'Tableau des jobs' })).toBeFocused();
  await page.getByRole('searchbox', { name: 'Rechercher' }).fill('filtre-non-applique');
  await page.waitForResponse(response => response.url().includes('/api/v1/storage/jobs?'), { timeout: 12000 });
  await expect(page.getByRole('row', { name: new RegExp(destination) })).toBeVisible();
  await page.getByRole('searchbox', { name: 'Rechercher' }).clear();
  await page.getByLabel('Statut').selectOption('');
  await page.getByRole('button', { name: 'Appliquer' }).click();
  await page.screenshot({ path: resolve(output, '04-jobs.png'), fullPage: true });
});
