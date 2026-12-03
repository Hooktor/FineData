---
name: finedata-integrity
description: "Concevoir les contrôles d’intégrité, tests de bout en bout, manifestes, publication et prévention de pertes de données."
---


# Intégrité FineData
Lire `docs/testing/strategy.md` et le flux de publication dans `docs/architecture/architecture.md`.

- Définir invariant et source de preuve avant implémentation. Dataset figé/snapshot cohérent, schéma explicite, identité du run. Comptage source/extrait/stocké/Trino comparable ; nulls, types, DECIMAL exact, Unicode, clés et agrégats ; relations selon périmètre ; comparer doublons à la source et non à zéro par défaut.
- Checksum SHA-256 sur fichier n'est pas checksum logique de données. Pour hash de lignes, canonicaliser valeurs (null, ordre, timezone, décimal, séparateurs non ambigus) et définir multiset/ordre. Contrôles réellement exécutés ; état PASS/FAIL/SKIPPED avec raison, preuve et durée. Un contrôle obligatoire sauté ne vaut pas PASS.
- Manifeste par version : schéma, options, cohérence source, fichiers/partitions, lignes, octets, SHA-256, résultats, identifiants et horodatages. Pas de secrets. Publication bloquée sur défaut ; version précédente intacte. Réconciliation des pannes entre storage/catalogue/activation ; pas de faux atomisme S3.
- Utiliser testing-pyramid : unitaires, intégration réelle, fault injection, tests de contrat et E2E. Inclure plusieurs lots même partition, null vs vide, erreur upload, corruption, échec DDL, retry sans doublon, crash et annulation. Pas de fixture prédéfinie exposée comme succès réel.

Acceptation : rapport reproductible avec preuve et résultats, tous contrôles obligatoires réussis avant publication ; défaut injecté bloque celle-ci. Si source mouvante, documenter ce qui peut réellement être comparé.

## Preuves Iceberg

Comparer le multiensemble du snapshot nouveau à celui du parent avec le lot ajouté, dans les deux sens, en préservant les doublons. Pour une création, comparer au lot complet. En cas de commit incertain, ne rejouer aucune instruction. Vérifier le parent, le contenu et la politique des valeurs protégées avant de clore l’opération.
