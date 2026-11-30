# FineData P2 — Démarrage local

Ce guide décrit l’installation historique P2. Pour la plateforme active et la migration, utilisez le [guide local P3](p3-local.md).

P2 livre le socle Spring Boot et Angular et le parcours SQL Server jusqu’aux colonnes et à l’aperçu. PostgreSQL sert de base technique P2 sur son propre volume. Les connecteurs sources PostgreSQL et MySQL figurent parmi les moteurs indisponibles. Le Compose P1 reste indépendant.

## Démarrer

Sur Windows AMD64 avec Docker Desktop, depuis la racine du dépôt. Remplacez `docker` par le chemin du binaire si nécessaire. Le contexte utilisé en qualification est `desktop-linux`.

```powershell
New-Item -ItemType Directory -Path local-data/secrets -Force | Out-Null
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    foreach ($name in 'finedata-db-password','finedata-encryption-key','demo-sqlserver-admin','demo-sqlserver-reader') {
        $path = [IO.Path]::GetFullPath("local-data/secrets/$name")
        if (!(Test-Path -LiteralPath $path)) {
            $bytes = New-Object byte[] 32
            $rng.GetBytes($bytes)
            $value = [Convert]::ToBase64String($bytes)
            if ($name.StartsWith('demo-sqlserver-')) {
                $value = 'Fd!9' + [BitConverter]::ToString($bytes).Replace('-','').ToLowerInvariant()
            }
            [IO.File]::WriteAllText($path,$value)
        }
    }
} finally { $rng.Dispose() }
docker --context desktop-linux compose -p finedata-p1-qualified stop trino hive-metastore rustfs
docker --context desktop-linux compose -f compose.p2.yaml -p finedata-p2 --profile demo up -d --build --wait --wait-timeout 300
docker --context desktop-linux compose -f compose.p2.yaml -p finedata-p2 --profile demo logs demo-seed
```

Ouvrez **http://localhost:4200**. L’API est accessible sous `/api/v1` et Swagger UI sous `/swagger-ui/index.html`. Seul le port 4200 est publié sur loopback. Lancez avec `--profile app` pour démarrer le socle sans SQL Server. La démo utilise SQL Server Developer et accepte l’EULA Microsoft par sa configuration.

`FINEDATA_UI_PORT` permet de choisir un autre port loopback. Régler aussi `FINEDATA_BROWSER_ORIGIN` sur l’origine locale correspondante. Sur la machine de 7,44 Gio, arrêter P2 avec `docker compose -f compose.p2.yaml -p finedata-p2 --profile demo stop` avant de réactiver le projet analytique P1.

| Champ de démonstration | Valeur |
|---|---|
| Hôte | `demo-sqlserver` |
| Port | `1433` |
| Nom de la base | `FineDataDemo` |
| Nom d’utilisateur | `finedata_reader` |
| Mot de passe | Valeur locale de `local-data/secrets/demo-sqlserver-reader` |
| TLS | Exigé. Activer la dérogation de validation du certificat dans Paramètres avancés pour la démo auto-signée. |

Le jeu initial contient 100 clients fictifs, 300 factures et 200 paiements. Définir `FINEDATA_DEMO_CUSTOMERS` de 1 à 500 000 avant `up` ou avant `run --rm demo-seed` pour ajouter des données reproductibles. Le peuplement complète les IDs existants lors d’une augmentation. Réduire le paramètre ne supprime aucune ligne.

Ajouter les destinations autorisées sous la forme `hôte:port` dans `FINEDATA_ALLOWED_TARGETS`. Les sources externes doivent être joignables depuis le conteneur API. Le compte source doit disposer uniquement des permissions requises. `FINEDATA_PREVIEW_LIMIT` fixe le plafond global entre 1 et 100. L’aperçu recoupe les identifiants avec les métadonnées JDBC, utilise les clés primaires pour ordonner quand elles existent et borne le nombre de cellules, les textes à 4 000 caractères et les valeurs binaires à 128 octets.

