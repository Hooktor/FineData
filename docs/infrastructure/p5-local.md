# FineData P5 en local

Docker Desktop doit utiliser des conteneurs Linux. Réutilisez le projet, le fichier d’environnement et le répertoire de secrets de P3. Les Compose, images et ports de la pile restent locaux.

```powershell
docker compose --env-file local-data/p3.env --profile demo --profile analytics up -d --build --wait --wait-timeout 300
```

Pour une installation neuve, le [guide P3](p3-local.md) décrit la préparation des secrets. Le parcours sur une base neuve reste non qualifié en P5. Ouvrez [FineData](http://127.0.0.1:4200/). Le [contrat OpenAPI](../api/openapi.yaml) est aussi accessible depuis la barre d’en-tête. Flyway applique V5 à la base technique et conserve les sources, jobs, publications et requêtes précédentes.

## Préparer une campagne de référence

Depuis la racine du dépôt, avec PowerShell sous Windows et le Docker de cette installation disponible sur le PATH.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File infra/qualification/Invoke-P5Benchmark.ps1 -Profile Small -Compact
```

Sous un environnement PowerShell qui autorise déjà les scripts locaux, exécutez directement `./infra/qualification/Invoke-P5Benchmark.ps1`. Passez `-Docker` avec le chemin du binaire si nécessaire. Le processus Windows isolé de l’exemple laisse la politique globale inchangée. Le script utilise `local-data/p3.env` et le secret de lecture `local-data/secrets/demo-sqlserver-reader` par défaut. Adaptez `-EnvFile` et `-SecretDir` aux fichiers de votre installation. En installation neuve, un fichier d’environnement vide ou un fichier local configuré peut être passé à `-EnvFile`.

Le script prépare la base dédiée, configure une source avec le compte limité en lecture si nécessaire, lance la campagne et échantillonne Docker. Les exports CSV, JSON et les échantillons restent dans `local-data/p5/`. Utilisez `-LaunchOnly` pour rendre la main après la mise en file, puis `-CampaignId <uuid>` avec le même `-Profile` pour reprendre le suivi et achever la vérification. Relancer avec `-Profile Medium` sélectionne le jeu suivant. Le sélecteur `-Compact` limite la matrice aux cinq scénarios de soutenance.

| Profil | Base isolée | Customer | Invoice | Payment |
|---|---|---:|---:|---:|
| Small | `FineDataBenchSmall` | 3 334 | 10 002 | 6 668 |
| Medium | `FineDataBenchMedium` | 33 334 | 100 002 | 66 668 |
| Large | `FineDataBenchLarge` | 333 334 | 1 000 002 | 666 668 |

Ces volumes découlent du générateur déterministe. Le seeder imprime les comptes réellement obtenus et la qualification vérifie `Invoice` à chaque exécution. Les dates de facturation suivent 180 jours calendaires et les statuts reproductibles conservent deux factures payées sur trois. Gardez les jeux dédiés figés pendant la mesure.

## API P5

| Route sous `/api/v1` | Résultat |
|---|---|
| GET `/dashboard/summary` | Compteurs persistés, octets des objets d’origine et activité récente |
| POST `/benchmarks` | Création d’un brouillon et identifiant de campagne |
| GET `/benchmarks` | Historique paginé |
| GET `/benchmarks/{id}` | Statut, progression, configuration et environnement |
| POST `/benchmarks/{id}/launch` | Mise en file asynchrone d’un brouillon |
| GET `/benchmarks/{id}/configurations` | Configurations dans leur ordre enregistré |
| GET `/benchmarks/{id}/results` | Mesures brutes, échauffements et exécutions partielles |
| GET `/benchmarks/{id}/compare` | Distribution des mesures et paires à un seul facteur |
| GET `/benchmarks/{id}/export?format=csv\|json` | CSV normalisé par mesure ou JSON complet |

Une campagne active au maximum. Une campagne échouée conserve ses mesures et ses identifiants d’ingestion. Examiner le job ou la publication avant de créer un nouveau brouillon. Après un arrêt de l’API, un brouillon ou une campagne en attente reste disponible. Une campagne interrompue passe en échec avec ses résultats partiels.

Pour la soutenance, suivre le [parcours de démonstration](../demo/soutenance.md) et ouvrir une campagne déjà terminée.
