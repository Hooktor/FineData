---
name: finedata-connectors
description: "Implémenter ou auditer les connecteurs JDBC SQL Server, PostgreSQL, MySQL, les tests de connexion et l’exploration des métadonnées."
---


# Connecteurs FineData
Lire `docs/architecture/security.md`, `docs/api/openapi.yaml` (routes sources/tests), `docs/ux/README.md` ; consulter le PDF pour le parcours de connexion.

- Contrat commun : test, métadonnées catalogues/schémas/tables/colonnes, preview bornée, lecture streamée, dialecte de quoting, capacités. Implémenter SQL Server d'abord ; PostgreSQL/MySQL ensuite, drivers explicitement versionnés. Ne pas mélanger connexions techniques et sources utilisateur.
- Utiliser DatabaseMetaData et dialecte réel ; catalog/schema/table séparés, identifiants opaques, quoting sûr, validation contre métadonnées ; paramètres SQL pour valeurs. Interdire URL JDBC arbitraires et injection via identifiants. Gérer noms réservés, Unicode, homonymes, accès partiels.
- Diagnostic asynchrone : réseau, TLS, authentification, accès base. Ne pas marquer une étape réussie sans preuve ; utiliser NOT_ISOLABLE si le driver combine des opérations et que la preuve séparée manque. Connexion et requête minimale réelles, code d'erreur expurgé, durée, expiration et annulation. Un ping TCP n'est pas une preuve d'authentification. Modifier formulaire invalide le test.
- Secrets write-only ; chiffrement au repos, clé externe, aucun log ; TLS validation par défaut, timeouts et concurrence bornée. Fermer ressources JDBC ; pools bornés et invalidation sur modification ; éviter accumulation de pools dynamiques.
- Preview avec limite maximale et autorisations ; ne pas charger toute la table. Statut dernier test distinct de disponibilité temps réel.

Acceptation : Testcontainers/Compose réels pour chaque moteur livré, credentials faux, base absente, TLS invalide, délai, annulation, pagination, types/colonnes. Aucun faux catalogue. Utiliser testing-pyramid et spring-security-review si pertinents.
