# FineData P3 — Démarrage et migration

Le fichier `compose.yaml` définit la plateforme active. PostgreSQL héberge les bases `finedata` et `hive_metastore` avec des rôles distincts. L’API rejoint les réseaux de la base, de RustFS, du catalogue, de l’interface et des sources autorisées. L’interface est accessible sur **http://localhost:4200**. Les ports des moteurs restent sur les réseaux Docker.

## Démarrage de la démonstration

Préparez les fichiers de secrets comme décrit dans [l’installation P1](local.md#démarrer) et [la qualification P2](p2-demo.md#démarrer). Ajoutez `rustfs-ingestion` (32 octets aléatoires en hexadécimal) et `finedata-ingestion-hmac` (32 octets aléatoires encodés en Base64). Conservez les fichiers existants, en particulier `finedata-encryption-key`. Les deux nouveaux secrets sont séparés de la clé utilisée pour les connexions P2.

```powershell
$secretDir = [IO.Directory]::CreateDirectory([IO.Path]::GetFullPath('local-data/secrets')).FullName
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    foreach ($name in 'rustfs-ingestion','finedata-ingestion-hmac') {
        $path = Join-Path $secretDir $name
        if (!(Test-Path -LiteralPath $path)) {
            $bytes = [byte[]]::new(32)
            $rng.GetBytes($bytes)
            $text = if ($name -eq 'rustfs-ingestion') {
                [BitConverter]::ToString($bytes).Replace('-','').ToLowerInvariant()
            } else { [Convert]::ToBase64String($bytes) }
            [IO.File]::WriteAllText($path, $text)
        }
    }
} finally { $rng.Dispose() }
```

Pour une installation neuve, la commande suivante construit et démarre la plateforme et SQL Server avec les données synthétiques. Configurez ensuite la connexion de lecture depuis Data Sources avec [les paramètres de démonstration](p2-demo.md#démarrer).

```powershell
docker compose --profile demo up -d --build --wait --wait-timeout 300
```

Ajoutez `--profile analytics` pour Hive et Trino. Pour la machine déjà migrée, `local-data/p3.env` sélectionne le projet et le volume SQL Server existants.

```powershell
docker compose --env-file local-data/p3.env --profile demo --profile analytics up -d --build --wait --wait-timeout 300
```

L’API emploie un plafond de 896 Mio, un heap de 512 Mio et deux CPU. PostgreSQL conserve 512 Mio, RustFS 1 024 Mio, Hive 1 024 Mio et Trino 3 072 Mio. L’interface dispose de 128 Mio, et SQL Server de 3 072 Mio avec un paramètre interne de 2 048 Mio. Les limites sont des plafonds par conteneur. Les profils permettent de réserver la capacité analytique aux périodes utiles.

## Migration P2 vers le projet P1 existant

1. Arrêtez l’interface et l’API P2 avec `docker compose -f compose.p2.yaml -p finedata-p2 --profile demo stop app-ui app-api`. Conservez le PostgreSQL P2 en service pendant la copie.
2. Démarrez `postgres app-db-init` avec le nom du projet P1 déjà associé aux volumes PostgreSQL et RustFS. Vérifiez que `finedata` ne contient aucune table applicative. L’initialisation crée les rôles et vérifie leurs droits.
3. Sur le PostgreSQL P2, exportez `finedata` avec `pg_dump -U finedata -d finedata -Fc -f /tmp/finedata-p2.dump`. Copiez l’archive via `docker cp` dans `local-data/p3-migration/`, calculez son SHA-256 et copiez-la dans le conteneur PostgreSQL cible. Restaurez avec `pg_restore -U postgres --role=finedata --no-owner --exit-on-error --single-transaction -d finedata /tmp/finedata-p2.dump`. Vérifiez le nombre de lignes et une empreinte du contenu ordonné de `source_connection` des deux côtés.
4. Arrêtez `app-db demo-sqlserver` côté P2. Dans `local-data/p3.env`, renseignez `COMPOSE_PROJECT_NAME=finedata-p1-qualified` et `FINEDATA_SQLSERVER_VOLUME=finedata-p2_demo_sqlserver_data`, en remplaçant les noms si votre installation diffère. Compose signale que le volume SQL Server a été créé par un autre projet. Le pilote réutilise explicitement ce volume.
5. Démarrez P3 avec la commande ci-dessus. Vérifiez la santé de l’API et l’exploration d’une source migrée. Le fichier `compose.p2.yaml` sert à l’exploitation de l’ancienne installation pour la migration et le retour arrière. Le retour arrière suppose d’arrêter l’UI et SQL Server P3 avant de redémarrer leurs homologues P2 avec les images déjà construites. Pour reconstruire les images P2, utilisez la révision Git P2. Les écritures P3 postérieures à la bascule restent dans le PostgreSQL unifié.

## Ingestion et publication

Le moteur valide la projection à partir des métadonnées SQL Server, puis lit un curseur avant uniquement avec le tampon adaptatif du pilote. Le compte source de démonstration a des droits de lecture. Une application Spring Batch à instance unique traite un job à la fois depuis la file durable PostgreSQL. Les configurations sont figées pour chaque exécution. Au redémarrage, les jobs en attente restent disponibles et les jobs interrompus passent en échec. L’API expose la soumission, la liste, le suivi, le résultat et la prévisualisation protégée sous `/api/v1/storage`. Les réponses POST de lancement portent le statut 202.

Parquet utilise les types logiques DATE, TIME et TIMESTAMP local en nanosecondes ainsi que DECIMAL. Le CSV est UTF-8, virgule et CRLF. Les valeurs sont entre guillemets et les guillemets internes sont doublés. Le jeton non entouré de guillemets `\N` désigne NULL, `""` la chaîne vide. Les binaires sont écrits en Base64 dans le CSV. Les colonnes de partition sont portées par les chemins et décrites dans le manifeste. Une partition accepte une date déclarée publique par l’utilisateur ou un HMAC hexadécimal. Les dates et les HMAC utilisent un alphabet qui exclut les séparateurs de chemins et le marqueur NULL. Les noms de sortie non portables sont encodés, et les collisions après normalisation sont rejetées.

Les fichiers générés après masquage sont placés sous `ingestion/<destination>/<job>/data/`. Le manifeste se trouve à côté de `data/` pour permettre l’enregistrement futur des fichiers de données dans le catalogue. Le résultat devient visible dans l’API après vérification par SHA-256, contrôles de comptage, relecture du manifeste et succès Spring Batch. L’accès direct au bucket reste soumis aux identités RustFS. L’identité d’ingestion est dédiée au préfixe `ingestion/`. Les comptes et politiques P1 sont conservés.

L’application utilise une seule lecture source. La cohérence d’un export pendant des écritures simultanées dépend du mode d’isolation SQL Server de la source. Le stockage limite à trois writers, 1 024 partitions, 2 048 fichiers, 1 Mio par valeur binaire, 262 144 unités UTF-16 par texte et 4 Mio estimés par ligne exportée. Les timestamps locaux hors plage INT64 nanoseconde échouent sans conversion silencieuse. L’autorisation applicative par rôle et la reprise après interruption restent à livrer. Un arrêt brutal ou une réponse réseau ambiguë peut laisser des objets inaccessibles via l’API dans un préfixe non publié. L’annulation n’est pas exposée.
