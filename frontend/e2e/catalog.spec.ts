import { expect, test } from '@playwright/test';
import { mkdir } from 'node:fs/promises';
import { resolve } from 'node:path';

const evidence = resolve(process.env['FINEDATA_P4_SCREENSHOTS'] ?? '../local-data/p4-qualification/screenshots');

test('published dataset, objects, protected SQL results and history', async ({ page, request }) => {
  await mkdir(evidence, { recursive: true });
  const api = await request.get('/api/v1/catalogs/lake/finedata/tables?size=100&q=p4-customer-');
  expect(api.ok()).toBeTruthy();
  const dataset = (await api.json()).items[0];
  expect(dataset, 'Run the live P4 qualification first').toBeTruthy();
  await page.goto('/storage');
  await expect(page.getByRole('heading', { name: 'Storage', exact: true })).toBeVisible();
  await page.getByRole('searchbox', {name: 'Rechercher'}).fill(dataset.name);
  await page.getByRole('button', {name: 'Appliquer'}).click();
  await expect(page.getByRole('link', { name: dataset.name, exact: true })).toBeVisible();
  await page.screenshot({ path: resolve(evidence, '01-storage.png'), fullPage: true });

  await page.getByRole('link', { name: 'Data Catalog', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Data Catalog', exact: true })).toBeVisible();
  await page.getByRole('searchbox', {name: 'Rechercher'}).fill(dataset.name);
  await page.getByRole('button', {name: 'Appliquer'}).click();
  await expect(page.getByRole('link', { name: dataset.name, exact: true })).toBeVisible();
  await page.screenshot({ path: resolve(evidence, '02-catalogue.png'), fullPage: true });

  await page.getByRole('link', { name: dataset.name, exact: true }).click();
  await expect(page.getByRole('heading', { name: dataset.name, exact: true })).toBeVisible();
  await expect(page.getByText(/SHA-256 vérifiés/)).toBeVisible();
  await page.screenshot({ path: resolve(evidence, '03-dataset.png'), fullPage: true });
  await page.getByRole('button', { name: 'Schema', exact: true }).click();
  await expect(page.getByText('HMAC-SHA-256', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Files', exact: true }).click();
  await expect(page.getByText('part-000001.parquet', { exact: true })).toBeVisible();

  await page.getByRole('link', { name: 'Ouvrir dans SQL Explorer' }).click();
  const editor = page.getByRole('textbox', { name: 'Requête SQL' });
  await expect(editor).toHaveValue(new RegExp(dataset.table));
  await editor.fill('SELECT customer_id, last_name, email\nFROM lake.finedata.' + dataset.table + '\nORDER BY customer_id LIMIT 5');
  await editor.press('Control+Enter');
  const results = page.getByRole('region', { name: 'Tableau des résultats' });
  await expect(results.getByRole('cell', { name: '****', exact: true })).toHaveCount(5, { timeout: 30000 });
  await expect(results.getByRole('cell', { name: /^[a-f0-9]{64}$/ })).toHaveCount(5);
  await expect(results.getByText(/@example\.invalid/)).toHaveCount(0);
  await expect(page.getByText(/5 lignes retournées/)).toBeVisible();
  await page.screenshot({ path: resolve(evidence, '04-sql.png'), fullPage: true });

  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  const tableTree = page.getByRole('region', { name: 'Tables publiées' });
  expect(await tableTree.evaluate(node => node.clientHeight)).toBeLessThanOrEqual(120);
  expect((await editor.boundingBox())!.y).toBeLessThan(844);
  await expect(page.getByText('Faites défiler l’historique pour afficher la durée et la date.')).toBeVisible();
  await page.screenshot({ path: resolve(evidence, '05-sql-mobile.png'), fullPage: true });
  await editor.fill('DELETE FROM lake.finedata.' + dataset.table);
  await page.getByRole('button', { name: 'Run Query' }).click();
  await expect(page.getByRole('alert').filter({ hasText: 'Une seule requête SELECT' })).toBeVisible();
});
