---
name: finedata-infrastructure
description: "Préparer, qualifier et maintenir l’installation locale Docker Compose, versions, volumes, sécurité et documentation FineData."
---


# Infrastructure locale
Lire `docs/infrastructure/local.md`, `docs/architecture/security.md` et ADR.

- Pas de cloud/Kubernetes/CD. Compose coeur sans profil, demo/streaming/monitoring optionnels ; vérifier dépendances et healthchecks. Initialisation idempotente et retry borné. Images et dépendances versionnées après vérification ; éviter latest. Qualifier Java/Angular/Node, architecture CPU et images officielles ; Maven Wrapper dans backend.
- Réseau interne et ports loopback strictement nécessaires. Secrets via configuration non versionnée ; variables .env.example uniquement placeholders. PostgreSQL technique, Hive et Batch isolés logiquement, RustFS et catalogue persistants ; volumes nommés. Limites CPU/RAM adaptées à la machine mesurée, pas de promesse HA mono-hôte.
- POC prioritaire RustFS : put/get/list/multipart, Parquet réel, Hive/Trino et partitions, restart/persistence. Iceberg plus tard. Si blocage, documenter et demander choix de repli SeaweedFS ; aucun remplacement silencieux.
- Vérifier `docker compose config`, démarrage, health, smoke tests, redémarrage, sauvegarde/restauration ; pas de `down -v`, pas de données perdues lors de mise à jour. Scripts Windows/Linux/macOS documentés et testés sur plateformes déclarées. CI GitHub tests uniquement, pas de push/deploiement automatique.

Acceptation : installation reproductible sur machine propre, commandes documentées, résultats et limites, aucun port/secret exposé inutilement, profil streaming non obligatoire.

## Profil d’installation Iceberg

Le fichier `compose.p6.yaml` active Iceberg sur le Trino et le Hive Metastore existants. Provisionner une identité S3 dédiée à partir d’un secret local. La politique du lecteur P6 doit conserver les chemins de lecture Hive existants. Vérifier la configuration Compose avec et sans le fichier additionnel. Consulter `docs/infrastructure/p6-local.md`.

## Connecteurs P7

compose.p7.yaml ajoute les profils demo-postgres et demo-mysql, chacun avec une base métier et un volume distincts. Le réseau source-access suffit. Les comptes de lecture et les mots de passe de démonstration proviennent de fichiers locaux distincts. Conserver les volumes et les empreintes des campagnes précédentes.
