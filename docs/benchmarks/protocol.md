# Benchmark reproductible

Même jeu de données figé, seed et schéma ; même machine, versions, CPU/RAM Docker, volume et réseau ; enregistrer configuration, date et métriques. Commencer 20k, 100k, 1M lignes si ressources suffisantes ; augmenter seulement après mesure. Comparer un facteur à la fois ; 1 warm-up et au moins 3 répétitions mesurées, ordre alterné, médiane et dispersion, distinguer caches froid/chaud. Pas de fausse purge cache. Les chiffres FinLake ne sont pas nos résultats.

| ID | Format | Compression | Partition | Chunk |
|---|---|---|---|---:|
| A | CSV | none | none | 10000 |
| B | Parquet | none | none | 10000 |
| C | Parquet | snappy | none | 10000 |
| D | Parquet | zstd | none | 10000 |
| E | Parquet | snappy | année/mois | 10000 |
| F | Parquet | snappy | année/mois | 50000 |
| G | Parquet | snappy | année/mois | 100000 |
| H | CSV | gzip (si compatible et vérifié) | none | 10000 |

CSV : définir encodage, échappement, null et types, compatibilité réelle Hive/Trino. Si le CSV ne supporte pas certains types ou retours à la ligne avec le reader sélectionné, isoler et documenter le jeu de benchmark ou utiliser un encodage réversible testé ; ne pas prétendre équivalence générale. Pour comparer CSV/Parquet, utiliser des vues ou requêtes typées de sémantique équivalente. Configurer un fichier de taille cible distinct du chunk (128 MiB hypothèse à mesurer). Parquet direct vs DuckDB Appender : option avec même schéma et sorties.

Requêtes : COUNT(*), agrégat SUM(amount) GROUP BY status, filtre temporel sur même période (ajouter filtres de partitions pour la variante partitionnée si nécessaire), jointures clients/factures/paiements. Vérifier résultats identiques. Collecter query ID, durée côté client et stats Trino si disponibles, octets lus, CPU ; ne pas confondre temps de planification/exécution/retour.

Mesures : extraction JDBC (lecture), conversion/écriture locale, transfert S3, catalogage, durée totale monotone, octets physiques des objets data (hors manifestes), nombres de lignes et fichiers, CPU/RAM si mesurables. Les phases peuvent se chevaucher ; ne pas sommer naïvement. Définir temps de chargement = écriture/transfer/catalogage depuis début de chargement jusqu'à disponibilité SQL, préciser chevauchement. Débit = lignes validées / durée totale. Conserver CSV brut et versions.

| Scénario | Run | Lignes | Octets | Extraction ms | Chargement ms | SQL ms | Total ms | Validité |
|---|---|---|---|---|---|---|---|---|
| À mesurer | | | | | | | | |
