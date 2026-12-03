import { expect, test } from '@playwright/test';
import { mkdir, readFile } from 'node:fs/promises';
import { resolve } from 'node:path';

const evidence = resolve('../local-data/p6/latest.json');
const capture = resolve('../local-data/p6/screenshots');

test.use({timezoneId: 'Africa/Casablanca', locale: 'fr-FR'});

test('SQL Explorer lit le snapshot historique Invoice par version et par date', async ({page, request}) => {
  const proof = JSON.parse(await readFile(evidence, 'utf8')).Invoice;
  const id: string = proof.table.table.id;
  const initial: string = proof.create.snapshot_id;
  const snapshotResponse = await request.get('/api/v1/iceberg/tables/' + id + '/snapshots');
  expect(snapshotResponse.ok()).toBe(true);
  const snapshots: {snapshot_id: string; committed_at: string}[] = await snapshotResponse.json();
  const snapshot = snapshots.find(item => item.snapshot_id === initial);
  if (!snapshot) throw new Error('Snapshot initial Invoice introuvable');
  const timestamp = new Date(snapshot.committed_at).toISOString().replace('T', ' ').replace('Z', ' UTC');
  const table = 'iceberg.finedata_iceberg.it_' + id.replaceAll('-', '');
  const select = 'SELECT count(*) AS invoice_count, sum(amount) AS invoice_total FROM ' + table;
  const byVersion = ' FOR VERSION AS OF ' + initial;

  await page.goto('/catalog/iceberg/' + id);
  await page.getByRole('main').getByRole('link', {name: 'SQL Explorer', exact: true}).click();
  const sql = page.getByRole('textbox', {name: 'Requête SQL'});
  const results = page.getByRole('region', {name: 'Tableau des résultats'});
  for (const [period, count, total] of [
    ['', '360', '47046.60'],
    [byVersion, '180', '17205.30'],
    [` FOR TIMESTAMP AS OF TIMESTAMP '${timestamp}'`, '180', '17205.30']
  ]) {
    await sql.fill(select + period);
    const completed = page.waitForResponse(response =>
      response.ok() && /\/api\/v1\/queries\/[^/]+\/results(?:\?|$)/.test(response.url())
    );
    await page.getByRole('button', {name: 'Run Query'}).click();
    expect((await (await completed).json()).rows).toEqual([[count, total]]);
    await expect(results.getByRole('cell', {name: count, exact: true})).toBeVisible();
    await expect(results.getByRole('cell', {name: total, exact: true})).toBeVisible();
  }

  for (const statement of [
    'CREATE TABLE ' + table + ' AS ' + select + byVersion,
    'INSERT INTO ' + table + ' SELECT * FROM ' + table + byVersion + ' WHERE FALSE',
    select + byVersion + '; DROP TABLE IF EXISTS iceberg.finedata_iceberg.it_00000000000000000000000000000000'
  ]) {
    const response = await request.post('/api/v1/queries', {data: {sql: statement}});
    expect(response.status()).toBe(422);
    expect((await response.json()).code).toBe('READ_ONLY_SQL');
  }

  for (const restrictedTable of ['lake.p1.invoice_p1_run2', 'system.runtime.nodes']) {
    const submitted = await request.post('/api/v1/queries', {
      data: {sql: 'SELECT count(*) FROM ' + restrictedTable}
    });
    expect(submitted.status()).toBe(202);
    const {id: queryId} = await submitted.json();
    await expect.poll(async () => {
      const response = await request.get('/api/v1/queries/' + queryId);
      expect(response.ok()).toBe(true);
      return response.json();
    }).toMatchObject({state: 'FAILED', error: expect.stringContaining('Accès refusé')});
  }
});

