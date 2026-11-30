# FineData P4 — Catalogue et SQL Explorer

Les profils `demo` et `analytics` démarrent la plateforme P4 avec SQL Server, RustFS, Hive et Trino. Sur la machine migrée en P3, utiliser le même projet et les mêmes volumes.

```powershell
docker compose --env-file local-data/p3.env --profile demo --profile analytics up -d --build --wait --wait-timeout 300
```

Pour une installation neuve, préparer les secrets décrits dans le [guide P3](p3-local.md), puis omettre `--env-file local-data/p3.env`. Ouvrir http://127.0.0.1:4200. Le port Trino reste interne.

## Publication

La migration Flyway V4 ajoute une file de publication PostgreSQL et l’historique SQL. La transition d’une ingestion vers `COMPLETED` met son identifiant en file dans la même opération PostgreSQL. Une ingestion P3 déjà terminée peut être ajoutée depuis sa fiche Storage Jobs ou par `POST /api/v1/storage/datasets/{id}/publication`.

Le worker valide le manifeste RustFS à partir du résultat P3, crée une table externe intermédiaire dans `lake.finedata` et vérifie son emplacement, ses types et ses lignes. Il enregistre les partitions détectées en mode ADD, puis renomme la table et vérifie la lecture avec l’identité SQL Explorer. Le statut de publication est conservé séparément et apparaît dans Storage. Une relance utilise le même job, la même table technique et les objets déjà publiés par l’ingestion. Un objet avec le même identifiant mais un autre emplacement ou schéma bloque la reprise.

Trino lit directement le Parquet qualifié à l’URI `s3a://`. Le CSV P3 reste immuable dans RustFS. Le catalogue lit une représentation Parquet typée sous un préfixe distinct. La conversion traite le CSV UTF-8 avec en-têtes, CRLF, guillemets doublés et champs multiligne. Elle préserve le marqueur NULL non entouré de guillemets, la chaîne vide et le même marqueur entouré de guillemets. Les fichiers CSV GZIP sont décompressés lors de la conversion. Les colonnes TIME sans date sont refusées pour le catalogue Hive.

La lecture native Trino du CSV FineData a perdu la distinction entre NULL et son marqueur littéral, et a découpé un champ multiligne. Les requêtes sur un CSV publié en P4 lisent donc le Parquet dérivé. Les mesures de conversion, de publication et de stockage sont séparées dans la [qualification CSV native](../benchmarks/csv-qualification.md).

## Accès SQL

Le backend impose une seule instruction analysée comme SELECT et utilise exclusivement `finedata-explorer` pour les requêtes saisies. Les règles Trino limitent cette identité aux tables publiées du schéma `lake.finedata`. `finedata-publisher` enregistre les tables et les partitions. `p1-qualification` reste réservé au schéma de qualification P1. Les identités SQL sont des comptes techniques logiques sur le réseau Docker local de confiance. Trino ne vérifie pas leur identité par mot de passe ou certificat dans cette installation. L’application reste mono-utilisateur local. [Contrôle d’accès Trino 484](https://trino.io/docs/484/security/file-system-access-control.html)

Le backend exécute jusqu’à deux requêtes SQL simultanées. L’interface affiche jusqu’à 100 lignes. L’API permet de demander jusqu’à 500 lignes, avec un budget supplémentaire de 128 K unités UTF-16 et 128 colonnes. Le délai d’exécution est de 15 secondes par défaut, réglable de 1 à 30 secondes. Les résultats et les métriques JDBC disponibles sont enregistrés avec l’historique. Les valeurs décimales et les grands entiers transitent comme chaînes JSON. Les extensions syntaxiques Trino non reconnues par le parseur sont refusées.

## Routes P4

| Méthode et route sous `/api/v1` | Usage |
|---|---|
| GET `/storage/datasets` | Liste et filtres de publication |
| GET `/storage/datasets/{id}` | Métadonnées et état de publication |
| GET `/storage/datasets/{id}/{schema,files,partitions,integrity}` | Schéma, objets RustFS, partitions et contrôles |
| POST `/storage/datasets/{id}/publication` | Soumettre une ingestion terminée ou relancer une publication |
| GET `/catalogs`, `/catalogs/{catalog}/schemas`, `/catalogs/{catalog}/{schema}/tables` | Arborescence autorisée |
| GET `/catalogs/{catalog}/{schema}/{table}` | Description de la table publiée |
| POST `/queries` | Exécuter une requête de lecture |
| GET `/queries`, `/queries/{id}`, `/queries/{id}/results` | Historique, état et résultat |

Storage consulte les objets inventoriés dans le manifeste d’un dataset publié. Il lit leur taille et date de modification dans RustFS. L’API filtre les préfixes de partition et ne reçoit ni URI S3 arbitraire ni identifiants S3.

Les états intermédiaires sont repris au démarrage de l’API mono-instance. Une panne pendant la conversion CSV peut laisser des objets dérivés dans un préfixe de tentative jamais publié. Les sources CSV, manifestes et fichiers Parquet d’ingestion sont préservés. L’historique SQL et ses résultats sont conservés localement dans PostgreSQL.
