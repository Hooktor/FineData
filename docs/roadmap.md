# Roadmap — livraisons verticales

Toutes les phases sont à réaliser (kit documentaire ≠ application).

| Phase | Livrable | Critère de sortie |
|---|---|---|
| 0 | Kit, skills, contrats initialisés | Revue et validation du périmètre, état Git propre |
| 1 | Qualification infrastructure — validée sur Windows x64 / Docker Desktop | Deux essais réels consécutifs pour S3 et Trino/Hive, persistance après recréation, restauration séparée et images épinglées. [Résultats P1](infrastructure/p1-qualification.md) |
| 2 | Socle Java/Angular et parcours SQL Server — terminé, validé fonctionnellement et visuellement | Trois tests Maven et deux tests Playwright réussis. Parcours SQL Server, persistance après redémarrage et revue Impeccable validés. [Rapport et captures](infrastructure/p2-demo.md#qualification-observée) |
| 3 | Data Sources | Parcours SQL Server avancé en P2 |
| 4 | Explorer | Exploration SQL Server avancée en P2 |
| 5 | Ingestion verticale | Batch → Parquet/CSV → S3 → validation → catalogue → SQL ; historique réel |
| 6 | Multisources | PostgreSQL et MySQL réels, mapping et tests mêmes scénarios |
| 7 | Storage / SQL / Integrity | Versions, contrôle de publication, requêtes, échecs/reprise |
| 8 | Benchmark | Résultats mesurés, analyse, optimisation raisonnée |
| 9 | MVP local | Documentation Windows/Linux/macOS, installation et sauvegarde/restauration testées |
| 10 | Extensions | Iceberg, incrémental, CDC Kafka/Debezium et DuckDB optionnel selon budget |

À chaque phase : contrat, tests ciblés et vrais services, preuve de fonctionnement, limites et documentation. CI seulement si autorisée ; aucun push sans accord. Préférer des incréments courts avec budget Codex, ne pas générer tout le projet en un seul prompt.
