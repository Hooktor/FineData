# Qualification Iceberg P6

Essais sur la pile Docker locale existante le 30 novembre 2026. Trino 484, Hive Metastore 4.2.1, RustFS 1.0.7, PostgreSQL 17.12 et SQL Server 2022-CU28. Le même projet Compose conserve les volumes P0–P5. Le catalogue `iceberg` est distinct de `lake`. [Configuration P6](p6-local.md)

## Tables et snapshots observés

Le jeu dédié `FineDataIcebergDemo` contient 120 clients, 360 factures et 240 paiements. Chaque scénario utilise deux lots disjoints, par exemple `InvoiceInitial` et `InvoiceAppend`. Un append réutilise le pipeline P3 pour un lot explicite. Le périmètre testé ne comprend pas de chargement incrémental.

| Table | Lignes initiales → courantes | Snapshot initial | Snapshot courant | Fichiers Parquet et taille |
|---|---:|---|---|---:|
| [Invoice](http://127.0.0.1:4200/catalog/iceberg/d86698ba-12cd-36a0-b8b0-7f198ad1f02e) | 180 → 360 | `5516828541592109281` | `3836895655336592758` | 5 · 6 929 octets |
| [Customer](http://127.0.0.1:4200/catalog/iceberg/29d99f1b-3bc8-3410-8280-2fc4c98ee656) | 60 → 120 | `7442611014808189332` | `4652087394378989190` | 2 · 7 427 octets |

Invoice applique la transformation native `month(invoice_date)`. Customer reste sans partition. Les fichiers de données sont Parquet ZSTD, le format de table est Iceberg v2 et les snapshots ont été lus dans `$snapshots`. Le DDL observé confirme `format_version = 2`, `gc_enabled = false` et l’emplacement dédié. Le parent du second snapshot est le premier. Un rejeu avec la même clé et la même demande renvoie la même opération et le même snapshot. Le même lot soumis avec une autre clé est refusé en HTTP 409.

La transformation identité a également été qualifiée sur `status`. La table dédiée `b3f52741-af5c-3727-abdf-43cdd3edae5d` couvre 180 lignes dans deux partitions, snapshot `1326151891866164564`. Une sonde séparée a confirmé l’écriture et la lecture avec la transformation jour.

## Time Travel et intégrité

Exécuter les requêtes suivantes une par une dans SQL Explorer. Le catalogue FineData permet aussi l’aperçu par snapshot ou date et la comparaison de deux versions.

```sql
SELECT count(*), sum(amount)
FROM iceberg.finedata_iceberg.it_d86698ba12cd36a0b8b07f198ad1f02e
FOR VERSION AS OF 5516828541592109281
```

```sql
SELECT count(*), sum(amount)
FROM iceberg.finedata_iceberg.it_d86698ba12cd36a0b8b07f198ad1f02e
FOR TIMESTAMP AS OF TIMESTAMP '2026-11-30 19:54:52.094 UTC'
```

```sql
SELECT count(*), sum(amount)
FROM iceberg.finedata_iceberg.it_d86698ba12cd36a0b8b07f198ad1f02e
```

Les valeurs obtenues sont **180 et 17 205,30** pour la version historique, puis **360 et 47 046,60** pour la version courante. Les deux sommes DECIMAL concordent avec les agrégats SQL Server calculés séparément. La comparaison de snapshots restitue **+180** lignes pour Invoice et **+60** pour Customer. L’aperçu par date résout le snapshot réellement actif à l’instant demandé.

Les contrôles `EXCEPT ALL` dans les deux sens confirment l’égalité des multiensembles attendus. Les scans de Customer actuel et historique ont renvoyé zéro violation pour le masquage total de `last_name` et le HMAC de `email`. L’ajout de `qualification_note VARCHAR` conserve les deux volumes, les snapshots et la lisibilité des données. Les lignes existantes ont toutes NULL dans cette nouvelle colonne.

### Qualification ciblée de SQL Explorer le 3 décembre 2026

- Le scénario Edge `SQL Explorer lit le snapshot historique Invoice par version et par date` a vérifié les trois requêtes ci-dessus sur Trino 484. La lecture par identifiant et celle par horodatage UTC ont chacune retrouvé 180 lignes et la somme exacte `17205.30`. L’état courant a fourni 360 lignes et `47046.60`.
- L’API a refusé en HTTP 422 `READ_ONLY_SQL` le `CREATE TABLE AS SELECT`, l’`INSERT … SELECT` et le lot `SELECT …; DROP TABLE` contenant un Time Travel. JSqlParser valide une seule instruction SELECT après adaptation de la clause temporelle. Trino exécute le SQL d’origine avec l’identité `finedata-explorer`.
- Trino a refusé les lectures sur `lake.p1.invoice_p1_run2` et `system.runtime.nodes` depuis l’API SQL Explorer. Un INSERT direct à zéro ligne sur Invoice a également été refusé sous ce rôle.
- Le build Maven a réussi 43 tests et le scénario Playwright ciblé a réussi. Les empreintes SHA-256 des deux exports P5, Small et Medium, correspondent aux fichiers de qualification existants.

## Mesures

Ces mesures sont celles d’une exécution de qualification et couvrent les vrais services. Le staging correspond au temps du job Spring Batch. Le chronomètre JDBC mesure ensemble la copie et le commit Iceberg. Les contrôles sont mesurés séparément.

| Table et opération | Staging (ms) | Écriture et commit (ms) | Vérification (ms) |
|---|---:|---:|---:|
| Invoice, création | 401 | 962 | 3 675 |
| Invoice, append | 240 | 1 170 | 1 670 |
| Customer, création | 357 | 900 | 1 088 |
| Customer, append | 161 | 659 | 1 296 |

Le pic agrégé échantillonné des sept services est de **3,37 Gio** sur 14 relevés Docker. Les pics par conteneur sont de 1 308 Mio pour Trino, 487 Mio pour Hive Metastore, 267 Mio pour RustFS, 139 Mio pour PostgreSQL et 431 Mio pour l’API. Aucun des sept conteneurs ne déclarait d’OOM pendant la qualification. La somme échantillonnée exclut la VM et le moteur Docker.

## Redémarrage, accès et non-régression

- PostgreSQL, RustFS, Hive Metastore, Trino et l’API ont été redémarrés. Les snapshots et les comptages des deux tables sont restés identiques. Les exports Small et Medium de P5 après redémarrage ont les mêmes empreintes SHA-256 que les exports qualifiés.
- Après un commit réel, seul le reçu PostgreSQL de l’append de test a été remis à l’état interruption. Au redémarrage, le worker a vérifié le parent et les lignes du snapshot par lecture. Invoice a toujours exactement deux snapshots et 360 lignes.
- Une tentative d’INSERT sous l’identité Trino de lecture a reçu un refus du moteur. Le writer RustFS a subi un refus d’écriture hors du bucket Iceberg et un refus d’opération administrateur.
- Les bornes basse et haute des deux fichiers Customer, relues depuis `$files`, contiennent le masque attendu pour `last_name` et uniquement des valeurs hexadécimales HMAC pour `email`. Le scan courant et historique a décodé les fichiers via Trino et retrouvé zéro violation des politiques.
- `docker compose config --quiet` a réussi avec et sans le fichier P6. Maven Wrapper a réussi 26 tests. Le build Angular utilise les dépendances déjà épinglées.

## Playwright et captures

Sept scénarios ont passé sur l’installation locale, dont deux Iceberg et cinq parcours de non-régression P2–P5. Les cas Iceberg vérifient la création depuis l’assistant, les fichiers et partitions réels, le Time Travel, la comparaison, le schéma courant, le défilement horizontal au clavier à 390 px et le refus des écritures dans SQL Explorer. L’aperçu par date a retrouvé les deux snapshots Customer commis à six secondes d’intervalle dans la même minute. La revue indépendante Impeccable a validé les trois corrections évaluées sur la compression, la saisie à la seconde et l’accès à la comparaison. Le détecteur a renvoyé une liste vide.

| Écran | Capture |
|---|---|
| Assistant | [Choix du format Iceberg](p6-screenshots/01-assistant.png) |
| Catalogue | [Tables publiées](p6-screenshots/02-catalogue.png) |
| Synthèse | [Snapshot et format physique](p6-screenshots/03-synthese.png) |
| Snapshots | [Chronologie et comparaison](p6-screenshots/04-snapshots.png) |
| Time Travel | [Aperçu historique](p6-screenshots/05-time-travel.png) |
| Schéma | [Colonnes et évolution](p6-screenshots/06-schema.png) |
| Mobile | [Chronologie](p6-screenshots/07-mobile.png) et [tableau avec défilement local](p6-screenshots/09-table-mobile.png) |
| Publication | [État et mesures de la création](p6-screenshots/08-publication.png) |

## Limites

- Le profil P6 est optionnel. La qualification a réutilisé les volumes existants.
- Dans SQL Explorer, le Time Travel est limité aux tables FineData entièrement qualifiées, avec un identifiant numérique de snapshot ou un littéral `TIMESTAMP`. Les branches, tags et expressions calculées ne sont pas pris en charge dans l’éditeur.
- Le rollback, les mutations par clé, le CDC et la maintenance destructive ne sont pas exposés. Les fichiers et snapshots sont conservés.
- Les opérations Iceberg utilisent des lots Parquet non vides. Les horodatages d’une précision supérieure à la microseconde sont refusés si leur conversion modifierait une valeur.
- Un commit dont le résultat ne peut pas être prouvé reste incertain. Les écritures suivantes sur cette table sont bloquées durant cette incertitude.
- Les rôles SQL et S3 sont techniques. Les opérations de gestion restent réservées à l’usage local de confiance. Le RBAC applicatif et l’authentification utilisateur restent hors du périmètre livré.