Les mots de passe des sources sont chiffrés avant l’écriture PostgreSQL. Conserver la clé `finedata-encryption-key` en dehors des sauvegardes de la base et préserver les deux lors d’une restauration. Une rotation doit rechiffrer les lignes avec les deux clés disponibles avant la substitution de l’ancienne clé. Le service local s’appuie sur le loopback et sur le contrôle des origines du navigateur.

## Contrôles

```powershell
docker --context desktop-linux build --target build -f backend/Dockerfile .
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
npm.cmd --prefix frontend run test:e2e
```

Le dernier test utilise Edge installé sur Windows et enregistre les captures dans `local-data/p2/screenshots`. Il crée une nouvelle connexion de démonstration à chaque exécution, utilise le mot de passe du fichier local et n’inclut aucune trace navigateur contenant le formulaire. Les routes et types sont décrits dans le [contrat OpenAPI](../api/openapi.yaml). Les routes Storage, catalogues, requêtes SQL analytiques et benchmarks figurent dans le contrat cible pour les phases suivantes.

## Routes opérationnelles

Toutes les routes du tableau sont préfixées par `/api/v1`.

| Méthode | Route |
|---|---|
| GET | `/connectors`, `/sources`, `/sources/{id}` |
| POST | `/sources`, `/sources/{id}/test`, `/connection-tests` |
| PUT, DELETE | `/sources/{id}` |
| GET, DELETE | `/connection-tests/{id}` |
| GET | `/sources/{id}/schemas`, `/sources/{id}/tables` |
| GET | `/sources/{id}/tables/{tableId}` et sous-routes `/columns`, `/preview` |

## Qualification observée

| Contrôle | Résultat |
|---|---|
| Build Maven Wrapper 3.10.2, Java 21.0.13.1 | Réussi. Trois tests JUnit passent, dont Mockito, MockMvc et la vérification Modulith. |
| Compilation Angular 22.3.0 | Réussie sous Node 26.13.1 sur Windows et Node 24.22.3 dans Docker. |
| Services réels et migrations | PostgreSQL 17.12 avec la migration V1 appliquée par Flyway 12.11.0. SQL Server Developer 2022 CU28 confirme 100 clients, 300 factures et 200 paiements. |
| Parcours navigateur | Deux tests Edge et Playwright réussis. Ils couvrent les erreurs de saisie, le refus d’authentification, l’ajout et la modification d’une source, la recherche vide, les colonnes d’Invoice, son aperçu de 25 lignes et le premier démarrage sur un PostgreSQL neuf. |
| Persistance et précision | Source relue après redémarrage de l’API. L’aperçu demandé à 10 lignes renvoie 10 lignes et le marqueur de troncature. Le premier montant est resté exactement `31.12`. Les lignes persistées contiennent un secret chiffré. |
| HTTP et secrets | Actuator `UP`, Swagger UI HTTP 200 et 11 chemins d’API générés. L’origine étrangère est refusée. Aucune valeur des quatre secrets P2 n’a été retrouvée dans les journaux contrôlés. |

Relevé ponctuel après redémarrage de l’API. Les valeurs décrivent l’instant de mesure.

| Service | Mémoire | CPU |
|---|---:|---:|
| API | 335,7 Mio sur 768 Mio | 0,40 % |
| PostgreSQL | 54,32 Mio sur 512 Mio | 0,00 % |
| nginx 1.30.8 | 14,56 Mio sur 128 Mio | 0,00 % |
| SQL Server | 888 Mio sur 3 Gio | 7,20 % |

Le contrôle automatique d’autorisation a refusé le test de `DELETE` sur une configuration de démonstration persistée. La route et l’action d’interface sont en place. L’essai de suppression réelle reste à autoriser. Les extensions PostgreSQL et MySQL comme sources restent indisponibles tant qu’elles ne sont pas qualifiées.

La revue Impeccable a confirmé les trois corrections observées. Les contours des champs dépassent 3:1 sur blanc, le sélecteur de limite est lisible à 390 px et la zone de défilement du tableau accepte la navigation au clavier sans déborder de la page. Le projet de première utilisation est arrêté et conserve son volume isolé.

Les [neuf captures finales](p2-screenshots/) montrent uniquement le jeu de démonstration et les états du parcours. Les originaux générés par Playwright restent dans `local-data/p2/screenshots`.
