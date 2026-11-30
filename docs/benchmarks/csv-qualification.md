# Qualification CSV native — Trino 484

## Supports physiques constatés

Les tables P4 publiées depuis Payment CSV GZIP et la fixture CSV FineData déclarent `format = 'PARQUET'` dans Hive. Elles pointent vers `ingestion/<destination>/<job>/catalog/<tentative>/data/`. Le CSV original reste sous `ingestion/<destination>/<job>/data/`. La publication Parquet directe pointe sur ce dernier préfixe avec le format Parquet.

Un essai isolé dans `lake.p1` a créé deux tables externes Payment sur les exports originaux. La colonne `"$path"` a confirmé la lecture de `part-000001.csv.gz` et `part-000001.parquet` dans leurs préfixes d’ingestion respectifs. Le CSV natif expose les cinq colonnes en VARCHAR. Après conversions strictes des deux identifiants en BIGINT, de la date en DATE et du montant en DECIMAL(18,2), les deux lectures ont retrouvé 200 lignes et 23 797,00. Les deux différences `EXCEPT ALL` sont vides. Les compressions GZIP et Snappy diffèrent dans cet essai, qui qualifie la lecture du jeu Payment et ne mesure pas le coût comparatif des formats. [Connecteur Hive de Trino 484](https://trino.io/docs/current/connector/hive.html)

## Cas limites

La fixture P4 contient quatre lignes. Le CSV utilise UTF-8, un en-tête, CRLF, des champs entourés de guillemets et des guillemets internes doublés. Le marqueur non entouré de guillemets `\N` représente NULL. Le champ `""` représente une chaîne vide, et `"\N"` représente le texte littéral.

| Cas | CSV natif avec échappement par défaut | CSV natif avec échappement U+001F |
|---|---|---|
| NULL et texte littéral `\N` | Les deux ressortent comme `N`, hexadécimal `4E` | Les deux ressortent comme `\N`, hexadécimal `5C4E` |
| Chaîne vide quotée | Longueur zéro, valeur non NULL | Longueur zéro, valeur non NULL |
| Champ avec Unicode, guillemets et CRLF | Le CRLF découpe l’enregistrement. Le texte et le montant de la troisième ligne ne sont pas restitués. Une ligne surnuméraire apparaît. | Même échec |
| Nombre de lignes | 5 au lieu de 4 | 5 au lieu de 4 |

Le lecteur Hive CSV utilise OpenCSVSerde. Il restitue des chaînes et ne prend pas en charge les sauts de ligne intégrés. Sur les objets FineData testés, le lecteur perd aussi la distinction entre les deux formes du marqueur NULL. Une conversion SQL ne peut pas rétablir une information déjà perdue à la lecture. La publication P4 conserve le Parquet typé pour préserver le dialecte actuel. Les futures comparaisons natives sont limitées aux jeux dont l’équivalence typée est démontrée. [Documentation Apache Hive CSV SerDe](https://hive.apache.org/docs/latest/user/csv-serde/)

## Mesurer le dérivé séparément

Le compteur `conversion_us` mesure le décodage, l’éventuelle décompression GZIP et l’écriture Parquet locale. `derivation_us` inclut aussi la lecture et la vérification du CSV, le transfert et la relecture du Parquet, ainsi que les fichiers temporaires. `publication_us` mesure la création et la vérification de la table jusqu’à l’état publié, en excluant la dérivation, la file et la validation préalable du manifeste. Ces durées sont monotones. La conversion est incluse dans la dérivation. Les octets supplémentaires correspondent aux objets dérivés vérifiés conservés en plus du CSV.

Essai du 30 novembre 2026 sur les 200 lignes de Payment, avec la configuration Docker du [rapport P4](../infrastructure/p4-qualification.md). Le CSV GZIP d’origine occupait **2 232 octets** et le Parquet Snappy dérivé **4 490 octets supplémentaires**, soit **6 722 octets** de données conservées par version, hors manifeste. Trino a confirmé le chemin Parquet dérivé et la taille via `"$path"` et `"$file_size"`.

| Passage | Conversion locale (ms) | Dérivation complète (ms) | Publication hors dérivation (ms) |
|---|---:|---:|---:|
| Échauffement, exclu | 1 217,840 | 1 297,669 | 3 329,609 |
| 1 | 26,888 | 58,197 | 1 336,543 |
| 2 | 20,227 | 48,281 | 1 445,557 |
| 3 | 15,123 | 45,657 | 1 141,747 |
| Médiane | 20,227 | 48,281 | 1 336,543 |

Ces mesures décrivent la publication de ce petit export. Aucune durée SQL comparative n’a été mesurée.

Les deux scripts partent des preuves du scénario P4, exécuté avec `-PublicationFailure -CsvEdges`. Le premier crée des tables externes de qualification avec des noms uniques et consulte les objets existants. Le second crée un nouvel export Payment CSV GZIP par répétition et confirme que ses SHA-256 sont identiques à ceux de l’export de référence. Les deux utilisent les services Docker existants.

```powershell
& ([scriptblock]::Create([IO.File]::ReadAllText((Join-Path $PWD 'infra/qualification/Compare-P4PhysicalFormats.ps1'))))
& ([scriptblock]::Create([IO.File]::ReadAllText((Join-Path $PWD 'infra/qualification/Measure-P4CsvDerivation.ps1'))))
```

Les scripts acceptent `-Docker` si le binaire est absent du PATH. Le détail des mesures est écrit dans `local-data/p4-qualification/csv-derivation-samples.csv`. Les règles d’admission des comparaisons SQL figurent dans le [protocole](protocol.md).
