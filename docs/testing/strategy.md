# Stratégie de tests et intégrité

Tests exécutés, pas seulement générés. Pour chaque tranche : unitaires JUnit/Mockito, REST MockMvc, intégration Testcontainers ou Compose avec vrais services, tests de contrat OpenAPI, Angular tests et Playwright ciblés. `./mvnw verify` / `mvnw.cmd verify` (Failsafe configuré) ; scripts npm définis dans package.json lors de l'initialisation. CI GitHub facultative, sans CD ; tests lourds en job dédié, avec limites de ressources. Ne pas inventer de couverture ; JaCoCo seuils définis après baseline.

| Couche | Cas essentiels |
|---|---|
| Source | Credentials incorrects, hôte indisponible, TLS non fiable, base interdite, délai, annulation, schémas/tables homonymes, permissions insuffisantes |
| JDBC | Lecture multi-lots, tailles limites, zéro ligne, clés composées/absentes, type non supporté, DECIMAL, NULL/texte vide, Unicode, dates et fuseaux |
| Storage | S3 réel, multipart, SHA-256 vérifié sur contenu, partitions répétées sur plusieurs lots, noms uniques, retry idempotent, panne partielle |
| Catalogue | DDL valide, partitions découvrables, SQL Trino réel, publication après intégrité, échec catalogage et reprise sans version active corrompue |
| Jobs | Concurrence bornée, état durable, annulation réelle, crash/restart, reprise sans doublon, rejet des requêtes invalides |
| UI | Liste vide, recherche vide, test en cours/succès/échec/annulation, erreurs API, clavier/focus, pas d'affichage secret |
| CDC (bonus) | Snapshot + changements, ordre par clé, replay, suppression, mise à jour, offsets durables, reprise |

## Vérification de bout en bout
Sur une source figée/snapshot cohérent : comparer lignes extraites et lignes Trino, unicité des clés si source unique, null counts, min/max, sommes DECIMAL exactes, types et relations Customer → Invoice → Payment (à périmètre compatible), échantillons ou hashes de lignes canonicalisés (ordre, NULL, décimales, timezone, encodage explicités). Un checksum de fichier prouve l'intégrité des octets et pas l'équivalence logique. Ne pas exiger l'unicité si source contient légitimement des doublons ; comparer multiset ou agrégats adaptés. Source mouvante sans snapshot : signaler limites de réconciliation, ne pas annoncer preuve exacte.

Manifeste : identités job/run/dataset/version, schéma et options, lignes par fichier, total, octets, SHA-256, chemins, partitions, stratégie de cohérence, contrôles et dates UTC. Stocker hors préfixe table. Toute vérification obligatoire en échec bloque publication. Une annulation n'est confirmée que lorsque worker s'arrête et rend ses ressources. Tests de fault injection autour du catalogage et de l'activation.

## Definition of Done
Contrat + implémentation + tests réels pertinents + résultat consigné + documentation et limites. Si environnement indisponible : statut non testé, jamais succès. Aucun résultat simulé présenté comme production.
