---
name: finedata-storage
description: "Gérer RustFS compatible S3 via AWS SDK Java v2, formats Parquet/CSV, partitionnement, fichiers et versions immuables."
---


# Stockage FineData
Lire `docs/architecture/architecture.md`, `docs/testing/strategy.md` et `docs/benchmarks/protocol.md`.

- S3StorageService indépendant du fournisseur ; endpoint/region/path-style/secrets configurables. AWS SDK v2, pas de SDK MinIO. Vérifier opérations réelles RustFS, multipart et compatibilité Trino ; pas de conclusion avant tests.
- Parquet direct : JDBC metadata → schéma explicite Avro/Parquet → writer. Préserver DECIMAL précision/scale, NULL vs vide, Unicode, date, timestamp et timezone documentés, binaire ; refuser types non gérés clairement. Tests round-trip sur cas limites. CSV : convention de null, escape, encodage et types ; prouver lecture Trino équivalente sur périmètre supporté.
- Partitionner avec cardinalité contrôlée, stratégie explicite, noms encodés ; éviter une partition par ID. Date mensuelle comme option ; ne pas transformer silencieusement partition_by demandé. Taille cible fichier indépendante du chunk (128 MiB hypothèse). Limiter writers ouverts ; compaction optionnelle.
- Identifiants source/schema/table/version/run et fichier uniques ; aucun overwrite de fichier précédent ; manifestes hors répertoire des tables. Écrire une version immuable non exposée, contrôler checksum, lignes et octets puis cataloguer. Pas de rename S3 supposé atomique. Abandonner uploads multipart incomplets, cleanup borné et sûr.
- Ne pas confondre ETag multipart et SHA-256 ; calculer hash sur octets et vérifier selon protocole. Pas de secrets dans URL/log. Aucun delete de dataset actif sans procédure et autorisation utilisateur.

Acceptation : put/get/list/delete, multipart, persistance, fichier lisible, partitions sur lots multiples, échec et récupération, aucun écrasement, test Trino. DuckDB Appender optionnel uniquement derrière contrat writer et comparé sur données typées.

## Tables Iceberg v2 FineData

Les tables Iceberg v2 possèdent leurs données Parquet et métadonnées dans le bucket `finedata-iceberg`. Le writer Trino est limité au préfixe `tables/` et ne reçoit aucun droit de suppression S3. Les partitions sont des transformations Iceberg. Interdire les colonnes protégées comme clés de partition et contrôler la précision temporelle avant écriture.
