# Qualification P4 — Catalogue et SQL Explorer

Essais du 30 novembre 2026 sous Windows x64, Docker Desktop et Edge. Le PostgreSQL logique unifié, SQL Server Developer, RustFS 1.0.7, Hive Metastore 4.2.1 et Trino 484 ont conservé leurs volumes. L’API Spring Boot utilise Trino JDBC 484 et JSqlParser 5.3. Le démarrage et les routes sont décrits dans le [guide P4](p4-local.md).

## Tables publiées et résultats réels

Les tables ci-dessous correspondent au dernier essai complet enregistré. Elles appartiennent à `lake.finedata`. Les sources sont les données synthétiques de démonstration.

| Export | Table Trino | Vérification |
|---|---|---|
| Customer, Parquet Snappy | `ds_eed5dffa528f4728aba7b9ae3bec5e54` | 100 lignes. Les noms masqués et les HMAC sont présents sur les 100 lignes. Cinq lignes protégées ont été relues depuis Angular. |
| Invoice, Parquet ZSTD | `ds_45e6a0e05e8240058f03f17fb72a5877` | Trino et SQL Server donnent 300 lignes, 100 partitions et 35 695,50. |
| Payment, CSV GZIP | `ds_e0b9ce9f1799458da72d3ed6422ae4fe` | Trino et SQL Server donnent 200 lignes et 23 797,00. |
| Fixture CSV non compressée | `ds_7e501fbb3aa04beca563ad7b41f0d2b3` | Quatre lignes. NULL, chaîne vide, Unicode, virgule, guillemets, CRLF et marqueur littéral conservés. DECIMAL maximal de la fixture relu exactement à 99 999 999 999 999,99. |
| Payment, Parquet Snappy, après reprise | `ds_910eb4a541a243089b4c59b685decd67` | Ingestion terminée pendant l’arrêt contrôlé de Trino. Publication `FAILED`, puis `PUBLISHED` après redémarrage et relance avec le même job et la même heure de fin d’ingestion. |

Les cas CSV ont été lus via la représentation Parquet typée, conformément au [guide P4](p4-local.md#publication). Les originaux CSV restent consultables dans Storage. La relance d’un dataset Invoice déjà publié a conservé sa table et sa date de publication. Les fichiers et les dates de modification ont été vérifiés au moyen de l’API Storage.

La [qualification complémentaire CSV](../benchmarks/csv-qualification.md) isole la lecture native et ses pertes sur la fixture, puis mesure séparément la conversion, la publication et l’espace occupé par le dérivé.

Extraits des requêtes exécutées dans SQL Explorer ou via son API. Les trois tables sont les mêmes que dans le tableau.

```sql
SELECT last_name, email
FROM lake.finedata.ds_eed5dffa528f4728aba7b9ae3bec5e54
ORDER BY customer_id;

SELECT count(*) AS rows, count(DISTINCT invoice_date) AS partitions, sum(amount) AS total
FROM lake.finedata.ds_45e6a0e05e8240058f03f17fb72a5877;

SELECT count(*) AS rows, sum(amount) AS total
FROM lake.finedata.ds_e0b9ce9f1799458da72d3ed6422ae4fe;
```

## Droits, limites et non-régression

- L’API a rejeté un `DELETE` commenté avec HTTP 422. Le test Maven rejette aussi les instructions multiples et les écritures dissimulées derrière une première instruction SELECT.
- L’identité SQL Explorer a reçu un refus au niveau Trino pour `CREATE TABLE`, l’accès au schéma de qualification P1 et l’accès à `system.runtime.nodes`. La fixture P1 `p1_run2` est restée lisible via l’identité de qualification.
- La demande limitée à cinq lignes a retourné cinq lignes et le marqueur de troncature. La demande réglée à une seconde a terminé en échec de délai après 1 546 ms mesurées de bout en bout.
- Maven `verify` a réussi avec 21 tests, dont 11 pour P4. Les premières passes ont révélé une politique S3 non montée, la normalisation du séparateur final par Hive et le droit de synchronisation des partitions. Les essais avec la configuration corrigée ont validé la reprise sans réingestion.
- Playwright a vérifié le parcours Storage → Data Catalog → détail → fichiers → SQL Explorer, l’exécution au clavier et le rejet d’une écriture. La revue Impeccable indépendante a confirmé que l’éditeur et le bouton restent visibles dès le premier écran à 390 px, que l’historique indique son défilement et que les formats distinguent les datasets homonymes.

## Mémoire

Les sept services ont totalisé **2,98 Gio au repos** et **3,04 Gio** pendant une requête SQL qui était `RUNNING` avant et après le relevé. Trino est passé de 911,2 Mio à 974,2 Mio, et l’API se situait autour de 468 Mio. Aucun conteneur ne présentait `OOMKilled=true`. Ces points de mesure portent sur une machine Docker disposant de 7,44 Gio et n’incluent pas le moteur Docker.

## Captures et reproduction

[Storage](p4-screenshots/01-storage.png) · [Data Catalog](p4-screenshots/02-catalogue.png) · [Dataset Details](p4-screenshots/03-dataset.png) · [SQL Explorer](p4-screenshots/04-sql.png) · [SQL Explorer à 390 px](p4-screenshots/05-sql-mobile.png)

Rejouer le scénario intégré depuis la racine du dépôt. Le paramètre `-PublicationFailure` arrête puis redémarre temporairement Trino. Le paramètre `-CsvEdges` exploite la fixture synthétique de [qualification CSV](../../infra/qualification/p4-csv-fixture.sql) après chargement de celle-ci dans FineDataDemo.

```powershell
& ([scriptblock]::Create([IO.File]::ReadAllText((Join-Path $PWD 'infra/qualification/Invoke-P4Scenarios.ps1')))) -PublicationFailure
```

Depuis `frontend`, exécuter `npx playwright test catalog.spec.ts` après qualification. Les inventaires JSON et mesures brutes sont dans `local-data/p4-qualification/`.

Les identités techniques de Trino sont distinctes et autorisées par des règles locales. L’authentification des utilisateurs et l’authentification réseau de ces identités restent hors de cette livraison. Les types Hive indisponibles, dont TIME sans date, sont rejetés lors de la publication. Les limites et le comportement de reprise sont documentés dans le [guide P4](p4-local.md).
