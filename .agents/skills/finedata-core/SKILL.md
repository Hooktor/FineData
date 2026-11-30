---
name: finedata-core
description: "Piloter une tâche FineData, arbitrer le périmètre, les décisions architecturales, la roadmap et les critères de livraison."
---


# FineData Core
Lire `AGENTS.md`, `docs/requirements/scope.md`, `docs/architecture/decisions.md` et la phase pertinente de `docs/roadmap.md`. Consulter l'architecture uniquement si nécessaire.

1. Identifier la fonctionnalité, ses exigences et dépendances ; inspecter le code et l'état Git. Distinguer MVP et bonus.
2. Établir une petite tranche verticale avec critères d'acceptation observables. Utiliser les skills ciblés indiqués dans AGENTS.md, sans charger les autres.
3. Vérifier les décisions déjà retenues. Documenter les arbitrages et demander validation avant une modification significative de la stack. Pas de microservices ou de dépendance supplémentaire sans justification.
4. Mettre à jour le contrat OpenAPI avant tout changement d'API ; implémenter et tester. Ne pas déclarer terminé sans preuve.
5. Rapporter modifications, tests exécutés/résultats, risques, suite proposée. Mettre à jour roadmap/ADR. Pas de commit/push automatique.

Exigences : aucune simulation présentée réelle, aucune métrique inventée, pas de copie du code FinLake sans licence vérifiée, pas de secrets, pas de déploiement cloud. Les versions des composants non fixées sont des décisions à qualifier, pas à deviner.

## Règles Git

- Utiliser une branche `feature/*` par fonctionnalité.
- Effectuer les commits selon Conventional Commits.
- Exécuter les tests pertinents avant toute livraison et consigner leurs résultats.
- Fusionner dans `main` uniquement via une Pull Request après validation.
- Aucun push direct sur `main` et aucun force push.
