---
name: finedata-frontend
description: "Concevoir et implémenter Angular FineData avec Impeccable, wireframes, parcours, intégration API et accessibilité."
---


# Frontend FineData
Lire `docs/ux/README.md`, `docs/api/openapi.yaml` (routes utiles), et `docs/ux/wireframes/data-sources.pdf` pour la gestion des sources. Charger impeccable pour le travail UI significatif.

- Respecter le parcours et les états du PDF : liste, filtres, formulaire, diagnostic, succès, échec, aucun résultat, première utilisation. Adapter multisources via capacités du connecteur ; ne pas inventer des écrans validés. Source Explorer, Storage Jobs et autres restent à concevoir.
- Définir le besoin utilisateur, état initial, action principale, erreurs et critères avant de coder. Design system cohérent, responsive desktop-first, contraste, clavier, focus, labels et annonces accessibles ; éviter le dashboard décoratif. Impeccable sert à conception et audit, pas à simuler le backend.
- Angular : types alignés OpenAPI, composants par feature, services HTTP, état local explicite, erreurs RFC 9457, polling borné ou SSE si validé, désabonnement/nettoyage, annulation réelle. Les étapes non isolables ne sont pas inventées. Invalider un diagnostic lorsque paramètres changent. Aucun secret dans localStorage, URL ou réponse.
- Données réelles via FineData API ; mocks uniquement développement/test clairement signalés. États loading/empty/error/success, validation, protection contre double clic, pagination, preview et query bornées.

Acceptation : tests Angular, E2E Playwright contre backend réel pour parcours principal et erreurs, revue Impeccable, clavier/accessibilité, aucun faux succès. Documenter écarts au PDF et demander validation des changements de parcours.

## Catalogue Iceberg

Distinguer format de table et format de fichier dans l’assistant et dans le catalogue. Utiliser les identifiants de snapshot sous forme de chaînes. Montrer l’état réel de l’opération, la version prévisualisée et les métriques de comparaison. Conserver la présentation des tables Hive et désactiver les choix Iceberg si le profil n’est pas actif.

## Connecteurs P7

Afficher le moteur et les modes renvoyés par l’API. Garder les composants existants pour le diagnostic, l’exploration et l’ingestion. En MySQL, présenter le catalogue comme une base. Masquer identifiants et mots de passe dans les captures de démonstration.
