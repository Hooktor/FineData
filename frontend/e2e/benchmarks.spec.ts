import { expect, test } from '@playwright/test';
import { mkdir } from 'node:fs/promises';
import { resolve } from 'node:path';

const output = resolve(process.env['FINEDATA_P5_SCREENSHOTS'] ?? '../local-data/p5/screenshots');
const campaignId = process.env['FINEDATA_P5_CAMPAIGN'];
const runningId = process.env['FINEDATA_P5_ACTIVE'];

test.beforeEach(async () => { await mkdir(output, {recursive: true}); });

test('dashboard and campaign configuration use live metadata', async ({page, request}) => {
  const summaryResponse = await request.get('/api/v1/dashboard/summary');
  expect(summaryResponse.ok()).toBeTruthy();
  const summary = await summaryResponse.json();
  await page.goto('/dashboard');
  await expect(page.getByRole('heading', {name: 'Tableau de bord'})).toBeVisible();
  await expect(page.getByRole('region', {name: 'Activité récente'})).toBeVisible();
  await expect(page.getByRole('link', {name: String(summary.sources), exact: true}).first()).toBeVisible();
  await page.screenshot({path: resolve(output, '01-dashboard.png')});

  await page.getByRole('link', {name: 'Benchmarks', exact: true}).click();
  await expect(page.getByRole('heading', {name: 'Historique des campagnes'})).toBeVisible();
  await expect(page.getByRole('region', {name: 'Campagnes de benchmark'})).toBeVisible();
  await expect(page.getByText(/Benchmark Small · dbo.Invoice/).first()).toBeVisible();
  await page.screenshot({path: resolve(output, '02-benchmarks.png')});
  await page.getByRole('link', {name: 'Nouveau benchmark'}).click();
  await page.getByLabel('Nom de la campagne').fill('Factures · réglages de stockage');
  await page.getByLabel('Source', {exact: true}).selectOption({label: 'Benchmark Small'});
  await page.getByLabel('Schéma', {exact: true}).selectOption('dbo');
  await page.getByLabel('Table', {exact: true}).selectOption({label: 'Invoice'});
  await page.getByRole('combobox', {name: /customer_id/}).selectOption('HASH');
  await page.getByRole('button', {name: 'CSV brut', exact: true}).click();
  await page.getByRole('button', {name: 'Parquet Snappy', exact: true}).click();
  await page.getByRole('button', {name: 'Parquet Snappy partitionné', exact: true}).click();
  await page.getByLabel('Batch configuration 2').selectOption({label: '5000'});
  await page.getByLabel('Somme exacte').check();
  await page.getByLabel('Colonne à sommer').selectOption('amount');
  await expect(page.getByRole('button', {name: 'Lancer la campagne'})).toBeEnabled();
  await page.screenshot({path: resolve(output, '03-configuration.png'), fullPage: true});

  await page.setViewportSize({width: 390, height: 844});
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});

test('running campaign shows real progress', async ({page, request}) => {
  test.skip(!runningId, 'Set FINEDATA_P5_ACTIVE to a running campaign.');
  const response = await request.get('/api/v1/benchmarks/' + runningId);
  expect(response.ok()).toBeTruthy();
  expect(['PENDING', 'RUNNING']).toContain((await response.json()).state);
  await page.goto('/benchmarks/' + runningId);
  await expect(page.getByRole('status').getByText(/En cours|En attente/)).toBeVisible();
  await expect(page.getByRole('progressbar')).toBeVisible();
  await page.screenshot({path: resolve(output, '04-execution.png')});
});

