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
La phase P1 qualifie RustFS 1.0.7 avec le SDK AWS Java v2 et la lecture Trino/Hive d’une table externe Parquet partitionnée et d’une table externe CSV, sur Windows x64 avec Docker Desktop. Les essais couvrent les opérations objet, le multipart, les checksums, deux écritures concurrentes et la restauration. Les emplacements catalogués utilisent `s3a://` pour que Hive puisse les résoudre. Iceberg et les benchmarks de performance restent dans leurs phases dédiées. [Résultats P1](../infrastructure/p1-qualification.md)

## Benchmarks P5

Le module `benchmarks` utilise les façades d’ingestion et de catalogue. PostgreSQL conserve les configurations immuables, les états, les exécutions et leurs mesures brutes. Un index partiel limite la file à une campagne active. Le scheduler dédié exécute les scénarios séquentiellement. Spring Batch lit SQL Server et produit les objets RustFS par les mêmes chemins que Storage Jobs. Hive et Trino publient et interrogent les versions issues des répétitions. Après interruption de l’application, PostgreSQL conserve les résultats partiels et la campagne est marquée en échec.

Le résultat distingue le Parquet écrit directement du Parquet dérivé d’un CSV. Chaque répétition vérifie le chemin physique, le schéma et les invariants de protection. Les résultats contrôlés ne retiennent que les paires variant sur un paramètre. Le tableau de bord Angular lit des compteurs PostgreSQL et la comparaison repose sur les médianes des répétitions terminées. [Protocole](../benchmarks/protocol.md)

## Iceberg P6

Le fichier Compose additionnel expose un deuxième catalogue dans le Trino existant. Hive Metastore partage son stockage de métadonnées PostgreSQL avec le catalogue précédent. Le format de table Iceberg v2 contient ses Parquet et ses manifestes dans un bucket RustFS dédié. Le format de table Hive External reste disponible.

L’assistant lance le pipeline Spring Batch existant. Le worker Iceberg lit un lot Parquet vérifié depuis Hive et le copie par CTAS ou INSERT avec une identité d’écriture dédiée. PostgreSQL enregistre l’intention et le snapshot parent avant la mutation. Le nouveau snapshot est comparé au multiensemble attendu avant de confirmer l’opération. Le worker réconcilie un résultat incertain par lecture du snapshot et conserve le verrou de mutation tant que le résultat demeure incertain. Les opérations sont séquentielles. SQL Explorer conserve une identité de lecture seule.

Iceberg calcule les partitions à partir de ses transformations et conserve les snapshots. La publication n’utilise aucune valeur originale des colonnes protégées. Les horodatages qui perdraient des décimales en Iceberg v2 sont refusés. Pour les commandes et les limites, voir le [guide P6](../infrastructure/p6-local.md).

## Évolutions
Kafka Connect/Debezium via profil optionnel ; snapshots, offsets, deletes, updates, replay, schémas et publication CDC cohérente ; Iceberg avec commits de snapshots et opérations de merge adaptées, pas append aveugle des mutations. DuckDB Appender typé uniquement derrière une interface de writer et comparé à Parquet direct. Versions et performances à mesurer.
