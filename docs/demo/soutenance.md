# Démonstration FineData

## Avant la séance

Utiliser Docker Desktop en mode Linux avec les secrets de l’installation, le projet Compose et les volumes existants. La qualification utilisait 7,44 Gio et 16 CPU visibles par le moteur Docker. Démarrer depuis la racine du dépôt.

```powershell
docker compose --env-file local-data/p3.env --profile demo --profile analytics up -d --build --wait --wait-timeout 300
```

Si Docker est absent du PATH sur la machine qualifiée, appeler `$env:LOCALAPPDATA\Programs\DockerDesktop\resources\bin\docker.exe` avec les mêmes arguments. Ouvrir [le tableau de bord](http://127.0.0.1:4200/dashboard) et [Small Invoice](http://127.0.0.1:4200/benchmarks/10704acc-1622-49ed-ae90-00049888ce50) avant de partager l’écran. Cette campagne est persistée dans PostgreSQL sur la machine qualifiée. Sur une autre installation, exécuter le [script Small](../infrastructure/p5-local.md#préparer-une-campagne-de-référence) en amont et conserver le nouvel identifiant.

## Parcours

1. Sur le tableau de bord, relier les compteurs aux écrans Sources, Catalogue et Storage Jobs.
2. Dans Data Sources, ouvrir la connexion SQL Server de démonstration et montrer son diagnostic de lecture. Dans Source Explorer, choisir `dbo.Customer` pour les colonnes et types, ou `dbo.Invoice` pour le schéma et les montants `DECIMAL(18,2)`.
3. Depuis `Customer`, ouvrir **Nouvelle ingestion**. Prévisualiser `last_name` avec **Masquage total**, `email` avec **HMAC-SHA-256** et éventuellement une autre colonne avec **Exclure**. Le masque est réalisé avant la sérialisation. Lancer si le temps le permet ou consulter un job protégé déjà terminé.
4. Dans Storage Jobs, montrer le statut, les lignes, les octets, le manifeste et les contrôles SHA-256. Dans Data Catalog, ouvrir le dataset lié puis ses fichiers et son schéma.
5. Ouvrir SQL Explorer depuis la fiche du dataset. Le nom technique `ds_…` est déjà dans l’éditeur. Exécuter la requête correspondante ci-dessous.
6. Dans Benchmarks, ouvrir **Small Invoice**. Montrer les octets d’origine et dérivés, puis sélectionner **Temps de requête** et **Filtre sur une date**. Basculer entre Parquet natif et CSV → Parquet dérivé. Déplier l’écart de partitionnement et une mesure individuelle. Exporter les résultats en CSV ou JSON.

## Requêtes prêtes à adapter

Remplacer `ds_customer` et `ds_invoice` par les noms techniques affichés sur les fiches concernées.

```sql
SELECT customer_id, last_name, email
FROM lake.finedata.ds_customer
ORDER BY customer_id
LIMIT 5
```

```sql
SELECT count(*) AS lignes, sum(amount) AS total
FROM lake.finedata.ds_invoice
```

```sql
SELECT status, count(*) AS lignes
FROM lake.finedata.ds_invoice
WHERE invoice_date >= DATE '2026-10-01'
  AND invoice_date < DATE '2026-11-01'
GROUP BY status
ORDER BY status
```

```sql
SELECT "$path" AS objet_physique
FROM lake.finedata.ds_invoice
LIMIT 1
```

## Résultats à présenter

Small traite 10 002 factures dans chacune des cinq configurations, sur un échauffement et trois répétitions mesurées par configuration. Le total exact est **20 112 771,75**, avec 6 668 factures payées et 3 334 en attente. Le filtre sur le 1ᵉʳ octobre 2026 retient 57 lignes.

- CSV brut occupe 1 056 659 octets. Son dérivé ajoute 333 937 octets. La conversion locale a pris 78,7 ms en médiane, la publication hors dérivation 737,5 ms et la publication complète 888,2 ms.
- Parquet Snappy sans partition ramène le fichier de 962 890 à 345 168 octets face au Parquet sans compression, soit **64,2 %** de réduction.
- Le partitionnement réduit la lecture physique du filtre du 1ᵉʳ octobre de 345 168 à 3 172 octets. Sur ce jeu, la durée client médiane passe de 62 à 91 ms et 180 fichiers sont créés. Ces mesures dépendent du volume et des caches locaux.
- Sur Snappy sans partition, le passage de 1 000 à 5 000 lignes par checkpoint donne la même taille de fichier. Les durées d’ingestion médianes observées sont 207 et 241 ms sur trois répétitions. [Qualification P5](../infrastructure/p5-qualification.md)

## Justification des choix

Spring Boot et Spring Batch réutilisent le connecteur JDBC et les writers dans une file persistée. La protection est appliquée pendant le flux. RustFS reçoit des objets immuables et vérifiés via l’API S3. Hive enregistre les tables et partitions. Trino lit le Parquet typé et restitue les DECIMAL sans passage par un flottant. Angular ne connaît que l’API locale. La campagne réutilise toute cette chaîne et conserve ses mesures brutes dans PostgreSQL.

Le contrat CSV FineData distingue NULL, chaîne vide et marqueur NULL littéral, et accepte des champs multilignes. La lecture native Trino de ce contrat présente des pertes démontrées en P4. La mesure de stockage du CSV original est disponible et la mesure SQL porte sur le Parquet dérivé identifié par son chemin. [Qualification CSV](../benchmarks/csv-qualification.md)

## Dépannage rapide

- Si l’interface manque, vérifier `docker compose --env-file local-data/p3.env --profile demo --profile analytics ps` et la santé de `app-api`, `app-ui`, `postgres`, `rustfs`, `hive-metastore` et `trino`. Consulter les logs du seul service indisponible.
- Si la campagne n’apparaît pas, vérifier le nom du projet Compose, le fichier d’environnement et le volume PostgreSQL utilisé. Ouvrir la page Benchmarks et sélectionner une campagne terminée.
- Si une publication est en échec, vérifier la fiche du job, l’état de Trino et la disponibilité de RustFS. Conserver la campagne et ses résultats partiels pour le diagnostic.
- Si le temps manque, présenter la campagne Small persistée et les captures du rapport. L’exécution fraîche prend plusieurs minutes et demande une pile au repos.
- Présenter les résultats SQL CSV sous le libellé **CSV → Parquet dérivé**. La lecture SQL CSV native est indisponible.
- La qualification couvre Small et Medium sur la pile locale existante. L’installation sur une base neuve, le profil Large et le cache froid restent non qualifiés. Le RBAC applicatif reste à implémenter. [Limites P5](../infrastructure/p5-qualification.md#limites)

## Extension Iceberg en trois minutes

Si la pile a été démarrée avec [le fichier Compose P6](../infrastructure/p6-local.md#activer-iceberg), ouvrir [Invoice dans le catalogue Iceberg](http://127.0.0.1:4200/catalog/iceberg/d86698ba-12cd-36a0-b8b0-7f198ad1f02e). Les campagnes Small et Medium restent disponibles dans Benchmarks.

1. Montrer la distinction entre **Apache Iceberg v2** et **Parquet**. La table contient 360 lignes, suit `month(invoice_date)` et utilise un bucket dédié.
2. Ouvrir **Snapshots**. Le snapshot initial `5516828541592109281` contient 180 lignes. Le snapshot courant `3836895655336592758` ajoute 180 lignes. Choisir l’aperçu historique et la comparaison. Les sommes de référence sont 17 205,30 et 47 046,60, vérifiées contre SQL Server.
3. Ouvrir **Schema** pour montrer la colonne nullable `qualification_note`. Montrer ensuite [Customer](http://127.0.0.1:4200/catalog/iceberg/29d99f1b-3bc8-3410-8280-2fc4c98ee656) et les politiques de masquage. Un append ajoute un lot Parquet explicite. Les tables et snapshots de démonstration existent déjà.

Pour montrer le Time Travel, comparer les snapshots dans le catalogue puis ouvrir SQL Explorer et exécuter la requête Invoice avec `FOR VERSION AS OF` ou `FOR TIMESTAMP AS OF`. SQL Explorer reste en lecture seule. Le [rapport P6](../infrastructure/p6-qualification.md#time-travel-et-intégrité) donne les requêtes et les résultats attendus.
