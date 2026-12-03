# Registre des décisions (ADR léger)

| ID | Décision | État |
|---|---|---|
| ADR-01 | Angular + Impeccable ; Spring Boot Java 21 / Maven | Retenu |
| ADR-02 | Installation Docker Compose locale, pas de CD/cloud/K8s | Retenu |
| ADR-03 | JDBC / Spring Batch et monolithe modulaire, concurrence bornée | Livré en P3 pour SQL Server et une instance d’API |
| ADR-04 | RustFS via AWS SDK Java v2, S3 générique | Qualifié en P1 pour les opérations testées |
| ADR-05 | Hive Metastore + Trino, PostgreSQL technique | Qualifié en P1 pour le catalogue et sa restauration |
| ADR-06 | Parquet direct typé, versions immuables et contrôles intégrité | Qualifié en P3 sur les données de démonstration |
| ADR-07 | Kafka Connect/Debezium et Iceberg en extension | Proposition de référence |
| ADR-08 | API versionnée /api/v1, OpenAPI first | Contrat initial à valider |
| ADR-09 | DuckDB Appender en benchmark alternatif uniquement | Option |
| ADR-10 | Versions Spring Boot, Angular, Node, images Docker | Images P1 épinglées après essais. Versions applicatives à qualifier en P2 |
| ADR-11 | Hive Metastore résout localement les emplacements externes par S3A, Trino utilise son client S3 natif | Retenu pour P1 |
| ADR-12 | Socle P2 Java 21, Spring Boot 4.2.0, Spring Modulith 2.2.0, springdoc 3.2.1 et Angular 22.3.0 | Compilé et vérifié en local |
| ADR-13 | PostgreSQL partagé entre les bases FineData et Hive, avec rôles dédiés | Migration et redémarrage qualifiés en P3 |
| ADR-14 | Publication des ingestions après contrôles S3 et succès Batch | Qualifié en P3. Catalogue des datasets prévu en P4 |
| ADR-15 | Enregistrer les états de publication dans PostgreSQL et créer les tables via Trino JDBC | Qualifié en P4 sur Hive Metastore et RustFS |
| ADR-16 | Publier une représentation Parquet typée pour les exports CSV stricts P3 | Qualifié en P4. Les fichiers CSV d’origine sont conservés |
| ADR-17 | Valider les requêtes par analyse syntaxique JSqlParser et séparer publication et lecture dans les règles Trino | Qualifié en local. Identités techniques sur réseau Docker de confiance |
| ADR-18 | Catalogue Iceberg Trino avec Hive Metastore existant, stockage Parquet v2 dédié et staging Hive vérifié | Extension P6 optionnelle. Écritures dédiées et reçus PostgreSQL pour réconcilier les commits incertains. |
| ADR-19 | Un pipeline JDBC Batch commun et un adaptateur par moteur | P7. Le pilote fournit les métadonnées, l’adaptateur normalise les types et le pipeline existant applique le masquage et publie les fichiers. PostgreSQL 17 et MySQL 8.4 utilisent des profils de démonstration optionnels et chacun un volume source dédié. [Types et profils](../infrastructure/p7-local.md) |

P3 conserve les volumes PostgreSQL et RustFS de P1. Un dump transactionnel transfère les données applicatives P2 avec leur clé de chiffrement existante. Spring Batch 6.1.0 conserve ses exécutions dans PostgreSQL. L’API publie un résultat uniquement après vérification des tailles et empreintes et après succès de Spring Batch. Les fichiers d’une exécution occupent un préfixe unique et sont associés à un manifeste. La lecture analytique du catalogue P1 a été vérifiée après la migration. Les profils, les limites et les preuves sont décrits dans les [guides P3](../infrastructure/p3-local.md) et le [rapport de qualification](../infrastructure/p3-qualification.md).

P2 utilise le contrat OpenAPI du dépôt, exposé dans Swagger UI avec les routes cibles des phases ultérieures indiquées dans sa description. Les modules Spring séparent connecteurs, gestion des sources et HTTP. Le pilote JDBC Microsoft 13.4.0 utilise des paramètres structurés et une liste d’hôtes et ports autorisés. Le diagnostic associe une preuve en mémoire valable dix minutes aux paramètres exacts du test. Les mots de passe persistés sont chiffrés par AES-GCM avec une clé externe. Le Compose P2 conserve un volume PostgreSQL indépendant du catalogue P1 et fournit un profil SQL Server Developer. Les versions Angular ont été alignées sur les paquets stables disponibles dans le registre npm.

En P1, le DDL Trino vers Hive 4.2.1 a échoué avec une URI `s3://` car le Metastore initialise lui-même le système de fichiers pour cet emplacement. Le catalogue P1 utilise des URI `s3a://` pour les tables externes. Hive charge le connecteur S3A du Hadoop 3.4.1 embarqué et son bundle AWS SDK compatible. Hive rejoint le réseau interne `lake` avec l’identité S3 de lecture. Trino conserve son accès natif à RustFS. Les données sont écrites depuis l’outil de qualification via l’AWS SDK Java v2. Les versions et essais sont consignés dans le [rapport P1](../infrastructure/p1-qualification.md).

Pour toute évolution : contexte, alternatives, décision, justification, conséquences, tests, statut/date. Ne pas déclarer un candidat validé sans preuve. Les skills Spring Boot tiers peuvent viser des versions différentes ; contrôler la compatibilité avant de choisir la version. L'environnement utilisateur est Java 21, Maven 3.10.2, Node 26.13.1, npm 11.20.0, Docker Engine 29.9.2 ; compatibilité Angular/Node à confirmer sur la matrice officielle lors de l'initialisation.