test('catalogue Iceberg, fichiers, snapshots et Time Travel sur les données qualifiées', async ({ page, request }) => {
  await mkdir(capture, {recursive: true});
  const proof = JSON.parse(await readFile(evidence, 'utf8')).Invoice;
  const id = proof.table.table.id;
  const initial = proof.create.snapshot_id;
  const current = proof.append.snapshot_id;

  await page.goto('/catalog');
  await page.getByRole('link', {name: 'Tables Iceberg', exact: true}).click();
  await expect(page.getByRole('heading', {name: 'Tables Iceberg'})).toBeVisible();
  await page.screenshot({path: resolve(capture, '02-catalogue.png')});
  await page.getByRole('link', {name: proof.table.table.name, exact: true}).click();
  await expect(page.getByText('Apache Iceberg v2')).toBeVisible({timeout: 20000});
  await expect(page.getByText(current, {exact: true})).toBeVisible();
  await page.screenshot({path: resolve(capture, '03-synthese.png')});

  await page.getByRole('button', {name: 'Partitions', exact: true}).click();
  await expect(page.getByRole('region', {name: 'Partitions Iceberg'}).getByRole('row').nth(1)).toBeVisible();
  await page.getByRole('button', {name: 'Files', exact: true}).click();
  await expect(page.getByRole('region', {name: 'Fichiers Iceberg'}).getByText(/\.parquet/).first()).toBeVisible();
  await page.getByRole('button', {name: 'Schema', exact: true}).click();
  await expect(page.getByRole('cell', {name: 'qualification_note', exact: true})).toBeVisible();
  await page.getByText('Ajouter une colonne nullable', {exact: true}).click();
  await expect(page.getByLabel('Nom de colonne')).toBeVisible();
  await page.screenshot({path: resolve(capture, '06-schema.png')});
  await page.getByRole('button', {name: 'Snapshots', exact: true}).press('Enter');
  await expect(page.getByRole('list', {name: 'Snapshots enregistrés'}).getByRole('listitem')).toHaveCount(2);
  await page.getByRole('button', {name: 'Comparer', exact: true}).click();
  await expect(page.getByText('+180 lignes', {exact: true})).toBeVisible();
  await page.screenshot({path: resolve(capture, '04-snapshots.png'), fullPage: true});

  const history = page.getByRole('button', {name: 'Aperçu du snapshot ' + initial, exact: true});
  await history.press('Enter');
  await expect(page.getByText(/Version historique/)).toBeVisible();
  const sample = page.getByRole('region', {name: 'Aperçu Time Travel'});
  await expect(sample.getByRole('row').nth(1)).toBeVisible();
  const compareHeading = await page.getByRole('heading', {name: 'Comparer deux versions'}).boundingBox();
  const sampleBounds = await sample.boundingBox();
  expect(compareHeading!.y).toBeLessThan(sampleBounds!.y);
  await page.screenshot({path: resolve(capture, '05-time-travel.png'), fullPage: true});
  await page.getByRole('button', {name: 'Afficher la version courante'}).click();
  await expect(page.getByText(/Version courante/)).toBeVisible();
  await expect(page.getByRole('columnheader', {name: 'qualification_note'})).toBeVisible();
  await page.setViewportSize({width: 390, height: 844});
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await page.getByRole('heading', {name: 'Historique des snapshots'}).scrollIntoViewIfNeeded();
  await page.screenshot({path: resolve(capture, '07-mobile.png')});
  const preview = page.getByRole('region', {name: 'Aperçu Time Travel'});
  await preview.focus();
  expect(await preview.evaluate(e => e.scrollWidth - e.clientWidth)).toBeGreaterThan(0);
  await preview.press('ArrowRight');
  await expect.poll(() => preview.evaluate(e => e.scrollLeft)).toBeGreaterThan(0);
  await preview.screenshot({path: resolve(capture, '09-table-mobile.png')});

  const customer = JSON.parse(await readFile(evidence, 'utf8')).Customer;
  const historical = await request.get('/api/v1/iceberg/tables/' + customer.table.table.id
    + '/preview?snapshot=' + customer.create.snapshot_id);
  expect(historical.ok()).toBeTruthy();
  expect(await historical.text()).not.toContain('@example.invalid');
  expect((await request.get('/api/v1/iceberg/tables/' + id + '/preview?snapshot=9999999999999999999')).status()).toBe(422);

  await page.setViewportSize({width: 1440, height: 960});
  const customerId = customer.table.table.id;
  const versions = await (await request.get('/api/v1/iceberg/tables/' + customerId + '/snapshots')).json();
  await page.goto('/catalog/iceberg/' + customerId);
  await page.getByRole('button', {name: 'Snapshots', exact: true}).click();
  const date = page.getByLabel('Date et heure locales');
  await expect(date).toHaveAttribute('step', '1');
  for (const version of [...versions].reverse()) {
    const local = await page.evaluate((iso: string) => {
      const instant = new Date(Math.ceil(Date.parse(iso) / 1000) * 1000);
      return new Date(instant.getTime() - instant.getTimezoneOffset() * 60_000).toISOString().slice(0, 19);
    }, version.committed_at);
    await date.fill(local);
    await page.getByRole('button', {name: 'Afficher à cette date'}).click();
    const status = page.getByRole('region', {name: 'Données de la version'}).getByRole('status');
    await expect(status).toContainText(version.snapshot_id, {timeout: 15000});
  }
  const timelineAndDate = page.locator('.iceberg-content');
  await timelineAndDate.screenshot({path: resolve(capture, '10-date-seconde.png')});
});

