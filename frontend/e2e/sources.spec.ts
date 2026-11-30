import { test, expect } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';

const output=resolve('../local-data/p2/screenshots');
const passwordPath=process.env['FINEDATA_DEMO_PASSWORD_FILE'] ?? '../local-data/secrets/demo-sqlserver-reader';

test('réseau, RFC 9457 et parcours SQL Server dans Angular', async ({page,request}) => {
  const password=(await readFile(passwordPath,'utf8')).trim();
  const origin=await request.post('/api/v1/connection-tests',{headers:{Origin:'https://example.invalid'},data:{}});
  expect(origin.status()).toBe(403);
  const invalid=await request.post('/api/v1/connection-tests',{data:{}});
  expect(invalid.status()).toBe(400);
  expect(invalid.headers()['content-type']).toContain('application/problem+json');
  const label='Finance commerciale · ' + new Date().toISOString().slice(11,19).replaceAll(':','');
  await page.goto('/');
  await page.getByRole('link',{name:'Data Sources',exact:true}).click();
  await expect(page.getByRole('heading',{name:'Data Sources'})).toBeVisible();
  const empty=page.getByRole('heading',{name:'Aucune source pour le moment'});
  if((await (await request.get('/api/v1/sources')).json()).total===0) { await expect(empty).toBeVisible(); }
  if(await empty.isVisible()) await page.screenshot({path:resolve(output,'01-sources-vides.png'),fullPage:true});
  await page.getByRole('link',{name:'Ajouter une source'}).first().click();
  await expect(page.getByRole('button',{name:/Microsoft SQL Server/})).toBeVisible();
  await page.screenshot({path:resolve(output,'00-moteurs.png'),fullPage:true});
  await page.getByRole('button',{name:/Microsoft SQL Server/}).click();
  await page.getByRole('button',{name:'Tester la connexion'}).click();
  await expect(page.getByText('Saisissez un nom (128 caractères maximum).')).toBeVisible();
  await page.getByLabel('Nom de la connexion').fill(label);
  await page.getByLabel('Hôte').fill('demo-sqlserver');
  await page.getByLabel('Nom de la base').fill('FineDataDemo');
  await page.getByLabel('Nom d’utilisateur').fill('finedata_reader');
  await page.locator('input[formcontrolname=password]').fill('invalid-test-password');
  await page.getByText('Paramètres avancés').click();
  await page.getByLabel('Faire confiance au certificat').check();
  await page.getByRole('button',{name:'Tester la connexion'}).click();
  await expect(page.getByText('Échec de la connexion',{exact:true})).toBeVisible({timeout:30_000});
  await expect(page.getByText(/Vérifiez le compte SQL Server/).first()).toBeVisible();
  await page.screenshot({path:resolve(output,'02-diagnostic-echec.png'),fullPage:true});

  await page.locator('input[formcontrolname=password]').fill(password);
  await page.getByRole('button',{name:'Tester la connexion'}).click();
  await expect(page.getByText('Connexion réussie',{exact:true})).toBeVisible({timeout:40_000});
  await page.screenshot({path:resolve(output,'03-diagnostic-reussi.png'),fullPage:true,
    mask:[page.locator('input[formcontrolname=password]')],maskColor:'#e6f1ea'});
  const saved=page.waitForResponse(response=>response.url().endsWith('/api/v1/sources')&&response.request().method()==='POST');
  await page.getByRole('button',{name:'Enregistrer la connexion'}).click();
  const response=await saved;
  expect(response.status()).toBe(201);
  const source=await response.json();
  expect(source.password).toBeUndefined();
  expect(source.last_test_at).toBeTruthy();
  await expect(page.getByText(label,{exact:true})).toBeVisible();
  await page.screenshot({path:resolve(output,'04-sources.png'),fullPage:true});
  await page.getByRole('textbox',{name:'Rechercher des sources'}).fill('sans résultat');
  await expect(page.getByText('Aucune source ne correspond')).toBeVisible();
  await page.screenshot({path:resolve(output,'05-recherche-vide.png'),fullPage:true});
  await page.getByRole('button',{name:'Effacer les filtres'}).click();
  await page.getByRole('row',{name:new RegExp(label)}).getByRole('link',{name:'Explorer'}).click();
  await expect(page.getByRole('heading',{name:'Source Explorer'})).toBeVisible();
  await page.getByRole('combobox',{name:/^Schéma/}).selectOption('dbo');
  await page.getByRole('button',{name:'Invoice',exact:true}).click();
  await expect(page.getByRole('cell',{name:'amount',exact:true})).toBeVisible();
  await page.screenshot({path:resolve(output,'06-explorer-colonnes.png'),fullPage:true});
  await page.getByRole('button',{name:'Aperçu des données'}).click();
  await expect(page.getByText('25 lignes affichées',{exact:false})).toBeVisible();
  await expect(page.getByRole('cell',{name:'31.12',exact:true})).toBeVisible();
  await page.screenshot({path:resolve(output,'07-explorer-apercu.png'),fullPage:true});

  await page.setViewportSize({width:390,height:844});
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await expect(page.getByText('Faites défiler le tableau pour accéder à toutes les colonnes.')).toBeVisible();
  await page.screenshot({path:resolve(output,'08-explorer-mobile.png'),fullPage:true});
  const scrollRegion=page.getByRole('region',{name:'Tableau de l’aperçu'});
  await scrollRegion.focus();
  await page.keyboard.press('End');
  await page.keyboard.press('ArrowRight');
  await expect.poll(()=>scrollRegion.evaluate(node=>node.scrollLeft)).toBeGreaterThan(0);
  const read=await request.get('/api/v1/sources/'+source.id);
  expect(read.ok()).toBeTruthy();
  expect(await read.text()).not.toContain(password);

  await page.setViewportSize({width:1440,height:960});
  await page.goto('/sources/'+source.id+'/edit');
  await expect(page.getByLabel('Nom de la connexion')).toHaveValue(label);
  await expect(page.locator('input[formcontrolname=password]')).toHaveValue('');
  await page.getByLabel('Nom de la connexion').fill(label+' · Vérifiée');
  await page.locator('input[formcontrolname=password]').fill(password);
  await page.getByRole('button',{name:'Tester la connexion'}).click();
  await expect(page.getByText('Connexion réussie',{exact:true})).toBeVisible();
  await page.getByRole('button',{name:'Enregistrer la connexion'}).click();
  await expect(page.getByText(label+' · Vérifiée',{exact:true})).toBeVisible();
  const updated=await request.get('/api/v1/sources/'+source.id);
  expect((await updated.json()).name).toBe(label+' · Vérifiée');
});

test('première utilisation sur une base technique neuve', async ({page}) => {
  const emptyUrl=process.env['FINEDATA_EMPTY_URL'];
  test.skip(!emptyUrl,'Un projet Compose à base neuve est requis pour cette capture.');
  await page.goto(emptyUrl!);
  await expect(page.getByRole('heading',{name:'Aucune source pour le moment'})).toBeVisible();
  await page.screenshot({path:resolve(output,'01-sources-vides.png'),fullPage:true});
});
