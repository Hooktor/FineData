# Architecture cible — contrat de conception

```mermaid
flowchart TD
 U[Angular / Impeccable] --> A[Spring Boot API]
 A --> P[(PostgreSQL technique)]
 A --> J[Orchestrateur / Spring Batch]
 A --> C[Connecteurs JDBC]
 C --> DB[(SQL Server / PostgreSQL / MySQL)]
 DB --> J
 J --> W[Mapper typé / Writer Parquet ou CSV]
 W --> S[(RustFS via S3)]
 J --> I[Contrôles intégrité]
 I --> M[Publication / Catalogue]
 M --> H[Hive Metastore]
 A --> T[Trino]
 T --> H
 T --> S
 DB -. extension CDC .-> D[Debezium / Kafka Connect]
 D --> K[Kafka]
 K --> E[Consommateur CDC]
 E -.-> S
```

## Modules backend (proposition)
`source`, `connector`, `job`, `ingestion`, `storage`, `integrity`, `catalog`, `query`, `benchmark`, `monitoring`, `common` ; `streaming` en extension. Chaque module expose ses contrats, ne traverse pas les repositories d'un autre. API et workers partagent les services métier ; un exécuteur borné et une file persistée suffisent initialement. PostgreSQL contient sources (secrets chiffrés/référencés), tests, jobs, runs, datasets, versions, manifestes, mesures ; utiliser une base/schéma et un utilisateur distincts pour Hive Metastore et métadonnées Batch. Flyway pour tables applicatives, procédure d'initialisation propre pour les autres composants.

## Ingestion
1. Valider source, schéma, table et colonnes contre métadonnées JDBC ; projection explicite ; résolution des noms avec dialecte et quoting. Capturer une stratégie de cohérence source (snapshot/jeu figé/borne documentée).
2. Enregistrer job et run, réserver travail de façon atomique ; lecture forward-only et réglages driver vérifiés, lots bornés, checkpoints sur clé stable si applicable. Ne pas confondre fetch size, chunk et taille de fichier.
3. Mapper schéma JDBC vers types logiques Parquet/Avro sans inférence par lot. Garder DECIMAL, NULL, Unicode, date/heure, binaire ; traiter types non supportés explicitement. Écrire Parquet directement, sans CSV intermédiaire. CSV pour benchmark, règles de sérialisation explicites.
4. Écrire fichiers uniques, fermer et valider les writers ; SHA-256 et métriques sur fichiers, upload S3, manifestes. Limiter les fichiers ouverts, les retries, la mémoire, le disque temporaire et les uploads concurrents.
5. Vérifier contenu et cohérence ; publier une version immuable uniquement après validation. Enregistrer une table versionnée et partitions via Trino/Hive ; vérifier requêtes réelles ; mettre à jour pointeur dataset en transaction PostgreSQL. Aucun catalogue ne doit pointer vers un préfixe incomplet ; une table versionnée peut exister avant l'activation, la masquer au navigateur via API. Gérer les états intermédiaires et réconciliation après panne. Pas d'atomicité globale S3/Hive/PostgreSQL présumée.
6. Marquer COMPLETED uniquement après vérification ; en cas d'échec isoler les objets non publiés, garder la version antérieure accessible ; cleanup avec politique de rétention et validation.

### Arborescence logique S3
```
s3://finedata-lake/staging/{jobId}/{runId}/...
s3://finedata-lake/curated/{sourceId}/{schemaId}/{tableId}/{versionId}/invoice_year=2026/invoice_month=11/part-{uuid}.parquet
s3://finedata-lake/manifests/{datasetId}/{versionId}.json
```
Possibilité d'écrire directement un préfixe final immuable non enregistré (staging logique), afin d'éviter une copie complète ; ne jamais simuler un rename atomique S3. En cas de copie, vérifier destination avant catalogage. Ne pas placer les manifestes dans le chemin de la table. Partitions à faible cardinalité (date mensuelle proposée), encodage Hive vérifié, gestion des NULL et des noms de colonnes. Les colonnes de partition Hive en fin de DDL ; cohérence avec le schéma physique. Identité complète de la source et de la table.

## Interfaces et sécurité
Angular n'accède qu'à l'API FineData ; identifiants JDBC/S3/Trino côté serveur. Prévisualisations bornées, exécution SQL via compte lecture seule et accès limité aux catalogues autorisés, timeouts, limites de résultats et annulation. Ne pas se fier à une regex SELECT pour garantir lecture seule. Diagnostic JDBC basé sur preuves réelles ; distinction étapes non observables.

## Qualification RustFS
Avant de retenir une version : bucket, put/get/list/delete, multipart, checksums calculés côté client, path-style, persistance, lectures Trino Hive Parquet/CSV, partitions, Iceberg (phase bonus), concurrence et latence. Configurer endpoint S3, region et credentials côté serveur et Trino ; vérifier les options dans les docs de la version sélectionnée. RustFS n'est pas encore qualifié ici. Pas d'affirmation de haute disponibilité avec un seul conteneur local.

## Évolutions
Kafka Connect/Debezium via profil optionnel ; snapshots, offsets, deletes, updates, replay, schémas et publication CDC cohérente ; Iceberg avec commits de snapshots et opérations de merge adaptées, pas append aveugle des mutations. DuckDB Appender typé uniquement derrière une interface de writer et comparé à Parquet direct. Versions et performances à mesurer.
