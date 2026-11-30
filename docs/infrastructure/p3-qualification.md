# Qualification P3 — 30 novembre 2026

Vérifications sur Windows x64 avec Docker Desktop, contexte `desktop-linux`, 16 CPU et 7,44 Gio disponibles. L’application tournait avec SQL Server Developer 2022 CU28, PostgreSQL 17.12, RustFS 1.0.7, Hive Metastore 4.2.1 et Trino 484. L’API utilise Java 21, Spring Boot 4.2.0, Spring Batch 6.1.0, Apache Parquet 1.18.2 et AWS SDK Java v2 2.59.6. L’interface utilise Angular 22.3.0.

## Plateforme et migration

- La commande de démarrage [du guide P3](p3-local.md#démarrage-de-la-démonstration) a réussi avec les profils `demo` et `analytics`. L’interface répond sur le port loopback 4200.
- La restauration PostgreSQL a conservé les quatre connexions P2. Le comptage et l’empreinte des lignes avant la copie et après la restauration concordent. L’exploration SQL Server et l’ingestion utilisent la clé de chiffrement P2 existante.
- Les volumes PostgreSQL et RustFS P1 et le volume SQL Server P2 sont réutilisés. L’ancienne base applicative P2 et son archive sont conservées. La fixture P1 `p1_run2` a été relue avec son inventaire SHA-256. Les assertions Parquet, CSV et Hive/Trino ont réussi.

## Ingestions réelles

Les valeurs ci-dessous proviennent d’un essai avec les services analytiques actifs, un lot de 23 et un fetch JDBC de 17. Les octets correspondent aux fichiers de données vérifiés, hors manifeste. Les durées sont celles relevées par le moteur. Les durées par opération et le débit sont consultables dans le détail du job.

| Scénario | Lignes écrites | Fichiers | Partitions | Octets | Durée |
|---|---:|---:|---:|---:|---:|
| Customer en Parquet Snappy | 100 | 1 | 0 | 9 768 | 1 586 ms |
| Invoice en Parquet ZSTD | 300 | 100 | 100 | 99 079 | 2 982 ms |
| Invoice en CSV sans compression | 300 | 1 | 0 | 12 428 | 164 ms |
| Payment en CSV GZIP | 200 | 1 | 0 | 2 232 | 94 ms |
| Invoice avec partition texte sans protection | 0 | 0 | 0 | 0 | 79 ms |

La relecture indépendante de RustFS a recalculé les tailles et SHA-256. Pour les 100 clients, `last_name` était masqué, `email` correspondait au HMAC recomputé depuis le SQL Server et les valeurs originales étaient absentes de ces champs. Pour chaque facture, l’identifiant, la date et le montant DECIMAL concordaient avec SQL Server, y compris les 100 chemins Hive-style. Le CSV Invoice et le CSV GZIP Payment ont été relus et comparés sur les identifiants, les dates et les montants. Le job rejeté était `FAILED`, son résultat retournait HTTP 409 et son préfixe RustFS ne contenait aucun objet. Une sonde du client d’ingestion a envoyé 8 454 144 octets en deux parties, vérifié le SHA-256 et confirmé le refus d’un écrasement.

Les Parquet Invoice de cet essai ont également été copiés à l’identique dans le préfixe de qualification P1. Une table externe Hive `lake.p1.p3_invoice_013800271` a été créée pour l’essai avec `external_location` en `s3a://`. Après découverte des partitions avec `system.sync_partition_metadata`, Trino et SQL Server ont renvoyé 300 lignes, 100 dates distinctes et la même somme DECIMAL de 35 695,50.

Exemples de clés produites, avec identifiant d’exécution représenté par `<job>`.

- `ingestion/customer-protected-012920992/<job>/data/part-000001.parquet`
- `ingestion/invoice-partitioned-012920992/<job>/data/invoice_date=2026-10-31/part-000001.parquet`
- `ingestion/invoice-csv-012920992/<job>/data/part-000001.csv`
- `ingestion/payment-gzip-012920992/<job>/data/part-000001.csv.gz`

## Mémoire observée

Somme des consommations par conteneur issue de `docker stats --no-stream`. Il s’agit de points de mesure, hors consommation du moteur Docker.

| Échantillon | Plateforme | API |
|---|---:|---:|
| Au repos avec Hive et Trino | 2,69 Gio | 338,8 Mio |
| Pendant Invoice ZSTD, job RUNNING avant et après le relevé | 2,99 Gio | 391,7 Mio |

Le job mesuré a ensuite atteint `COMPLETED`. Les sept conteneurs présentaient `OOMKilled=false` et `RestartCount=0` après l’essai. Ces mesures portent sur les volumes synthétiques indiqués ci-dessus.

## Tests et preuves

- Maven `verify` a réussi avec 10 tests. Les cas ciblés couvrent Parquet sans compression, Snappy et ZSTD, DECIMAL jusqu’à 38 chiffres, Unicode, dates/heures, binaire, valeurs NULL, CSV et GZIP, masquage et validation des partitions.
- Le script REST a vérifié HTTP 202, le rejeu avec la même clé, le rejet 409 pour une configuration différente, les filtres, la prévisualisation déterministe et les états terminaux.
- Playwright et Edge ont exécuté Source Explorer → assistant → aperçu protégé → lancement → fiche avec résultat vérifié → liste filtrée. La revue indépendante Impeccable a confirmé les corrections ciblées après recapture. La largeur de 390 px, le focus clavier, la lisibilité des empreintes et le maintien des filtres soumis pendant le rafraîchissement ont été contrôlés.
- Captures [assistant](p3-screenshots/01-assistant.png), [protection](p3-screenshots/02-protection.png), [stockage](p3-screenshots/03-stockage.png), [performance](p3-screenshots/07-performance.png), [vérification](p3-screenshots/08-verification.png), [jobs](p3-screenshots/04-jobs.png), [détail](p3-screenshots/05-detail.png) et [protection mobile](p3-screenshots/06-protection-mobile.png).

### Rejouer la qualification

```powershell
& ([scriptblock]::Create([IO.File]::ReadAllText((Join-Path $PWD 'infra/qualification/Invoke-P3Scenarios.ps1'))))
docker compose --env-file local-data/p3.env --profile p3-qualification build p3-readback
docker compose --env-file local-data/p3.env run --rm --no-deps p3-readback
```

Les inventaires et mesures bruts restent dans `local-data/p3-qualification/`. Exécutez le test navigateur depuis `frontend` avec `npx playwright test ingestion.spec.ts` si Edge et les dépendances du frontend sont déjà disponibles.

## Limites

L’autorisation applicative par rôle, l’annulation et la reprise d’un job interrompu restent hors de la livraison. L’enregistrement des datasets et les requêtes Trino depuis l’application relèvent de P4. La lecture GZIP a été vérifiée directement depuis RustFS. Les tests sur sources actives en écriture et sur volumes élevés restent à mener. Les plafonds de données et la sémantique de publication sont détaillés dans le [guide local P3](p3-local.md#ingestion-et-publication).