test('assistant Iceberg crée une table réelle et SQL Explorer reste en lecture seule', async ({page, request}) => {
  await mkdir(capture, {recursive: true});
  const sources = (await (await request.get('/api/v1/sources?size=100')).json()).items;
  const source = sources.find((item: {database: string}) => item.database === 'FineDataIcebergDemo');
  expect(source).toBeTruthy();
  const table = (await (await request.get('/api/v1/sources/' + source.id + '/tables?schema=dbo')).json())
    .items.find((item: {name: string}) => item.name === 'InvoiceInitial');
  expect(table).toBeTruthy();
  await page.goto('/explorer/' + source.id + '/ingest/' + table.id);
  const next = page.getByRole('button', {name: 'Continuer'});
  await next.click();
  await next.click();
  await page.getByLabel('Format de table').selectOption('ICEBERG');
  await expect(page.getByLabel('Format de fichier')).toBeDisabled();
  await expect(page.getByText('Table Iceberg publiée avec ZSTD.')).toBeVisible();
  await expect(page.getByLabel(/Compression du lot Parquet/)).toHaveValue('SNAPPY');
  const destination = 'p6-ui-' + Date.now();
  await page.getByLabel('Nom de destination').fill(destination);
  await page.screenshot({path: resolve(capture, '01-assistant.png')});
  await next.click();
  await page.getByLabel('Transformation').selectOption('MONTH');
  await page.getByLabel('Colonne de partition').selectOption('invoice_date');
  await next.click();
  await page.getByRole('button', {name: 'Lancer l’ingestion'}).click();
  await expect(page.getByRole('link', {name: 'Ouvrir la table'})).toBeVisible({timeout: 90000});
  await page.screenshot({path: resolve(capture, '08-publication.png')});
  await page.getByRole('link', {name: 'Ouvrir la table'}).click();
  await page.getByRole('main').getByRole('link', {name: 'SQL Explorer', exact: true}).click();
  await expect(page).toHaveURL(/\/sql\?iceberg=/);
  const sql = page.getByRole('textbox', {name: 'Requête SQL'});
  await expect(sql).toHaveValue(/FROM iceberg\.finedata_iceberg\.it_/);
  await sql.press('Control+Enter');
  await expect(page.getByRole('region', {name: 'Tableau des résultats'})).toBeVisible({timeout: 30000});
  await sql.fill('INSERT INTO iceberg.finedata_iceberg.it_00000000000000000000000000000006 VALUES (1, current_date)');
  await page.getByRole('button', {name: 'Run Query'}).click();
  await expect(page.getByRole('alert').filter({hasText: 'Une seule requête SELECT'})).toBeVisible();
});
