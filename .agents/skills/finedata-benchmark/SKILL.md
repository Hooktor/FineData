---
name: finedata-benchmark
description: "Définir, exécuter et interpréter les benchmarks CSV/Parquet, compression, partitions, tailles de lots et alternatives Iceberg/DuckDB."
---


# Benchmarks
Lire `docs/benchmarks/protocol.md` et `docs/testing/strategy.md`. Vérifier données et configuration avant de mesurer.

- Comparaisons contrôlées, un facteur à la fois : CSV/Parquet, none/Snappy/ZSTD selon support, partition/none, chunks 10k/50k/100k. Prévoir seed, volume, versions, ressources, caches et répétitions. Jeu et résultats SQL identiques ; vérifier nulls et montants.
- Mesurer temps monotones extraction, écriture, upload, catalogage, total, durée SQL, taille physique S3, lignes/fichiers, ressources si disponibles. Préciser phases qui se chevauchent. Mesurer file size séparément de chunk. Ne pas attribuer une accélération à un facteur si plusieurs variables changent.
- Exécuter warm-up puis au moins 3 répétitions ; médiane et dispersion, résultats bruts et environnement. Requêtes count, agrégat, filtre temporel, jointure ; vérifier égalité avant interprétation. Indiquer cache chaud/froid sans prétendre à une purge non réalisée.
- DuckDB Appender et Iceberg uniquement comme scénarios distincts ; ne pas utiliser chiffres FinLake comme résultats FineData. Aucun graphique sans données mesurées ; labels fictifs uniquement maquette explicitement indiquée.

Acceptation : tableau réel exportable, script reproductible, configurations, explications des écarts et limites, décisions d'optimisation basées sur mesures.

## Connecteurs P7

Pour comparer CSV et Parquet sur PostgreSQL ou MySQL, utiliser le même jeu figé, la même sélection et les agrégats SQL de référence lus indépendamment sur la base source. Les requêtes analytiques du scénario CSV portent sur le Parquet dérivé. Garder les campagnes historiques P5 intactes.
