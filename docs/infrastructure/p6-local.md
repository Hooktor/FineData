# FineData P6 en local

Activez Iceberg avec le fichier Compose additionnel. Réutilisez le projet, le fichier d’environnement et les volumes de FineData. La pile utilise un seul Trino 484, Hive Metastore 4.2.1, RustFS 1.0.7 et PostgreSQL 17.12. Les limites des services de P5 continuent de s’appliquer. Le service d’initialisation RustFS P6 s’arrête dès le provisionnement terminé.

## Activer Iceberg

Créez une valeur aléatoire de 32 octets au format hexadécimal dans `rustfs-iceberg-writer` dans le répertoire de secrets de l’installation. Le chemin par défaut est `local-data/secrets/rustfs-iceberg-writer`. Réutilisez ce fichier au fil des redémarrages. Voici la commande PowerShell pour ajouter le fichier à une installation P5 existante.

```powershell
$p = Join-Path (Get-Location) 'local-data/secrets/rustfs-iceberg-writer'
if (!(Test-Path -LiteralPath $p)) {
  $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
  try {
    $b = New-Object byte[] 32
    $rng.GetBytes($b)
    [IO.File]::WriteAllText($p, [BitConverter]::ToString($b).Replace('-', '').ToLowerInvariant())
  } finally { $rng.Dispose() }
}
docker compose --env-file local-data/p3.env -f compose.yaml -f compose.p6.yaml --profile demo --profile analytics up -d --build --wait --wait-timeout 300
```

Le projet en cours reste accessible sur [FineData](http://127.0.0.1:4200/catalog/iceberg). La commande Compose de P5 sans fichier additionnel démarre le MVP avec Iceberg désactivé.

## Stockage et droits

Le catalogue `iceberg` utilise le connecteur Iceberg de Trino, le Hive Metastore existant et le schéma `finedata_iceberg`. Les tables v2 écrivent des fichiers Parquet ZSTD dans `s3a://finedata-iceberg/tables/it_<id>`. S3 utilise l’endpoint interne RustFS et le mode path-style. Le répertoire des fichiers et des manifestes appartient à Iceberg. Le lot d’entrée reste un dataset Hive Parquet vérifié dans le bucket historique. [Connecteur Trino](https://trino.io/docs/current/connector/iceberg.html)

Le compte SQL `finedata-iceberg` lit les datasets Hive autorisés et écrit dans le seul schéma Iceberg prévu. Le mapping S3 lui attribue le compte `finedata-iceberg-writer`, qui peut écrire uniquement sous `finedata-iceberg/tables/`. Le compte SQL `finedata-explorer` conserve les droits SELECT. Le lecteur S3 a une politique combinée, qui conserve les chemins de lecture du MVP et ajoute le préfixe Iceberg. Le processus Trino reçoit les secrets du lecteur et du writer dédié. Le compte administrateur RustFS sert au provisionnement dans le service d’initialisation et reste absent de Trino. La politique du writer interdit la suppression d’objets. [Mapping S3 Trino](https://trino.io/docs/current/object-storage/file-system-s3.html#security-mapping)

Les opérations de gestion ne passent jamais par le SQL saisi dans SQL Explorer. Le service est mono-utilisateur local. Les rôles SQL sont des identités techniques sur le réseau Docker de confiance. Le RBAC utilisateur et l’authentification de ces identités par mot de passe ou certificat restent indisponibles.

Pour relire un snapshot dans SQL Explorer, ouvrez la table Iceberg depuis le catalogue, puis utilisez son nom technique complet `iceberg.finedata_iceberg.it_…`. Après le nom de la table, ajoutez `FOR VERSION AS OF <id_numérique>` ou `FOR TIMESTAMP AS OF TIMESTAMP '2026-11-30 19:54:52.094 UTC'`. Les exemples reproductibles sur Invoice figurent dans le [rapport P6](p6-qualification.md#time-travel-et-intégrité).

## Opérations et mesures

Spring Batch lit SQL Server, applique les politiques, produit un lot Parquet et vérifie son manifeste. Trino copie les valeurs protégées depuis la table Hive vérifiée dans Iceberg via CTAS ou INSERT. Le contrôle bidirectionnel par `EXCEPT ALL` vérifie le nouveau multiensemble. Un append exige une autre ingestion de la même connexion et un schéma et des protections compatibles. Le lot est choisi explicitement dans le catalogue des publications. Une extraction incrémentale par watermark ou par CDC reste hors du parcours.

PostgreSQL conserve l’identifiant de l’opération, le lot, le snapshot parent et l’intention avant écriture. Une clé identique renvoie la même opération. Le même lot est refusé sous une autre clé pour la même table. Après un résultat incertain, la réconciliation vérifie le snapshot réellement commité. Tant qu’aucune preuve suffisante n’est disponible, l’état reste `UNCERTAIN` et la table reste verrouillée pour les mutations suivantes.

Les mesures séparent la durée du staging Spring Batch, le temps JDBC de l’écriture Iceberg et la durée des contrôles après commit. Trino exécute copie et commit dans la même instruction. L’API ne publie pas un temps de commit isolé. Les durées indisponibles restent nulles.

## API et qualification

| Méthode et route sous `/api/v1/iceberg` | Usage |
|---|---|
| GET, POST `/tables` | Lister les tables et créer une table depuis un lot ou une nouvelle ingestion |
| GET `/tables/{id}` | Lire les métadonnées, le schéma protégé, le snapshot courant et les volumes |
| GET `/tables/{id}/partitions`, `/files`, `/snapshots` | Lire les métadonnées Iceberg réelles |
| GET `/tables/{id}/preview?snapshot=…` ou `?at=…` | Prévisualiser une version historique |
| GET `/tables/{id}/compare?from=…&to=…` | Compter et comparer deux versions |
| POST `/tables/{id}/append` et `/columns` | Ajouter un lot distinct ou une colonne nullable |
| GET `/operations/{id}` | Consulter l’état durable de l’écriture |

Les requêtes POST exigent `Idempotency-Key`. Les identifiants de snapshot sont des chaînes JSON décimales afin de conserver les 64 bits.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File infra/qualification/Invoke-P6Lakehouse.ps1
```

Si Docker ne figure pas sur le PATH, passez son chemin avec `-Docker`. Sur la machine de soutenance, ajoutez `-VerifyExistingBenchmarks` pour contrôler les identifiants persistés de Small et Medium. Les sorties brutes de qualification restent dans `local-data/p6`.
