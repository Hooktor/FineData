# Référence UX FineData

Le PDF `wireframes/data-sources.pdf` est la référence de départ fournie par l'utilisateur (7 pages, copie inchangée). Il couvre Data Sources : page 1 liste et filtres, page 2 formulaire SQL Server, page 3 test en cours, page 4 réussite, page 5 échec et assistance, page 6 première utilisation sans sources, page 7 recherche vide. Les noms et valeurs sont illustratifs. Vérifier le contenu avant publication publique.

Ne pas transformer la maquette en preuve de connexion. Les états réseau, TLS, authentification et ouverture de base ne sont renseignés que si vérifiables ; le pilote peut regrouper TLS/authentification, donc afficher « non isolable » plutôt qu'inventer. Sur modification d'un champ pertinent, invalider le test précédent. L'annulation et les délais doivent être réels. Les filtres et compteurs doivent être cohérents avec la liste et la pagination ; état TESTING distinct du dernier résultat.

### Personas de travail (hypothèses à valider)
- Data Engineer : connecter, explorer, configurer ingestion, diagnostiquer échec et contrôler l'intégrité.
- Analyste : découvrir un dataset validé, lancer requêtes SQL bornées, comparer les résultats.
- Administrateur local : configurer, installer, sauvegarder et superviser le service. Une personne peut assurer les trois rôles ; pas de RBAC complexe dans MVP.

### Parcours MVP
Data Sources → ajout/test → enregistrement → Source Explorer (schémas, tables, colonnes, preview) → configuration ingestion → Storage Jobs (progression et erreurs) → Storage (dataset/version/partitions) → SQL Explorer (catalogue et résultats) → Benchmarks. Les écrans après Data Sources restent à concevoir, pas encore wireframés. Extension Streaming/Integrity plus tard ou intégrée à la fiche job.

### Règles frontend
Utiliser Impeccable pour conception et revue ; conserver l'organisation fonctionnelle du PDF. Définir tokens de design, états, navigation, responsive desktop-first, focus visible, contrastes, labels, clavier, erreurs reliées aux champs, annonces de progression accessibles. Pas de tableaux fictifs hors fixtures explicitement marquées. Français cohérent avec wireframe (libellés modules anglais à confirmer). Contrats API générés ou types synchronisés ; composants modulaires, gestion chargement/erreur/empty ; aucun secret stocké dans localStorage. Les maquettes ne sont pas le code final.
