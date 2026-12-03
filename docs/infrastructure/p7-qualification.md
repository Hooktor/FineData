# Qualification des connecteurs P7

Qualification locale le 3 décembre 2026 sur Java 21, PostgreSQL 17.12, MySQL 8.4.13, SQL Server 2022-CU28, Trino 484 et les volumes FineData existants. Les [profils Docker, licences et types](p7-local.md) décrivent le mode de démarrage et les règles de conversion.

## Méthode

La fixture de chaque nouvelle source contient 100 clients, 200 factures et 100 paiements. Le script `infra/qualification/qualify-p7.mjs` vérifie la connexion réelle, le refus de faux identifiants, les clés et colonnes JDBC ainsi que l’aperçu borné. Il compare deux agrégats Trino au `COUNT(*)` et au `SUM(amount)` calculés par le client natif avec le lecteur de chaque source. Les jobs utilisent un batch de 17 et un fetch JDBC de 11. Les fichiers RustFS sont vérifiés par inventaire et empreinte.

Le jeu `Mapping_Edge%` teste entre autres Unicode, chaîne vide, NULL, précision 38 et échelle 9, octets non textuels et un instant saisi avec un décalage de +05:30. Les colonnes sensibles de Customer sont masquées et la preuve HMAC de la première ligne est recalculée localement. Le rapport présente les résultats agrégés de ces contrôles.

## Résultats observés

| Moteur | COUNT et SUM de la source | Hive Parquet ZSTD partitionné | Hive CSV GZIP, dérivé Parquet | Iceberg v2 |
|---|---|---|---|---|
| PostgreSQL | 200 / 25 127,00 | 200 / 25 127,00 et 90 partitions | 200 / 25 127,00 | 200 / 25 127,00 au snapshot initial |
| MySQL | 200 / 25 127,00 | 200 / 25 127,00 et 90 partitions | 200 / 25 127,00 | 200 / 25 127,00 au snapshot initial |

Les 100 clients PostgreSQL respectent le masquage et le HMAC. Les 33 valeurs NULL et 34 chaînes vides de `city` restent distinctes. Le lecteur PostgreSQL conserve l’UUID, le binaire `00FF7F`, la décimale exacte, et l’instant `2025-02-10 07:15:00.123456` sous la convention UTC. L’inclusion de JSONB dans un export déclenche l’échec explicite du job. Le job qui exclut JSONB et ARRAY publie ses trois lignes.

Les 100 clients MySQL donnent les mêmes résultats de masquage, HMAC, NULL et chaînes vides. La table limite préserve `18446744073709551615` pour BIGINT UNSIGNED, `4294967295` pour INT UNSIGNED, ainsi que la valeur 2 de TINYINT(1). Le `BIT(9)` restitue `016D` et `0000` sur deux octets. L’adaptateur convertit les bits en binaire dans la projection MySQL pour contourner une incompatibilité de lecture de flux du pilote. La décimale, Unicode, le BLOB vide, le BLOB `00FF7F`, ENUM et le document JSON ont été relus. DATETIME a conservé `12:45:00.123456` et TIMESTAMP a restitué l’instant `07:15:00.123456` en UTC.

| Moteur | Dataset Hive Invoice | Table Iceberg Invoice | Snapshot |
|---|---|---|---|
| PostgreSQL | `636d1ce2-c06f-4f25-8d6d-f33e36f9e837` | `b6c6d546-0eb9-3849-aabb-5bd6108a9e81` | `5439013781845870048` |
| MySQL | `ebb46314-61c2-46c6-9e2b-602955023b2b` | `deb96ab5-de91-326b-a10e-1a2dfe13ed66` | `3001038440051900724` |

## Benchmarks ciblés

Chaque campagne compare CSV non compressé et Parquet non compressé sur la même table, avec un échauffement et trois répétitions par format. Les requêtes sont COUNT et SUM. Les deux formats aboutissent à Parquet pour le SQL. Les valeurs ci-dessous sont des médianes pour ce petit jeu et n’établissent pas de classement des moteurs.

| Moteur et format de départ | Conversion CSV (ms) | Publication catalogue (ms) | Publication totale (ms) | Octets d’origine | Octets dérivés | SQL SUM (ms) |
|---|---:|---:|---:|---:|---:|---:|
| PostgreSQL CSV | 11,678 | 960,654 | 999,100 | 8 051 | 4 144 | 59 |
| PostgreSQL Parquet | — | 1 067,897 | 1 067,897 | 7 881 | 0 | 61 |
| MySQL CSV | 12,373 | 748,398 | 786,380 | 8 051 | 4 144 | 46 |
| MySQL Parquet | — | 806,698 | 806,698 | 7 881 | 0 | 63 |

