# Qualification P5 — 30 novembre 2026

La qualification a utilisé la pile Compose locale sur Windows x64, avec le jeu SQL Server de démonstration dans deux bases dédiées. Les campagnes utilisent les vrais jobs Spring Batch, le writer d’ingestion, RustFS, Hive et Trino. Les résultats sont persistés et consultables dans Benchmarks.

| Profil | Campagne | Lignes par exécution | Scénarios | Tours | Résultat | Durée murale |
|---|---|---:|---:|---|---|---:|
| Small | [10704acc-1622-49ed-ae90-00049888ce50](http://127.0.0.1:4200/benchmarks/10704acc-1622-49ed-ae90-00049888ce50) | 10 002 | 5 | 1 échauffement + 3 mesurés | 20 sur 20 | 2 min 56 s |
| Medium | [68c9453b-a4bb-4c4e-bb2e-3852ab3faa08](http://127.0.0.1:4200/benchmarks/68c9453b-a4bb-4c4e-bb2e-3852ab3faa08) | 100 002 | 7 | 1 échauffement + 3 mesurés | 28 sur 28 | 3 min 46 s |
| Large | Générateur disponible | 1 000 002 attendues | — | — | Non exécuté | — |

Java 21.0.13.1, Spring Boot 4.2.0, Trino et JDBC 484, Hive 4.2.1, RustFS 1.0.7, PostgreSQL 17.12 et SQL Server 2022-CU28. Docker Engine 29.9.2 et Docker Compose 5.6.1 exposent 7,44 Gio et 16 CPU. L’API disposait de 2 CPU visibles et d’un tas JVM maximal d’environ 495 Mio. La campagne a employé un fetch JDBC de 1 000 lignes et des exécutions séquentielles. Les caches étaient dans leur état courant. Le code de base était `526a394` plus les changements P5 de cette branche.

## Mesures

Médianes sur trois échantillons par configuration. Les octets désignent les objets réels du dataset. Le premier nombre de la dernière colonne correspond à la réponse côté client JDBC, le second à la durée fournie par Trino. La requête filtre sur `invoice_date = DATE '2026-10-01'`.

| Small | Octets originaux | Octets dérivés | Ingestion (ms) | Débit (lignes/s) | Lecture physique (o) | Filtre client / Trino (ms) |
|---|---:|---:|---:|---:|---:|---:|
| CSV brut → Parquet dérivé | 1 056 659 | 333 937 | 236 | 42 294 | 333 937 | 63 / 55 |
| Parquet brut | 962 890 | 0 | 219 | 45 532 | 962 890 | 81 / 72 |
| Parquet Snappy | 345 168 | 0 | 207 | 48 214 | 345 168 | 62 / 56 |
| Parquet Snappy partitionné | 562 209 | 0 | 4 348 | 2 300 | 3 172 | 91 / 85 |
| Parquet Snappy batch 5 000 | 345 168 | 0 | 241 | 41 500 | 345 168 | 59 / 51 |

| Medium | Octets originaux | Octets dérivés | Ingestion (ms) | Débit (lignes/s) | Lecture physique (o) | Filtre client / Trino (ms) |
|---|---:|---:|---:|---:|---:|---:|
| CSV brut → Parquet dérivé | 10 692 708 | 3 296 979 | 1 550 | 64 496 | 3 296 979 | 68 / 60 |
| CSV GZIP → Parquet dérivé | 2 299 654 | 3 296 979 | 1 464 | 68 286 | 3 296 979 | 57 / 51 |
| Parquet brut | 9 622 290 | 0 | 1 429 | 69 965 | 498 835 | 72 / 62 |
| Parquet Snappy | 3 433 926 | 0 | 1 289 | 77 532 | 3 433 926 | 70 / 63 |
| Parquet ZSTD | 1 567 044 | 0 | 1 286 | 77 731 | 1 567 044 | 92 / 81 |
| Parquet Snappy partitionné | 3 802 701 | 0 | 5 628 | 17 767 | 21 140 | 79 / 73 |
| Parquet Snappy batch 5 000 | 3 433 926 | 0 | 1 226 | 81 527 | 3 433 926 | 79 / 69 |

Les configurations sans indication de batch utilisaient 1 000 lignes par intervalle de progression. Les deux Snappy non partitionnés de Medium produisent exactement la même taille. Les durées d’ingestion sont de 1 264–1 401 ms avec 1 000 lignes et de 1 115–1 568 ms avec 5 000. Les plages se chevauchent. Les échantillons ne démontrent pas un gain robuste du batch de 5 000.

ZSTD réduit de 83,7 % la taille de Parquet brut dans Medium. GZIP réduit de 78,5 % la taille des fichiers CSV originaux. Le dérivé représente le même nombre d’octets quel que soit le codec CSV dans cette campagne. Avec Snappy, le partitionnement réduit de 99,4 % les octets lus par le filtre Medium par rapport au même scénario sans partition. Il produit 180 fichiers au lieu de deux. La durée client médiane augmente de 70 à 79 ms sur cette requête. Aucun classement global ne se déduit de ces mesures.

| Trajet CSV | Conversion locale (ms) | Matérialisation (ms) | Publication hors matérialisation (ms) | Publication complète (ms) | Total conservé (o) |
|---|---:|---:|---:|---:|---:|
| Small brut | 78,7 | 124,2 | 737,5 | 888,2 | 1 390 596 |
| Medium brut | 502,2 | 700,2 | 626,4 | 1 326,6 | 13 989 687 |
| Medium GZIP | 483,6 | 611,3 | 585,6 | 1 306,4 | 5 596 633 |

Les médianes calculées séparément peuvent ne pas s’additionner. Le temps de conversion locale est inclus dans la matérialisation. Le SQL des scénarios CSV lit exclusivement le dérivé Parquet. La mesure **SQL CSV natif** reste indisponible. Le contrôle de P4 a montré les pertes sur le marqueur NULL et les retours à la ligne. [Qualification du CSV](../benchmarks/csv-qualification.md)

## Intégrité

Les 48 exécutions terminées ont passé la vérification des lignes et du SHA-256 des objets, la validation du schéma et de sa précision DECIMAL, le contrôle de chemin `"$path"` et les contrôles de masquage. Les deux différences `EXCEPT ALL` ont rendu zéro sur chaque exécution comparée à la référence initiale. Les six requêtes de référence ont rendu les mêmes valeurs typées pour toutes les répétitions du même profil.

| Agrégat | Small | Medium |
|---|---:|---:|
| Nombre de lignes | 10 002 | 100 002 |
| Somme DECIMAL | 20 112 771,75 | 551 951 121,75 |
| PAID | 6 668 | 66 668 |
| PENDING | 3 334 | 33 334 |
| Octobre 2026 | 1 767 | 17 298 |
| 1ᵉʳ octobre 2026 | 57 | 558 |

Les agrégats de Trino ont également été comparés à des SELECT directs exécutés avec le compte SQL Server de lecture. Les tableaux et classements peuvent être reproduits à partir des exports en conservant les échauffements à part. Les résultats bruts, contenant les inventaires et les mesures client et Trino, sont disponibles via `/api/v1/benchmarks/{id}/export?format=json` et dans le répertoire ignoré `local-data/p5/`.

## Ressources observées

Échantillons de `docker stats --no-stream` sur les sept services actifs, espacés d’environ 7 s. Le pic agrégé par instant est de **3,29 Gio sur Small** avec 25 échantillons et **4,07 Gio sur Medium** avec 32 échantillons. Ce total ne compte pas la mémoire de la VM ou du moteur Docker et peut manquer les pointes entre deux mesures. Aucun des sept conteneurs ne déclarait d’OOM ou de redémarrage au contrôle de fin.

| Pic échantillonné (Mio) | Small | Medium |
|---|---:|---:|
| API | 467 | 538 |
| SQL Server | 879 | 902 |
| Hive Metastore | 477 | 472 |
| PostgreSQL | 148 | 165 |
| RustFS | 192 | 345 |
| Trino | 1 228 | 1 769 |
| Interface | 18 | 17 |

## Validation applicative

- `./mvnw -B -ntp verify` dans le build de l’API. 24 tests réussis, dont les contrôles de modularité, des paires, des distributions et du SQL d’égalité. Build Angular réussi.
- Playwright sur Edge contre la pile locale. La suite a réussi 7 tests et a ignoré le cas optionnel sur une base technique neuve. La progression d’une campagne active a réussi dans un essai séparé. Les interactions de résultats ont aussi été rejouées après les corrections visuelles.
- Parcours réel vérifié de la configuration SQL Server et du diagnostic jusqu’au catalogue, à la requête SQL protégée et aux benchmarks. Une campagne lancée depuis le formulaire a produit six ingestions et rendu le comptage attendu. Une table introuvable a produit une erreur asynchrone et conservé le job en échec dans les résultats partiels.
- Après redémarrage de PostgreSQL et recréation des services API et UI, les états, configurations et résultats sont encore accessibles. Les exports JSON de Small et Medium ont gardé exactement le même SHA-256. Les 20 DDL de Small ont été relevés dans `local-data/p5/small-ddl.jsonl`. Les 28 DDL de Medium figurent dans les métriques de publication de l’export.
- Le contrôle de Git a vérifié les exclusions de l’environnement, des secrets et des preuves brutes locales. L’audit a comparé les valeurs locales avec les fichiers admissibles sans les afficher. Le test HTTP confirme l’absence de mot de passe dans les réponses de source.

### Captures Playwright

| Écran | Preuve |
|---|---|
| Tableau de bord | [Indicateurs et activité](p5-screenshots/01-dashboard.png) |
| Benchmarks | [Historique](p5-screenshots/02-benchmarks.png) |
| Configuration | [Sélection et paramètres](p5-screenshots/03-configuration.png) |
| Campagne active | [Progression réelle](p5-screenshots/04-execution.png) |
| Résultats | [Synthèse de Small](p5-screenshots/05-resultats.png) |
| Formats | [Chemins physiques et coûts](p5-screenshots/06-formats.png) |
| Performances | [Durée Trino et sélection](p5-screenshots/07-performances.png) |
| Comparaisons | [Paire de partitionnement](p5-screenshots/09-ecarts-controles.png) et [mesures filtrées](p5-screenshots/10-mesures-filtrees.png) |
| Mobile | [Résultats](p5-screenshots/08-mobile.png) et [défilement du tableau](p5-screenshots/11-table-mobile.png) |

Les captures proviennent des campagnes réelles. Les tests vérifient la sélection au clavier, le focus et le défilement local du tableau à 390 px. La revue Impeccable indépendante a confirmé les corrections des raccourcis, du filtre appliqué par les graphiques, des champs de saisie et de la lecture des tableaux. Les derniers contrôles ont validé la sélection visible au clavier et les dix colonnes sur le format bureau. Le système visuel FineData a été conservé.

## Limites

- **SQL CSV natif indisponible.** Trino interroge le Parquet typé dérivé. Le rapport présente séparément les mesures du CSV d’origine et les coûts de conversion et de publication.
- **Installation sur une base neuve non qualifiée en P5.** Les essais ont réutilisé les volumes existants et validé la migration ainsi que la persistance après redémarrage.
- **Large et cache froid non qualifiés.** Les mesures portent sur Small et Medium avec les caches dans leur état courant.
- **RBAC applicatif non implémenté.** FineData est prévu pour un usage local mono-utilisateur. Les identités techniques de lecture et de publication de Trino restent distinctes.

- Le benchmark P5 conserve toutes les répétitions et leurs objets. La capacité disque dépend du nombre de scénarios. Une nouvelle campagne réexécute la chaîne entière.
- Le contrôle de cohérence porte sur les valeurs effectivement exportées après les politiques sélectionnées. Le protocole exige un jeu source figé. Les validations SQL et les essais de comparabilité sont bornés par les limites de SQL Explorer, du writer et de la publication locale.
- Le batch règle la fréquence des checkpoints de progression. Le fetch JDBC est un paramètre séparé. La reprise d’un job au milieu d’un flux reste hors du périmètre testé.
- La charge concurrente reste non qualifiée. [Protocole](../benchmarks/protocol.md)