test('completed results distinguish CSV derivation and export measured values', async ({page, request}) => {
  test.skip(!campaignId, 'Set FINEDATA_P5_CAMPAIGN to a completed Small campaign.');
  const path = '/api/v1/benchmarks/' + campaignId;
  const response = await request.get(path);
  expect(response.ok()).toBeTruthy();
  expect((await response.json()).state).toBe('COMPLETED');
  await page.goto('/benchmarks/' + campaignId);
  await expect(page.getByRole('heading', {name: 'Comparaison des performances'})).toBeVisible();
  await expect(page.getByRole('progressbar')).toHaveAttribute('value', '20');
  await expect(page.getByText('Meilleure médiane').first()).toBeVisible();
  await page.screenshot({path: resolve(output, '05-resultats.png')});

  const formats = page.getByRole('region', {name: 'Formats et stockage'});
  await expect(formats.getByText('CSV → Parquet dérivé')).toBeVisible();
  await expect(formats.getByText('SQL CSV natif indisponible')).toBeVisible();
  expect(await formats.evaluate(node => node.scrollWidth - node.clientWidth)).toBeLessThanOrEqual(1);
  await formats.locator('..').screenshot({path: resolve(output, '06-formats.png')});

  await page.getByRole('button', {name: 'Temps de requête', exact: true}).click();
  await page.getByLabel('Requête', {exact: true}).selectOption('PARTITION_FILTER');
  await page.getByLabel('Lecture SQL').selectOption('PARQUET_DERIVED_FROM_CSV');
  const chart = page.getByRole('list', {name: 'Temps de requête par configuration'});
  await expect(chart.getByRole('button')).toHaveCount(1);
  const csvBar = chart.getByRole('button', {name: /CSV brut/});
  await csvBar.focus();
  await csvBar.press('Enter');
  await expect(csvBar).toHaveAttribute('aria-pressed', 'true');
  await expect(csvBar).toContainText('Sélectionnée');
  await page.getByRole('button', {name: 'Voir les mesures filtrées'}).press('Enter');
  const individual = page.getByRole('region', {name: 'Mesures individuelles', exact: true});
  await expect(individual).toBeFocused();
  await expect(individual.getByLabel('Filtrer les exécutions par configuration').locator('option:checked')).toHaveText('CSV brut');
  await individual.screenshot({path: resolve(output, '10-mesures-filtrees.png')});
  await expect(page.getByRole('region', {name: 'Exécutions mesurées'}).getByRole('row')).toHaveCount(5);
  await page.getByLabel('Lecture SQL').selectOption('PARQUET_NATIVE');
  await expect(chart.getByRole('button')).toHaveCount(4);
  await page.getByLabel('Chronomètre').selectOption('elapsed_time_ms');
  await expect(chart.getByRole('button')).toHaveCount(4);
  await expect(page.getByRole('button', {name: 'Voir les mesures filtrées'})).toHaveCount(0);
  const nativeBar = chart.getByRole('button', {name: /^Parquet brut/});
  await nativeBar.focus();
  await nativeBar.press('Enter');
  await expect(nativeBar).toHaveAttribute('aria-pressed', 'true');
  await expect(nativeBar).toContainText('Sélectionnée');
  await page.getByRole('heading', {name: 'Comparaison des performances'}).locator('xpath=../..')
    .screenshot({path: resolve(output, '07-performances.png')});

  await page.getByRole('button', {name: 'Voir les écarts contrôlés'}).click();
  const pairs = page.getByRole('region', {name: 'Écarts à paramètres contrôlés'});
  await expect(pairs).toBeFocused();
  const partitionPair = pairs.locator('details').filter({hasText: /Partitionnement/});
  await partitionPair.locator('summary').click();
  await expect(partitionPair).toContainText('Parquet Snappy partitionné');
  await expect(partitionPair.getByText('Durée d’ingestion', {exact: true})).toBeVisible();
  await pairs.screenshot({path: resolve(output, '09-ecarts-controles.png')});

  const data = await page.request.get(path + '/export?format=json');
  expect(data.ok()).toBeTruthy();
  const exported = await data.json();
  expect(exported.runs).toHaveLength(20);
  expect(exported.runs.every((row: {result: {integrity: {rows: number; mask_violations: number}}}) =>
    row.result.integrity.rows === 10002 && row.result.integrity.mask_violations === 0)).toBeTruthy();
  expect(exported.comparison.pairs.some((pair: {factor: string; sql_comparable: boolean}) =>
    pair.factor === 'FORMAT' && !pair.sql_comparable)).toBeTruthy();

  const download = page.waitForEvent('download');
  await page.getByRole('link', {name: 'Exporter CSV'}).click();
  expect((await download).suggestedFilename()).toBe('benchmark-' + campaignId + '.csv');
  const csv = await request.get(path + '/export?format=csv');
  expect(await csv.text()).toContain('storage.original_bytes');
  await page.setViewportSize({width: 390, height: 844});
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.screenshot({path: resolve(output, '08-mobile.png')});
  await formats.focus();
  await expect(formats).toBeFocused();
  await expect(page.getByText('Faites défiler le tableau pour afficher les autres mesures.')).toBeVisible();
  expect(await formats.evaluate(node => node.scrollWidth)).toBeGreaterThan(await formats.evaluate(node => node.clientWidth));
  await formats.press('ArrowRight');
  await expect.poll(() => formats.evaluate(node => node.scrollLeft)).toBeGreaterThan(0);
  await formats.locator('..').screenshot({path: resolve(output, '11-table-mobile.png')});
});