Les deux campagnes ont chacune terminé leurs huit exécutions, avec les mêmes COUNT et SUM que les sources à chaque répétition. Les mesures brutes sont disponibles localement via l’export JSON des benchmarks.

| Campagne | Identifiant |
|---|---|
| PostgreSQL | `75c4b121-2aac-4e51-8566-749f84f4081a` |
| MySQL | `c728022e-7ac2-4005-9b1d-948ee13f698d` |

Le chronomètre de conversion mesure le transcodage. La publication totale inclut également les étapes de matérialisation et de catalogage. Chaque médiane est calculée séparément.

## Revue Angular

Les écrans réutilisent le système de design FineData. Les scénarios Edge couvrent les erreurs et réussites de connexion, le filtre par moteur, les métadonnées et l’aperçu, l’accès à l’assistant et le choix de source dans Benchmarks. La revue du rendu s’appuie sur le référentiel Impeccable et les fichiers `PRODUCT.md` et `DESIGN.md`. Les captures et contrôles de rendu proviennent de Playwright.

| Écran | Captures |
|---|---|
| Choix de source | [Moteurs](p7-screenshots/postgresql-moteurs.png) |
| Connexion et diagnostic | [PostgreSQL](p7-screenshots/postgresql-formulaire.png) · [MySQL](p7-screenshots/mysql-formulaire.png) · [Erreur MySQL](p7-screenshots/mysql-erreur.png) |
| Parcours | [Exploration MySQL à 390 px](p7-screenshots/mysql-explorer-mobile.png) · [Ingestion PostgreSQL](p7-screenshots/postgresql-ingestion.png) · [Source MySQL dans Benchmarks](p7-screenshots/mysql-benchmark.png) |

Les formulaires sont alignés à 1 440 px et les explorateurs restent dans la fenêtre à 390 px. Le nom qualifié se replie entre la base et la table. Les contrastes mesurés sur les paires de couleurs utilisées vont de 6,21:1 à 15,34:1. Les champs d’identification sont masqués dans les captures.

## Ressources et non-régression

Avec les neuf conteneurs actifs, le maximum agrégé a été de **4,35 Gio** sur 42 relevés `docker stats --no-stream`. PostgreSQL source a atteint 50,65 Mio sur 512 Mio et MySQL 478,2 Mio sur 768 Mio. Les valeurs excluent la VM et le moteur Docker. Aucun des neuf conteneurs actifs ne déclarait d’OOM lors du contrôle.

Les comptes sources ont refusé les UPDATE. MySQL a enregistré 80 commandes `Com_stmt_fetch` lors du relevé, après 51 au relevé précédent. La liste blanche a rejeté l’accès par le gestionnaire JDBC à PostgreSQL technique. La source SQL Server déjà enregistrée est restée disponible. Le scénario P6 a retrouvé les snapshots Invoice via SQL Explorer et confirmé la lecture seule. Les exports Small et Medium de P5 ont conservé leurs empreintes SHA-256.

Le build Maven a réussi 45 tests. Angular a compilé en mode production. Six scénarios Edge ont réussi au total, comprenant les deux parcours de connexion P7, la connexion et l’ingestion SQL Server, la lecture d’un dataset Hive historique et le Time Travel SQL Explorer sur Invoice P6.

## Limites et périmètre

- La vérification TLS stricte a refusé les configurations de démonstration dépourvues d’une chaîne de confiance adéquate. La connexion MySQL TLS a réussi avec le certificat auto-signé explicitement accepté. Le PostgreSQL de démonstration utilise le réseau Docker local sans TLS. Le succès TLS avec une CA de confiance n’a pas été qualifié.
- Les vues sont bornées par le moteur, la projection et les autorisations du compte configuré. La navigation part d’une base autorisée par connexion.
- La lecture SQL native du CSV strict reste indisponible. Trino interroge le dérivé Parquet typé, et les benchmarks mesurent séparément le coût de conversion et le stockage de ce dérivé.
- Le lanceur Impeccable était indisponible dans l’environnement de qualification. La revue visuelle a appliqué son référentiel aux captures Playwright.
- Le pipeline reste local et mono-utilisateur. RBAC, CDC et mesures à cache froid sont hors périmètre.
