import { expect, test } from '@playwright/test';
import { mkdir, readFile } from 'node:fs/promises';
import { resolve } from 'node:path';

const output = resolve('../local-data/p7/screenshots');
const secrets = process.env['FINEDATA_SECRET_DIR'] ?? '../local-data/secrets';

for (const engine of [
  {id: 'postgresql', name: 'PostgreSQL', host: 'demo-postgres', port: '5432', schema: 'demo', tls: false},
  {id: 'mysql', name: 'MySQL', host: 'demo-mysql', port: '3306', schema: 'finedata_demo', tls: true}
]) {
  test(`P7 ${engine.name} connexion, exploration et ingestion`, async ({page}) => {
    await mkdir(output, {recursive: true});
    const passwordFile = engine.id === 'postgresql' ? 'p7-postgres-reader' : 'p7-mysql-reader';
    const password = (await readFile(resolve(secrets, passwordFile), 'utf8')).trim();
    const name = `Démo ${engine.name} · ${Date.now()}`;
    const shot = (label: string) => page.screenshot({
      path: resolve(output, engine.id + '-' + label + '.png'), fullPage: true,
      mask: [page.locator('input[formcontrolname=password]'), page.locator('input[formcontrolname=username]')],
      maskColor: '#e6f1ea'
    });

    await page.goto('/sources/new');
    await expect(page.getByRole('button', {name: new RegExp(engine.name)})).toBeEnabled();
    if (engine.id === 'postgresql') await shot('moteurs');
    await page.getByRole('button', {name: new RegExp(engine.name)}).click();
    await expect(page.getByRole('heading', {name: 'Ajouter une connexion ' + engine.name})).toBeVisible();
    await expect(page.getByLabel('Port', {exact: true})).toHaveValue(engine.port);
    await page.getByLabel('Nom de la connexion').fill(name);
    await page.getByLabel('Hôte').fill(engine.host);
    await page.getByLabel('Nom de la base').fill('finedata_demo');
    await page.getByLabel('Nom d’utilisateur').fill('finedata_reader');
    await page.getByText('Paramètres avancés', {exact: true}).click();
    if (engine.tls) await page.getByLabel('Accepter un certificat non vérifié').check();
    else await page.getByLabel('Exiger une connexion SSL/TLS').uncheck();
    const passwordField = page.locator('input[formcontrolname=password]');
    await passwordField.fill('invalid-demo-password');
    await page.getByRole('button', {name: 'Tester la connexion'}).click();
    await expect(page.getByText('Échec de la connexion', {exact: true})).toBeVisible({timeout: 30000});
    await expect(page.getByRole('button', {name: 'Enregistrer la connexion'})).toBeDisabled();
    await shot('erreur');
    await passwordField.fill(password);
    await page.getByRole('button', {name: 'Tester la connexion'}).click();
    await expect(page.getByText('Connexion réussie', {exact: true})).toBeVisible({timeout: 30000});
    await shot('formulaire');
    const saving = page.waitForResponse(response => response.url().endsWith('/api/v1/sources')
      && response.request().method() === 'POST');
    await page.getByRole('button', {name: 'Enregistrer la connexion'}).click();
    const saved = await saving;
    expect(saved.status()).toBe(201);
    const source = await saved.json();
    expect(source.password).toBeUndefined();
    await page.getByRole('combobox', {name: 'Filtrer par moteur'}).selectOption(engine.id);
    const row = page.getByRole('row', {name: new RegExp(name)});
    await expect(row.getByText(engine.name, {exact: true})).toBeVisible();
    await row.getByRole('link', {name: 'Explorer'}).click();
    const context = page.getByRole('combobox', {name: engine.tls ? /Base MySQL/ : /^Schéma/});
    await expect(context).toHaveValue(engine.schema);
    await page.getByRole('button', {name: 'invoice', exact: true}).click();
    await expect(page.getByRole('cell', {name: 'amount', exact: true})).toBeVisible();
    await page.getByRole('button', {name: 'Aperçu des données'}).click();
    await expect(page.getByRole('cell', {name: '1.26', exact: true})).toBeVisible();
    await page.setViewportSize({width: 390, height: 844});
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
    await shot('explorer-mobile');
    await page.setViewportSize({width: 1440, height: 960});
    await page.getByRole('link', {name: 'Nouvelle ingestion'}).click();
    const next = page.getByRole('button', {name: 'Continuer'});
    await next.click();
    await expect(page.getByRole('region', {name: 'Colonnes et politiques'}).getByText('amount', {exact: true})).toBeVisible();
    await shot('ingestion');

    await page.goto('/benchmarks/new');
    await page.getByRole('combobox', {name: 'Source', exact: true}).selectOption(source.id);
    await page.getByRole('combobox', {name: 'Schéma', exact: true}).selectOption(engine.schema);
    await expect(page.getByRole('combobox', {name: 'Table', exact: true}).getByRole('option', {name: 'invoice'})).toBeAttached();
    await shot('benchmark');
  });
}
