---
name: finedata-ingestion
description: "Développer extraction JDBC par lots, Spring Batch, jobs durables, reprises, et extension Kafka Connect/Debezium."
---


# Ingestion FineData
Lire `docs/architecture/architecture.md`, `docs/testing/strategy.md` et les routes `/storage/jobs` ; skills spring-batch, async-execution, idempotency-patterns selon tâche.

- Séparer job (demande), run (tentative), dataset et version. POST répond 202 rapidement ; file durable, exécuteur borné, acquisition atomique, transitions légales. Exposer progression réelle (lignes/octets, total nullable). Idempotency-Key associé à hash de la demande ; même clé/demande renvoie même job, sinon 409.
- Projection validée ; JDBC forward-only, fetch size adapté au driver, chunk et file size indépendants. Utiliser keyset stable/indexé si applicable, gérer clé composite ; sinon cursor/stratégie documentée. Snapshot cohérent ou limites déclarées ; pas de parallélisme sans stratégie de cohérence.
- Mapper types explicitement et déléguer écriture au storage ; pas de CSV intermédiaire pour Parquet. Contrôler mémoire, fichiers ouverts et disque temporaire. Run unique, checkpoints durables ; reprise seulement si conditions de snapshot et writer le permettent, sinon nouvelle version depuis début. Retries bornés sur erreurs transitoires uniquement.
- Statuts QUEUED/RUNNING/VALIDATING/PUBLISHING/COMPLETED/FAILED/CANCEL_REQUESTED/CANCELLED. Annuler réellement, fermer JDBC/writers et laisser dernière version valide active. Réconcilier jobs orphelins après redémarrage ; ne pas marquer succès si catalogue non validé.
- CDC extension : configurer Kafka Connect via REST, Debezium selon moteur et droits source, vérifier offsets, snapshot, replay, lag, tombstones, mutations et schéma. Ne pas considérer append Parquet brut comme état courant ; Iceberg merge ou journal d'événements explicite. Ne pas dépendre de connecteurs à licence incompatible sans accord.

Acceptation : plusieurs chunks, source vide, crash/restart, retry, concurrence, annulation, idempotence et preuve Trino. Documenter limites et mesures.

## Destination Iceberg

Choisir le format de table séparément du format de fichier. Réutiliser Spring Batch, le mapping et le masquage pour le lot Parquet. Distinguer la durée du staging de l’écriture Iceberg et de sa vérification. Un append référence un nouveau lot vérifié. Une réponse incertaine exige une réconciliation par lecture avant toute nouvelle mutation.

## Connecteurs P7

Le JDBC Batch P7 réutilise les étapes de protection, d’écriture Parquet ou CSV et de publication pour les trois moteurs. La matrice d’export documente les types non pris en charge et la convention UTC des instants. Ne pas activer de mode CDC tant que le pipeline réel n’est pas livré.
