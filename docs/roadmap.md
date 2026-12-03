# Roadmap

| Phase | Livrable | État et preuve |
|---|---|---|
| P0 | Kit, skills et contrats | Version initiale dans le dépôt |
| P1 | Infrastructure analytique locale | Validée sur Windows x64. S3, Trino/Hive, persistance et restauration séparée. [Qualification P1](infrastructure/p1-qualification.md) |
| P2 | Socle Spring Boot et Angular, gestion des sources et Explorer SQL Server | Validée fonctionnellement et visuellement. [Qualification et captures P2](infrastructure/p2-demo.md#qualification-observée) |
| P3 | Plateforme unifiée, ingestion, protection et suivi | Validée après qualification locale sur les services réels. [Qualification et limites P3](infrastructure/p3-qualification.md) |
| P4 | Catalogue, navigation des datasets et SQL Explorer | Implémentée et qualifiée localement sur Hive, Trino, RustFS et SQL Server. [Qualification et limites P4](infrastructure/p4-qualification.md) |
| P5 | Moteur de benchmark, tableau de bord et qualification MVP | Validée. Small et Medium qualifiés sur la pile locale existante. [Limites connues](infrastructure/p5-qualification.md#limites). [Mesures et preuves P5](infrastructure/p5-qualification.md) · [Soutenance](demo/soutenance.md) |
| P6 | Catalogue Apache Iceberg v2 et Time Travel | Qualifiée sur la pile locale existante. Création, append idempotent, snapshots, Time Travel depuis le catalogue et SQL Explorer, évolution nullable et reprise après redémarrage. [Installation et API](infrastructure/p6-local.md) · [Qualification et limites](infrastructure/p6-qualification.md) |
| P7 | Connecteurs PostgreSQL et MySQL dans le pipeline JDBC | Terminée et validée sur la pile locale existante. Ingestions protégées, Hive et Iceberg, benchmarks ciblés sur les deux moteurs et non-régression SQL Server. [Profils et matrice de types](infrastructure/p7-local.md) · [Qualification et captures](infrastructure/p7-qualification.md) |
| Ultérieur | Qualification multiplateforme et extensions | Essais Windows/Linux/macOS et restauration applicative, CDC Kafka/Debezium et DuckDB selon le périmètre validé |

Chaque livraison associe un contrat, des tests ciblés sur les vrais services, des preuves et des limites documentées. L’intégration dans main passe par Pull Request après validation.
