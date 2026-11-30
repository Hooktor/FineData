# Roadmap

| Phase | Livrable | État et preuve |
|---|---|---|
| P0 | Kit, skills et contrats | Version initiale dans le dépôt |
| P1 | Infrastructure analytique locale | Validée sur Windows x64. S3, Trino/Hive, persistance et restauration séparée. [Qualification P1](infrastructure/p1-qualification.md) |
| P2 | Socle Spring Boot et Angular, gestion des sources et Explorer SQL Server | Validée fonctionnellement et visuellement. [Qualification et captures P2](infrastructure/p2-demo.md#qualification-observée) |
| P3 | Plateforme unifiée, ingestion, protection et suivi | Validée après qualification locale sur les services réels. [Qualification et limites P3](infrastructure/p3-qualification.md) |
| P4 | Catalogue, navigation des datasets et SQL Explorer | Implémentée et qualifiée localement sur Hive, Trino, RustFS et SQL Server. [Qualification et limites P4](infrastructure/p4-qualification.md) |
| Ultérieur | Multisources, benchmarks, qualification multiplateforme et extensions | PostgreSQL et MySQL en source, essais Windows/Linux/macOS et restauration applicative, benchmarks, Iceberg, CDC Kafka/Debezium et DuckDB selon le périmètre validé |

Chaque livraison associe un contrat, des tests ciblés sur les vrais services, des preuves et des limites documentées. L’intégration dans main passe par Pull Request après validation.
