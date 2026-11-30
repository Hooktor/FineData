# FineData — instructions permanentes

## Mission
Construire une application locale d'intégration de données relationnelles, de stockage objet et d'analyse SQL. Dépôt cible : https://github.com/Hooktor/FineData.git. Respecter `docs/requirements/scope.md`, `docs/architecture/architecture.md` et `docs/api/openapi.yaml` (contrat initial à valider). Ne pas confondre cible et fonctionnalités réellement livrées.

## Décisions et limites
- Java 21, Maven Wrapper, Spring Boot, Angular + Impeccable, JDBC, Spring Batch, Parquet direct typé, AWS SDK Java v2, RustFS (candidat à qualifier), Hive Metastore, Trino, PostgreSQL technique, Docker Compose local. Pas de Kubernetes, cloud ni CD.
- SQL Server obligatoire ; PostgreSQL et MySQL extensions multisources prioritaires. Kafka Connect/Debezium, Iceberg, DuckDB alternatif : extensions, pas de prérequis du MVP. Versions compatibles épinglées après qualification, pas de `latest`.
- Monolithe modulaire ; API réactive aux utilisateurs, exécution des jobs hors threads HTTP avec concurrence bornée. Workers séparés seulement si justifiés.
- Ne jamais présenter un mock, un statut prédéfini ou une mesure fictive comme réel. Aucune perte de précision, aucun écrasement d'objet, aucun secret dans Git ou logs. Ne pas copier FinLake : licence de réutilisation non confirmée.

## Méthode de travail
1. Lire le cahier des charges et le minimum de références/skills pertinents. Inspecter l'état Git et les fichiers existants ; préserver les modifications utilisateur.
2. Définir une petite tranche fonctionnelle, ses critères d'acceptation et les éventuels impacts de contrat. Si changement d'architecture ou de périmètre, le documenter dans `docs/architecture/decisions.md` et demander validation avant de l'imposer.
3. Contract-first pour les API ; aligner OpenAPI, DTO Java et client Angular ; erreurs RFC 9457. Ne pas inventer d'API externe ni de compatibilité.
4. Implémenter, écrire et exécuter les tests ciblés ; lancer les suites pertinentes et qualifier les intégrations réelles avant de déclarer la tranche terminée. Ne pas modifier/supprimer des tests pour masquer un défaut.
5. Documenter fichiers modifiés, commandes exécutées, résultats et limites ; distinguer non exécuté, réussi et échoué. Mettre à jour la roadmap avec des preuves.
6. Aucun commit/push, publication, suppression de données, migration destructive ou installation globale sans autorisation. Ne pas utiliser `docker compose down -v` comme dépannage par défaut.

## Règles Git

- Utiliser une branche `feature/*` par fonctionnalité.
- Effectuer les commits selon Conventional Commits.
- Exécuter les tests pertinents avant toute livraison et consigner leurs résultats.
- Fusionner dans `main` uniquement via une Pull Request après validation.
- Aucun push direct sur `main` et aucun force push.

## Routage des skills (à charger selon la tâche, pas tous)
| Tâche | Skills |
|---|---|
| Conception | finedata-core, layered-architecture, spring-modulith |
| API | openapi-first, rest-api-conventions, problem-details-rfc9457, api-versioning |
| Sources | finedata-connectors, configuration-properties, spring-security-review |
| Ingestion | finedata-ingestion, spring-batch, async-execution, idempotency-patterns, resilience-retry |
| CDC | finedata-ingestion, event-driven-messaging |
| Stockage | finedata-storage, finedata-integrity |
| Catalogue/SQL | finedata-catalog, finedata-integrity |
| Frontend | finedata-frontend, impeccable |
| Persistance | spring-data-jpa, transactional-patterns, flyway-migrations |
| Tests | testing-pyramid, finedata-integrity |
| Mesures | finedata-benchmark, production-observability |
| Local | finedata-infrastructure, configuration-properties |

Les skills tiers sont déjà installés par l'utilisateur ; vérifier leur contenu, licence, provenance et compatibilité avec la version Spring choisie. Ne pas exécuter automatiquement de scripts tiers non examinés. Les instructions projet priment sur les recommandations génériques.
