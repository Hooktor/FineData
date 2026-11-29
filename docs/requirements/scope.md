# FineData — cahier des charges consolidé (V1.0 de préparation)

## Besoin original (obligatoire)
Une entreprise dispose de données clients, factures et paiements dans des bases relationnelles. Construire une application simple permettant de se connecter à SQL Server, explorer ses tables et colonnes/types, sélectionner les données, extraire par lots, convertir en Parquet, stocker en stockage objet organisé par source/table et partitions, suivre le traitement et interroger les données via Trino. Le dépôt de fichiers seul ne suffit pas : enregistrer tables et partitions dans un catalogue. Tout doit pouvoir être exécuté localement avec Docker.

### Données minimales
- Customer(customer_id, first_name, last_name, email, city, created_at)
- Invoice(invoice_id, customer_id, invoice_date, amount, status)
- Payment(payment_id, invoice_id, payment_date, amount, payment_method)
Générer des données fictives reproductibles (seed, volumes paramétrables) avec relations valides. Proposition de types : BIGINT pour IDs, DECIMAL(18,2) pour montants, DATE pour invoice_date/payment_date, timestamp explicite pour created_at, textes Unicode. Ce sont des choix de fixture, pas des contraintes pour les sources réelles.

### API minimale demandée
GET /sources ; GET /sources/{id}/tables ; POST /storage/jobs ; GET /storage/jobs/{id} ; GET /storage/jobs/{id}/result. Préfixe `/api/v1` proposé ; documenter l'équivalence des routes. Exemple original : source_id=sqlserver, table=Invoice, format=parquet, partition_by=[invoice_date]. Le contrat initial accepte ce format (schema facultatif, résolution sans ambiguïté obligatoire).

### Performance obligatoire
Comparer CSV/Parquet, partitionné/non partitionné, avec/sans compression, différentes tailles de lots. Mesurer taille stockée, temps d'extraction, temps de chargement, temps de requêtes SQL ; tableau des résultats réels et explication. Ne jamais inventer de résultats.

### Bonus du sujet
Iceberg, ingestion incrémentale, évolution du schéma, statistiques, relance en échec, comparaison Iceberg vs autres stratégies.

## Adaptations et décisions discutées
- Angular + Impeccable, Spring Boot/Java 21, dépôt FineData, installation locale uniquement.
- RustFS (Apache 2.0, candidat) remplace MinIO dans la cible. Si qualification échoue, présenter SeaweedFS comme candidat de repli et demander décision ; pas de remplacement silencieux.
- Sources relationnelles supplémentaires PostgreSQL et MySQL : extension prioritaire. Connecteur générique et réellement testé.
- Spring Batch + conversion directe typée ; staging, validation, publication versionnée ; AWS SDK S3 v2 sans dépendance fournisseur.
- Kafka Connect + Debezium : extension CDC. DuckDB Appender : expérimentation facultative. Pas de streaming indispensable au MVP.
- Tests unitaires, intégration réelle et intégrité des données. CI GitHub proposée, aucun déploiement distant.

## Acceptation MVP
Une installation locale propre démarre ; l'utilisateur ajoute et teste une source SQL Server réelle, explore Customer/Invoice/Payment, choisit une table/colonnes/format/partitions, lance une extraction asynchrone, suit son état et consulte son résultat ; fichiers Parquet/CSV vérifiés dans RustFS, tables consultables dans Trino ; comptages, types, nulls, montants et données de test cohérents ; cas erreur et redémarrage testés ; benchmarks reproductibles et documentés. Les extensions ne bloquent pas la livraison du socle.

## Hors périmètre initial
Cloud, Kubernetes, déploiement distant, IA, multi-tenancy, Oracle/NoSQL, authentification multi-utilisateur complexe. Une installation mono-utilisateur locale ne doit pas être exposée à un réseau non fiable. Authentification et contrôle d'accès nécessaires avant ouverture à d'autres utilisateurs.
