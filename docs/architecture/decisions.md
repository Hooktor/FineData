# Registre des décisions (ADR léger)

| ID | Décision | État |
|---|---|---|
| ADR-01 | Angular + Impeccable ; Spring Boot Java 21 / Maven | Retenu |
| ADR-02 | Installation Docker Compose locale, pas de CD/cloud/K8s | Retenu |
| ADR-03 | JDBC / Spring Batch et monolithe modulaire, concurrence bornée | Proposition de référence |
| ADR-04 | RustFS via AWS SDK Java v2, S3 générique | Candidat à qualifier |
| ADR-05 | Hive Metastore + Trino, PostgreSQL technique | Proposition de référence |
| ADR-06 | Parquet direct typé, versions immuables et contrôles intégrité | Proposition de référence |
| ADR-07 | Kafka Connect/Debezium et Iceberg en extension | Proposition de référence |
| ADR-08 | API versionnée /api/v1, OpenAPI first | Contrat initial à valider |
| ADR-09 | DuckDB Appender en benchmark alternatif uniquement | Option |
| ADR-10 | Versions Spring Boot, Angular, Node, images Docker | À qualifier et épingler |

Pour toute évolution : contexte, alternatives, décision, justification, conséquences, tests, statut/date. Ne pas déclarer un candidat validé sans preuve. Les skills Spring Boot tiers peuvent viser des versions différentes ; contrôler la compatibilité avant de choisir la version. L'environnement utilisateur est Java 21, Maven 3.10.2, Node 26.13.1, npm 11.20.0, Docker Engine 29.9.2 ; compatibilité Angular/Node à confirmer sur la matrice officielle lors de l'initialisation.
