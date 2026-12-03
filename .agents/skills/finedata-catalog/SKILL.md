---
name: finedata-catalog
description: "Cataloguer les datasets FineData dans Hive Metastore et Trino, gérer SQL Explorer, partitions et extension Apache Iceberg."
---


# Catalogue et SQL
Lire `docs/architecture/architecture.md`, `docs/architecture/security.md`, `docs/api/openapi.yaml` (catalogs/queries).

- Un fichier S3 n'est pas une table. Déclarer schéma, colonnes, format, emplacement de version immuable et partitions avec connecteur Hive Trino ; vérifier la syntaxe de la version choisie. Utiliser `sync_partition_metadata` si applicable et prouver la découverte ; partition columns en fin de DDL. Vérifier SQL réel (COUNT, agrégats, types, filtre), puis activation.
- Utiliser noms techniques générés et identifiants validés/quotés, pas de concaténation de texte utilisateur. Compte catalogue séparé du compte de lecture SQL. Exposer uniquement versions actives via API ; réconciliation si panne entre DDL et transaction PostgreSQL. Pas de promesse de transaction globale.
- SQL Explorer en lecture seule avec contrôle d'accès Trino, catalogues autorisés, timeout, limites des résultats et concurrence, annulation réelle. Ne pas utiliser regex seule comme protection ; pas de fuite de credentials. Résultats typés (DECIMAL/BIGINT exacts en chaînes JSON si nécessaire) et bornés.
- Iceberg en extension : choisir catalogue compatible et version, commits de snapshots atomiques selon garanties catalogue, gestion des deletes/merge, schema evolution compatible et time travel. Tester lecture et écriture sur RustFS ; pas de métadonnées Iceberg inventées. Ne jamais enregistrer des Parquet arbitraires comme table Iceberg sans opération supportée.

Acceptation : Trino lit chaque format supporté, partitions correctes, version précédente préservée lors d'échec, requêtes interdites rejetées par droits réels, résultat et métriques vrais.

## Iceberg FineData

Conserver le catalogue Hive pour le staging Parquet vérifié. Le catalogue Trino Iceberg distinct utilise Hive Metastore et le bucket Iceberg dédié. Utiliser les vrais snapshots et le Time Travel natif. Conserver les identifiants BIGINT sous forme de chaînes JSON. SQL Explorer conserve son identité de lecture, et les écritures passent uniquement par des opérations métier bornées.
