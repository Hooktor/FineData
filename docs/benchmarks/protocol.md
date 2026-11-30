# Protocole de benchmark reproductible

## Condition d’entrée pour une comparaison SQL native

Une exécution SQL « CSV natif » lit les objets CSV d’origine. Une exécution « Parquet natif » lit les objets produits par l’ingestion Parquet. Vérifier pour chaque table le format et l’emplacement externe avec `SHOW CREATE TABLE`, puis relever la colonne cachée `"$path"` sur une lecture effective. Conserver le DDL, les chemins, les inventaires et leurs SHA-256 avec les résultats.

La table P4 publiée depuis un CSV peut lire un Parquet dérivé. Ce trajet porte le libellé **CSV → Parquet dérivé**. Il peut être mesuré comme chaîne de préparation et de publication. Ses durées SQL sont exclues de la comparaison des lecteurs natifs.

Avant tout chronométrage, comparer les multiensembles des lignes typées dans les deux sens avec `EXCEPT ALL` ou un contrôle équivalent préservant les doublons. Confirmer la précision et l’échelle des DECIMAL, les dates, les valeurs NULL, les chaînes vides, les caractères Unicode, les guillemets et les sauts de ligne selon le périmètre retenu. Pour le CSV, utiliser des conversions explicites et strictes. Une erreur de typage, une ligne surnuméraire ou une confusion entre un NULL et une valeur littérale invalide le scénario. Les résultats de qualification du lecteur sont consignés dans le [rapport CSV P4](csv-qualification.md).

## Jeu, plans d’essai et répétitions

Figer le jeu source et vérifier qu’il ne change pas entre les extractions. Conserver le seed, le schéma typé, les politiques de masquage, le nombre de lignes, les inventaires et les scripts exacts. Stabiliser les versions, la machine, les limites CPU/RAM, le stockage, le réseau et la concurrence. Pour chaque paire, fixer le filtrage, la partition, la taille de lot, le fetch JDBC, le nombre de clients et les règles de rotation des fichiers. Mesurer un facteur par comparaison.

| ID | Support physique lu | Compression | Partition | Lot |
|---|---|---|---|---:|
| A | CSV original | Sans compression | Aucune | 500 |
| B | Parquet original | Sans compression | Aucune | 500 |
| C | Parquet original | Snappy | Aucune | 500 |
| D | Parquet original | ZSTD | Aucune | 500 |
| E | Parquet original | Snappy | `invoice_date` | 500 |
| F | Parquet original | Snappy | `invoice_date` | 1 000 |
| G | Parquet original | Snappy | `invoice_date` | 5 000 |
| H | CSV original | GZIP | Aucune | 500 |

A et H sont éligibles uniquement sur un jeu qualifié pour la lecture native, avec des restrictions explicites sur les valeurs. Le cas Payment de P4 valide un jeu restreint en CSV GZIP. Il ne qualifie pas le format CSV FineData en général. Le scénario E s’applique à une table avec date de facture. Les tailles cibles et plafonds de fichiers restent ceux du writer de la révision testée.

Pour le format seul, comparer A et B sur la même source figée, sans compression. Comparer B/C/D pour la compression Parquet, C/E pour le partitionnement sur une même table et E/F/G pour la taille du lot. Comparer A/H pour la compression CSV avec un jeu qualifié pour ces deux lectures. Une comparaison CSV GZIP contre Parquet Snappy confond format et compression.

Prévoir au moins un échauffement exclu et trois répétitions mesurées, avec ordre alterné pour les comparaisons SQL. Reporter chaque valeur brute, la médiane et l’intervalle min–max. Noter l’état connu des caches et les opérations de chauffe. Les volumes cibles sont 20 000, 100 000 et 1 000 000 lignes, sous réserve du budget de ressources et des limites des writers.

## Mesures

- Extraction et stockage. Mesurer séparément lecture JDBC, transformation, écriture du format original, transfert et vérification S3. Réconcilier nombre de lignes et octets avec le manifeste.
- Dérivation CSV éventuelle. Mesurer la conversion locale, puis la matérialisation complète incluant lecture et vérification du CSV, écriture, transfert et relecture du dérivé. Le temps local est inclus dans le temps complet. Comptabiliser les octets originaux et les octets dérivés séparément. L’espace supplémentaire est la taille des dérivés conservés.
- Publication. Mesurer les opérations du catalogue et la vérification de disponibilité SQL séparément de la matérialisation et de l’attente en file. Fixer le périmètre exact du chronomètre avant l’essai.
- SQL. Exécuter des requêtes de même sémantique sur les deux formats physiques. Conserver les identifiants Trino, durées côté client, CPU, octets lus et résultats. En CSV, inclure le coût des conversions nécessaires pour obtenir les mêmes types. Comparer COUNT, SUM avec regroupement, filtre temporel et jointure sur des jeux qualifiés. Toute divergence annule la comparaison.
- Rapport. Conserver la révision Git, le DDL, les fichiers lus, la configuration, les résultats bruts et les causes d’invalidation. Les chiffres FinLake ne constituent pas une mesure FineData.

| Scénario | Run | Format physique | Lignes | Octets d’origine | Octets dérivés | Conversion locale | Matérialisation | Publication | SQL | Validité |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|---|
| À mesurer | | | | | | | | | | |
