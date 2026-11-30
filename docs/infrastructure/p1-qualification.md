# Qualification de l’infrastructure P1

## Environnement et versions

La cible de qualification est Windows x64 avec des conteneurs Linux AMD64. Docker Desktop 4.97.0, Engine 29.9.2 et Compose 5.6.1 utilisent le contexte `desktop-linux`. Le moteur retourne 16 CPU et 7 994 220 544 octets de mémoire, soit 7,44 Gio.

| Composant | Version utilisée |
|---|---|
| PostgreSQL | 17.12 Bookworm |
| Hive Metastore autonome | 4.2.1, pgJDBC 42.7.15, Temurin 21.0.13.1+2 |
| RustFS | 1.0.7, client d’administration officiel `rc` 0.1.38 |
| Trino | 484, JDBC 484, Temurin 25.0.4+7 fourni par l’image |
| Qualification Java | Temurin 21.0.13.1+2, Maven 3.10.2, AWS SDK 2.59.6 et Parquet Java 1.18.2 |
| Résolution des chemins dans Hive | Hadoop S3A 3.4.1, bundle AWS SDK 2.24.6 indiqué par le POM Hadoop 3.4.1 |

Les cinq images amont sont épinglées par digest dans `compose.yaml` et les Dockerfiles. Le pgJDBC, le bundle AWS S3A et l’archive `rc` sont vérifiés par SHA-256 lors du build.

## Résultats observés

| Contrôle exécuté | Résultat |
|---|---|
| `docker compose config --quiet` et `up -d --build --wait --wait-timeout 300` | Réussis sur le projet neuf `finedata-p1-qualified`. Quatre services sains, deux initialiseurs sortis avec le code 0. |
| Build Maven de l’outil de qualification | Réussi avec Java 21. Les assertions d’intégration sont exécutées par les commandes `smoke` et `verify`. |
| `smoke p1_run1` puis `smoke p1_run2` | Réussis en 16,307 s et 9,301 s. S3, multipart, SHA-256, refus d’accès et d’écrasement, Parquet et CSV lus via Trino, deux partitions, six lignes et somme décimale exacte de 30,00. |
| JVM et mémoire après le second essai | Heaps observés de 512 Mio pour Hive et 2 Gio pour Trino. Relevé ponctuel `docker stats` de 130,6 Mio pour PostgreSQL, 453 Mio pour Hive, 85,88 Mio pour RustFS et 924,2 Mio pour Trino. |
| Réseaux, ports et secrets | Trois réseaux internes, aucune liaison de port hôte. Le port console RustFS 9001 refuse la connexion depuis le conteneur. Aucune valeur de secret n’a été retrouvée dans la configuration Compose rendue ou les journaux contrôlés. Les plafonds de mémoire et de CPU ont été vérifiés via `docker inspect`. |
| Recréation des conteneurs | `up --force-recreate --wait` suivi de `verify p1_run1` et `verify p1_run2` réussis. La lecture et les SHA-256 sont vérifiés sans republier les fichiers. |
| Sauvegarde | Dix objets inventoriés et sauvegardés avec SHA-256. Catalogue extrait avec `pg_dump -Fc`. SHA-256 du dump `8ad1843057990f5bfb514ba66d48e74fabf40f3d6cf6f8bf129682c78b1521bd`. |
| Restauration indépendante | `pg_restore` réussi dans `finedata-p1-restore`, avec des volumes et des identifiants neufs. Les dix objets restaurés ont les clés et SHA-256 attendus. Les deux vérifications SQL après restauration ont réussi en 11,655 s et 6,789 s. |
| Événements OOM | Aucun observé dans les projets source et cible. Les deux volumes source ont été conservés. |

## Écarts rencontrés pendant les essais

- À l’initialisation, Hive 4.2.1 exprime l’absence de schéma PostgreSQL par l’erreur sur la relation `VERSION`. Le lanceur utilise ce cas pour initialiser le schéma, puis appelle `schematool -validate` et le binaire autonome `start-metastore`.
- L’essai S3 avec le SDK a réussi avant que le DDL externe remonte `UnsupportedFileSystemException` pour `s3://`. Le test utilise désormais `s3a://` pour les emplacements catalogués. Hive utilise l’identité S3 de lecture sur le réseau `lake`, tandis que Trino accède toujours à RustFS avec son client natif.

## Périmètre

La procédure, les commandes et l’ordre de restauration figurent dans le [guide local](local.md). Les essais utilisent des données de test déterministes et les services réels. Ils portent sur Windows x64 et le Docker Desktop indiqué. Linux natif, macOS et ARM ne sont pas qualifiés. Les temps d’essai décrivent ce poste et ce jeu de données. La sauvegarde couvre le catalogue et les objets P1, avec reprovisionnement des identités RustFS à partir des secrets locaux.