test('the campaign form launches real storage jobs and validates SQL results', async ({page, request}) => {
  await page.goto('/benchmarks/new');
  await page.getByLabel('Nom de la campagne').fill('Qualification UI · ' + Date.now());
  await page.getByLabel('Source', {exact: true}).selectOption({label: 'Benchmark Small'});
  await page.getByLabel('Schéma', {exact: true}).selectOption('dbo');
  await page.getByLabel('Table', {exact: true}).selectOption({label: 'Invoice'});
  await page.getByRole('button', {name: 'Parquet brut', exact: true}).click();
  await page.getByRole('button', {name: 'Parquet Snappy', exact: true}).click();
  await page.getByLabel('Échauffements').selectOption({label: '0'});
  const submitted = page.waitForResponse(response => response.request().method() === 'POST' && response.url().endsWith('/launch'));
  await page.getByRole('button', {name: 'Lancer la campagne'}).click();
  const response = await submitted;
  expect(response.status()).toBe(202);
  const campaign = await response.json();
  await expect(page).toHaveURL(new RegExp('/benchmarks/' + campaign.id + '$'));
  await expect(page.getByRole('status').getByText(/En cours|En attente/)).toBeVisible();
  await page.screenshot({path: resolve(output, '04-execution.png')});
  await expect.poll(async () => (await (await request.get('/api/v1/benchmarks/' + campaign.id)).json()).state,
    {timeout: 60_000, intervals: [500, 1000, 3000]}).toBe('COMPLETED');
  const runs = await (await request.get('/api/v1/benchmarks/' + campaign.id + '/results')).json();
  expect(runs).toHaveLength(6);
  expect(runs[0].result.queries.COUNT.result.rows[0][0]).toBe('10002');
});

test('invalid configurations and asynchronous failures are explicit', async ({request}) => {
  test.skip(!campaignId, 'Set FINEDATA_P5_CAMPAIGN to a completed Small campaign.');
  const existing = await (await request.get('/api/v1/benchmarks/' + campaignId)).json();
  const invalid = await request.post('/api/v1/benchmarks', {data: {...existing.request, repetitions: 2}});
  expect(invalid.status()).toBe(400);
  expect(invalid.headers()['content-type']).toContain('application/problem+json');

  const created = await request.post('/api/v1/benchmarks', {data: {...existing.request,
    name: 'Qualification · table introuvable', table_id: 'f'.repeat(64)}});
  expect(created.status()).toBe(201);
  const campaign = await created.json();
  const path = '/api/v1/benchmarks/' + campaign.id;
  expect((await request.post(path + '/launch')).status()).toBe(202);
  await expect.poll(async () => (await (await request.get(path)).json()).state, {timeout: 20_000}).toBe('FAILED');
  const runs = await (await request.get(path + '/results')).json();
  expect(runs).toHaveLength(1);
  expect(runs[0].state).toBe('FAILED');
  expect(runs[0].job_id).toBeTruthy();
  expect(runs[0].error).toMatch(/Ingestion échouée/);
  expect((await request.post(path + '/launch')).status()).toBe(409);
});