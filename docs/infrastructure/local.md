# Installation locale — phase P1

La phase P1 met à disposition PostgreSQL, Hive Metastore, RustFS et Trino. Hive persiste son catalogue dans PostgreSQL et Trino lit les objets dans RustFS. Le backend et le frontend arrivent en P2, la source de démonstration SQL Server en P3. Les résultats de qualification et les plateformes vérifiées sont consignés dans le [rapport P1](p1-qualification.md).

## Démarrer

Depuis la racine du dépôt, sélectionner un moteur Docker en mode conteneurs Linux. Sous Windows, si `docker` est absent du PATH, utiliser le chemin complet du binaire et le contexte `desktop-linux`. Sous Linux et macOS, les commandes Compose sont identiques avec le contexte local approprié. La disponibilité des images et l’architecture doivent être contrôlées avant de déclarer une plateforme prise en charge.

Copier `.env.example` en `.env` si les chemins par défaut doivent être personnalisés. Préparer les secrets et le dossier de sauvegarde. Les noms des cinq fichiers sont `postgres-admin`, `hive-db`, `rustfs-admin`, `rustfs-writer` et `rustfs-reader`. Générer pour chacun 32 octets aléatoires encodés en 64 caractères hexadécimaux, sans BOM. Restreindre l’accès à ces fichiers à l’utilisateur hôte et à Docker.

Exemple PowerShell qui préserve les secrets existants.

```powershell
New-Item -ItemType Directory -Force local-data/secrets,local-data/p1-backup | Out-Null
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    foreach ($name in 'postgres-admin','hive-db','rustfs-admin','rustfs-writer','rustfs-reader') {
        $path = [IO.Path]::GetFullPath("local-data/secrets/$name")
        if (!(Test-Path -LiteralPath $path)) {
            $bytes = New-Object byte[] 32
            $rng.GetBytes($bytes)
            $secret = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
            [IO.File]::WriteAllText($path, $secret)
        }
    }
} finally { $rng.Dispose() }
```

Sur un shell POSIX, `umask 077` et `openssl rand -hex 32` permettent de préparer les mêmes fichiers localement. Sur Linux, vérifier aussi que les UID des conteneurs peuvent lire les fichiers qui leur sont montés, avec des ACL ciblées si nécessaire.

```sh
docker compose -p finedata-p1 config --quiet
docker compose -p finedata-p1 up -d --build --wait --wait-timeout 300
docker compose -p finedata-p1 ps -a
docker compose -p finedata-p1 --profile qualification build qualification
docker compose -p finedata-p1 run --rm --no-deps qualification smoke p1_run1
docker compose -p finedata-p1 run --rm --no-deps qualification smoke p1_run2
```

Attribuer un identifiant différent à chaque nouvel essai `smoke`. Utiliser `verify` avec un identifiant existant pour rejouer les assertions en lecture. L’outil échoue si une assertion obligatoire échoue. Les ports Hive 9083, RustFS 9000, PostgreSQL 5432 et Trino 8080 sont accessibles uniquement sur leurs réseaux Compose. Pour une requête locale, utiliser `docker compose -p finedata-p1 exec trino trino`. Les plafonds permanents sont de 512 Mio pour PostgreSQL, 1 024 Mio pour Hive, 1 024 Mio pour RustFS et 3 072 Mio pour Trino.

## Persistance et restauration du jeu P1

Recréer les conteneurs en conservant les volumes, puis vérifier une fixture déjà publiée.

```sh
docker compose -p finedata-p1 up -d --force-recreate --wait --wait-timeout 300
docker compose -p finedata-p1 run --rm --no-deps qualification verify p1_run1
```

Sans écriture concurrente, sauvegarder les objets de qualification et le catalogue. L’identifiant de sauvegarde doit être neuf. Le dossier `local-data/p1-backup` contient l’inventaire SHA-256, les objets et les manifestes nécessaires à la vérification.

```sh
docker compose -p finedata-p1 run --rm --no-deps qualification backup p1_snapshot
docker compose -p finedata-p1 exec -T postgres pg_dump -U postgres -d hive_metastore -Fc -f /tmp/p1_snapshot.dump
docker compose -p finedata-p1 cp postgres:/tmp/p1_snapshot.dump local-data/p1-backup/p1_snapshot/catalog.dump
docker compose -p finedata-p1 stop
```

Sur la même machine, restaurer en séquence dans un projet distinct. Le projet cible doit avoir des volumes neufs. Pour reprovisionner avec de nouveaux identifiants, préparer cinq fichiers séparés et définir `FINEDATA_SECRET_DIR` pour les commandes du projet cible. Conserver le même `FINEDATA_BACKUP_DIR` que pour la sauvegarde. Restaurer le catalogue avant de démarrer Hive afin que `schematool` valide le schéma restauré. `stop` préserve les deux volumes de la source.

```sh
docker compose -p finedata-p1-restore up -d --wait --wait-timeout 120 postgres
docker compose -p finedata-p1-restore run --rm --no-deps postgres-init
docker compose -p finedata-p1-restore cp local-data/p1-backup/p1_snapshot/catalog.dump postgres:/tmp/p1_snapshot.dump
docker compose -p finedata-p1-restore exec -T postgres pg_restore -U postgres --role=hive_metastore --no-owner --exit-on-error -d hive_metastore /tmp/p1_snapshot.dump
docker compose -p finedata-p1-restore up -d --wait --wait-timeout 300
docker compose -p finedata-p1-restore run --rm --no-deps qualification restore p1_snapshot
docker compose -p finedata-p1-restore run --rm --no-deps qualification verify p1_run1
docker compose -p finedata-p1-restore run --rm --no-deps qualification verify p1_run2
```

La procédure couvre les objets de qualification et les métadonnées Hive. Les identités RustFS sont reprovisionnées depuis les fichiers de secrets. Conserver la source et les sauvegardes jusqu’à validation. Pour arrêter un projet local, utiliser `docker compose stop`.
