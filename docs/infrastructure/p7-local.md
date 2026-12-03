# Sources PostgreSQL et MySQL en local

`compose.p7.yaml` ajoute des services optionnels sur le réseau `source-access`. Ils n’exposent aucun port hôte. `demo-postgres` utilise un volume distinct de PostgreSQL technique. `demo-mysql` a son propre volume. Les profils sont indépendants. Le fichier P6 peut être ajouté pour publier dans Iceberg.

| Composant | Version épinglée | Licence ou conditions |
|---|---|---|
| PostgreSQL source | 17.12, image officielle Bookworm par digest | [PostgreSQL License](https://www.postgresql.org/about/licence/) |
| pgJDBC | 42.7.15 | [BSD-2-Clause](https://jdbc.postgresql.org/license/) |
| MySQL Community Server | 8.4.13 LTS, image officielle par digest | [GPLv2](https://dev.mysql.com/doc/refman/8.4/en/preface.html) |
| MySQL Connector/J Community | 26.10.0 | [GPLv2 avec Universal FOSS Exception](https://dev.mysql.com/doc/connector-j/en/preface.html) |
| SQL Server existant | 2022-CU28 Developer, pilote Microsoft 13.4.0.jre11 | Developer pour développement et tests, [conditions Microsoft](https://learn.microsoft.com/en-us/sql/sql-server/editions-and-components-of-sql-server-2022) |

Les familles PostgreSQL 17 et MySQL 8.4 figurent dans la [matrice Debezium](https://debezium.io/databases/). FineData expose uniquement `JDBC_BATCH` pour les trois connecteurs. L’énumération réserve `CDC_STREAMING` aux capacités futures.

## Démarrage

Créer quatre secrets distincts dans `local-data/secrets`, ou dans le répertoire configuré par `FINEDATA_SECRET_DIR`. Les noms sont `p7-postgres-admin`, `p7-postgres-reader`, `p7-mysql-admin` et `p7-mysql-reader`. Le lecteur MySQL de la fixture accepte 16 à 100 caractères parmi les lettres ASCII, les chiffres, `!`, `_` et `-`. Générer ces secrets localement et garder les fichiers existants lors d’un redémarrage.

```powershell
$projet = 'finedata-p1-qualified'
$cfg = @('compose','-p',$projet,'--env-file','local-data/p3.env','-f','compose.yaml','-f','compose.p6.yaml','-f','compose.p7.yaml')
docker @cfg --profile analytics --profile demo-postgres up -d --build --wait
# Ajouter MySQL quand nécessaire.
docker @cfg --profile demo-mysql up -d --wait demo-mysql
# Variante avec les trois sources.
docker @cfg --profile analytics --profile demo --profile demo-postgres --profile demo-mysql up -d --build --wait
```

Réutiliser le nom du projet et les fichiers d’environnement de l’installation existante. PostgreSQL source est borné à 512 Mio et 1 CPU. MySQL source est borné à 768 Mio et 1 CPU. Les limites des autres composants s’appliquent toujours.

| Formulaire | PostgreSQL | MySQL |
|---|---|---|
| Hôte et port internes | `demo-postgres:5432` | `demo-mysql:3306` |
| Base | `finedata_demo` | `finedata_demo` |
| Contexte de navigation | Schéma `demo` | Catalogue `finedata_demo`, affiché comme base |
| Compte de lecture | `finedata_reader` | `finedata_reader` |
| Profil TLS local de démonstration | SSL/TLS désactivé | TLS exigé avec certificat auto-signé accepté |

En configuration standard, la vérification du certificat et du nom d’hôte est activée. Les connexions externes autorisées par l’installation utilisent un nom d’hôte et un port explicitement déclarés. Les noms de base MySQL pris en charge dans le formulaire contiennent 1 à 64 lettres ASCII, chiffres, tirets, signes dollar ou underscores. Les identifiants de schémas, de tables et de colonnes proviennent des métadonnées JDBC et conservent leur échappement propre au moteur.

Les scripts d’initialisation sont exécutés sur volume vide. `FINEDATA_DEMO_CUSTOMERS` vaut 100 par défaut et accepte 1 à 500 000. Les tables `customer`, `invoice` et `payment` contiennent respectivement N, 2N et N enregistrements déterministes. `Mapping_Edge%` couvre les limites sans mélanger ces données aux campagnes P5.

## Adaptateurs et types

`ConnectorManager` valide la destination, borne les diagnostics et lectures, découvre les métadonnées et prépare la projection. Chaque adaptateur choisit les paramètres JDBC, la syntaxe des identifiants, la portée catalogue/schéma et la normalisation des types JDBC. Spring Batch, le masquage, le writer et les catalogues utilisent les contrats existants. PostgreSQL lit avec une transaction JDBC en lecture seule, `autoCommit=false` et `fetchSize>0`. MySQL utilise les curseurs serveur, les instructions préparées et une session UTC. [Curseurs PostgreSQL](https://jdbc.postgresql.org/documentation/query/) · [Paramètres Connector/J](https://dev.mysql.com/doc/connector-j/en/connector-j-reference-configuration-properties.html)

| Types source | Représentation Java | Parquet | Hive / Trino | Iceberg v2 / Trino |
|---|---|---|---|---|
| PostgreSQL smallint/integer, MySQL tinyint/smallint/int signés et tinyint/smallint non signés | `Integer` | INT32 | integer | integer |
| BIGINT signé, MySQL INT UNSIGNED | `Long` | INT64 | bigint | bigint |
| MySQL BIGINT UNSIGNED | `BigDecimal` | DECIMAL(20,0) | decimal(20,0) | decimal(20,0) |
| NUMERIC/DECIMAL déclaré, précision ≤ 38, échelle entre zéro et la précision | `BigDecimal` | DECIMAL(p,s) | decimal(p,s) | decimal(p,s) |
| PostgreSQL REAL/DOUBLE PRECISION, MySQL FLOAT/DOUBLE | `Float` / `Double` | FLOAT / DOUBLE | real / double | real / double |
| PostgreSQL BOOLEAN, MySQL BIT(1) | `Boolean` | BOOLEAN | boolean | boolean |
| MySQL BOOLEAN, synonyme de TINYINT(1) | `Integer` | INT32 | integer | integer |
| PostgreSQL VARCHAR/TEXT/UUID, MySQL VARCHAR/TEXT/ENUM/JSON | `String` | UTF-8 | varchar | varchar |
| DATE | `LocalDate` | DATE | date | date |
| PostgreSQL TIMESTAMP, MySQL DATETIME | `LocalDateTime` | TIMESTAMP(NANOS), sans fuseau | timestamp(9) | timestamp(6) si exact |
| PostgreSQL TIMESTAMPTZ, MySQL TIMESTAMP | `OffsetDateTime`, puis date-heure normalisée UTC | TIMESTAMP(NANOS), convention UTC | timestamp(9) selon convention UTC | timestamp(6) selon convention UTC, si exact |
| PostgreSQL BYTEA, MySQL BINARY/BLOB/BIT(n>1) | `byte[]` | BINARY | varbinary | varbinary |

PostgreSQL UUID est une chaîne canonique. MySQL ENUM conserve le libellé, et JSON conserve le document tel que renvoyé par MySQL sous forme de texte. PostgreSQL JSON, JSONB, ARRAY et les autres types hors matrice sont refusés à l’export. MySQL TIME, YEAR, SET et GEOMETRY sont refusés. MySQL conserve les valeurs numériques de `TINYINT(1)`, y compris les valeurs autres que 0 et 1. Les dates zéro sont refusées par Connector/J. Les horodatages doivent être représentables en nanosecondes signées depuis 1970. Iceberg exige une représentation exacte à la microseconde. Un instant normalisé UTC ne conserve pas une zone ou un décalage d’affichage d’origine. Ces deux moteurs enregistrent un instant, sans conserver ce décalage d’origine.

Les limites existantes d’aperçu, d’export binaire, de taille de texte et de précision s’appliquent. Les champs `source_type` exposent le type déclaré par le pilote. Les valeurs exactes d’entiers 64 bits et de décimaux apparaissent sous forme de chaînes en JSON. La lecture SQL du CSV strict utilise sa représentation Parquet dérivée. [Qualification CSV P4](../benchmarks/csv-qualification.md)

## Qualification locale

```powershell
$env:FINEDATA_PROJECT = 'finedata-p1-qualified'
node infra/qualification/qualify-p7.mjs
Set-Location frontend
npx playwright test e2e/multi-database.spec.ts --reporter=list
```

Renseigner `FINEDATA_DOCKER` si `docker` n’est pas dans le PATH. Le script lit les mots de passe depuis les fichiers locaux. Les mesures, preuves et captures temporaires restent dans `local-data/p7`. Les profils ne nécessitent aucune modification de Docker Desktop ni de WSL.
