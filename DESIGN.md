---
name: FineData
description: "Interface locale pour connecter des sources et explorer les données relationnelles."
colors:
  ink: "#192823"
  muted: "#53655b"
  paper: "#f6f7f3"
  white: "#fff"
  line: "#dbe2db"
  control-line: "#86968c"
  sidebar: "#142c29"
  side-text: "#b9d1c7"
  sidebar-selected: "#c1e3ce"
  sidebar-selected-text: "#172e25"
  accent: "#165b4b"
  accent-hover: "#104638"
  mint: "#e6f1ea"
  connected-text: "#23573c"
  success-text: "#215740"
  error: "#972d32"
  error-bg: "#fceeed"
  amber: "#805218"
  amber-bg: "#fbf3df"
  untested-text: "#43594b"
  untested-bg: "#edf1ed"
  focus: "#276f60"
typography:
  headline:
    fontFamily: "'Inter Variable', Inter, sans-serif"
    fontSize: "clamp(1.8rem, 3vw, 2.45rem)"
    fontWeight: 735
    lineHeight: 1.14
    letterSpacing: "-0.035em"
  title:
    fontFamily: "'Inter Variable', Inter, sans-serif"
    fontSize: "1.05rem"
    lineHeight: 1.35
    letterSpacing: "-0.015em"
  body:
    fontFamily: "'Inter Variable', Inter, sans-serif"
    fontSize: "14px"
    lineHeight: 1.5
  label:
    fontFamily: "'Inter Variable', Inter, sans-serif"
    fontSize: "0.85rem"
    fontWeight: 650
  technical:
    fontFamily: "ui-monospace, 'Cascadia Mono', Consolas, monospace"
    fontSize: "0.86rem"
rounded:
  control: "8px"
  field: "7px"
  surface: "12px"
  status: "20px"
  dot: "50%"
spacing:
  gap-control: "7px"
  gap-inline: "8px"
  gap-label: "5px"
  gap-fields: "12px"
  gap-explorer: "14px"
  gap-form: "19px"
components:
  button-primary:
    backgroundColor: "{colors.accent}"
    textColor: "{colors.white}"
    rounded: "{rounded.control}"
    padding: "7px 13px"
  button-primary-hover:
    backgroundColor: "{colors.accent-hover}"
  button-secondary:
    backgroundColor: "{colors.white}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "7px 13px"
  button-compact:
    padding: "5px 8px"
  text-field:
    backgroundColor: "{colors.white}"
    textColor: "{colors.ink}"
    rounded: "{rounded.field}"
    padding: "6px 9px"
  navigation-link:
    textColor: "{colors.side-text}"
    rounded: "{rounded.control}"
    padding: "8px 12px"
  navigation-link-selected:
    backgroundColor: "{colors.sidebar-selected}"
    textColor: "{colors.sidebar-selected-text}"
  status-connected:
    backgroundColor: "{colors.mint}"
    textColor: "{colors.connected-text}"
    rounded: "{rounded.status}"
    padding: "4px 8px"
  status-failed:
    backgroundColor: "{colors.error-bg}"
    textColor: "{colors.error}"
    rounded: "{rounded.status}"
    padding: "4px 8px"
  status-testing:
    backgroundColor: "{colors.amber-bg}"
    textColor: "{colors.amber}"
    rounded: "{rounded.status}"
    padding: "4px 8px"
  status-untested:
    backgroundColor: "{colors.untested-bg}"
    textColor: "{colors.untested-text}"
    rounded: "{rounded.status}"
    padding: "4px 8px"
  surface:
    backgroundColor: "{colors.white}"
    textColor: "{colors.ink}"
    rounded: "{rounded.surface}"
  diagnostic-success:
    backgroundColor: "{colors.mint}"
    textColor: "{colors.success-text}"
    rounded: "{rounded.control}"
    padding: "10px"
---

# Système de design FineData

## Overview

**Creative North Star: "Espace de travail local"**

La navigation vert profond situe l’utilisateur. Les surfaces blanches sur fond ivoire délimitent les formulaires, le catalogue et les tableaux. La densité permet de comparer les connexions et de repérer la prochaine action.

Le diagnostic rend le test de connexion lisible avec un résumé et le détail de chaque vérification. Les couleurs, les libellés et les icônes donnent des repères communs à la liste des sources et au formulaire.

**Key Characteristics:**

- Navigation vert profond et contenu clair.
- Surfaces plates, délimitées par des bordures fines.
- Valeurs techniques en chasse fixe et chiffres tabulaires.
- Diagnostic par étape avec libellé et état explicites.

## Colors

Le vert de l’action principale (`accent`) identifie la commande mise en avant. Il s’assombrit au survol (`accent-hover`). Le vert pâle de la navigation active (`sidebar-selected`) reste distinct du fond menthe (`mint`) des sélections du catalogue, des onglets actifs et des retours positifs.

Sur le fond ivoire (`paper`), l’encre (`ink`) porte le texte principal. Le vert grisé (`muted`) accompagne les indications secondaires et les dates. Les surfaces blanches (`white`) sont délimitées par un filet (`line`). La bordure des champs de saisie et de sélection utilise `control-line`. Sur la navigation sombre, le texte courant utilise `side-text`.

Les statuts de la liste reprennent le dernier test. Le vert indique une connexion réussie, l’ambre un test en cours et le rouge un échec. Le gris accompagne les sources jamais testées. La pastille et son libellé restent visibles à côté de la couleur de fond.

## Typography

Inter Variable sert aux titres, libellés et textes d’interface. Le titre de page s’adapte à la largeur de la fenêtre. Les sous-titres compacts délimitent les sections des formulaires et identifient les panneaux.

La chasse fixe distingue les adresses hôte et port, les noms qualifiés, les types SQL et les cellules de l’aperçu. Les chiffres tabulaires sont activés à la racine. Dans l’aperçu, les valeurs `NULL` apparaissent en italique et en texte secondaire.

## Layout

La navigation est fixée en haut de sa colonne pendant le défilement. Elle occupe 226 px par défaut. La page est centrée dans la colonne principale, avec une largeur maximale de 1 550 px et des marges intérieures latérales fluides (18 à 44 px). Le diagnostic se place à droite du formulaire. Le catalogue (220 px) précède le détail de la table.

| Largeur de fenêtre | Comportement |
| --- | --- |
| Jusqu’à 1 120 px | La navigation se resserre (181 px) et le diagnostic peut descendre à 246 px de large. |
| Jusqu’à 940 px | Le diagnostic passe sous le formulaire. La barre de recherche et de filtres peut revenir à la ligne. Le catalogue occupe 170 px. |
| Jusqu’à 700 px | La navigation passe en tête de page et ses liens s’enroulent. Les entrées à venir et le repère d’espace local sont masqués. Le catalogue passe au-dessus du détail et dispose les tables en grille. Les titres et actions de page s’empilent. |
| Jusqu’à 410 px | Les groupes de champs passent sur une colonne. La barre de filtres se resserre. |

Les tableaux défilent dans leur propre conteneur lorsque les colonnes dépassent la largeur disponible. Ce conteneur est nommé et accessible au clavier. À 700 px et en dessous, un message signale la possibilité de défiler pour lire toutes les colonnes. Les en-têtes restent sur une ligne. Les identifiants techniques peuvent revenir à la ligne.

## Elevation & Depth

Une bordure de 1 px délimite les panneaux et sépare les rangées. Le fond ivoire, les surfaces blanches et les en-têtes de tableau légèrement teintés établissent les niveaux. Seul le filtre segmenté actif reçoit une petite ombre.

## Shapes

Les panneaux utilisent le rayon de surface. Les boutons et bannières reprennent le rayon des commandes. Les champs du formulaire ont un rayon légèrement plus serré. Les statuts sont en forme de capsule avec une pastille ronde et les étapes du diagnostic ont un médaillon rond.

## Components

- **Boutons.** Le bouton principal est plein. Le bouton secondaire blanc porte un contour. Les actions de ligne utilisent la variante compacte. Un bouton désactivé est atténué.
- **Champs.** Le libellé précède la saisie. Une bordure rouge et un message local signalent un champ invalide. Le focus clavier est visible avec un anneau de 2 px décalé de 3 px. L’anneau entoure le conteneur de recherche et prend une teinte claire sur les liens de navigation.
- **Navigation et sélection.** Les liens de navigation associent une icône et un libellé. Le catalogue et les onglets reprennent le fond menthe sur la sélection. Les modules à venir sont représentés par du texte accompagné de la mention « À venir ».
- **Tableaux.** Les actions de connexion restent alignées en fin de ligne. L’explorateur conserve deux vues, « Colonnes » et « Aperçu des données ». L’aperçu affiche le nombre de lignes et signale un résultat limité quand l’API le précise. Le sélecteur qui règle le nombre maximal de lignes garde une largeur minimale de 4,5 rem.
- **Diagnostic.** La bannière annonce le résultat dans une région dynamique. Les vérifications suivent l’ordre « Joindre le serveur », « Sécuriser la connexion », « S’authentifier » et « Ouvrir la base ». Chaque ligne associe l’icône, le nom de l’étape, le message disponible et l’état renvoyé par le serveur, y compris « Ignoré » et « Non isolable ». La durée observée et la version du serveur apparaissent lorsqu’elles sont renseignées. L’indicateur de chargement cesse de tourner lorsque la réduction des animations est demandée.

## Do's and Don'ts

- Garder les libellés explicites à côté des couleurs et des pictogrammes d’état.
- Afficher les résultats et mesures que le serveur a effectivement renvoyés.
- Conserver le défilement dans le conteneur du tableau sur les écrans étroits.

Les valeurs ont été relevées dans `frontend/src/styles.css` et les composants Angular, puis comparées aux captures P2 de la liste des sources, du diagnostic réussi et de l’aperçu de l’explorateur sur ordinateur et mobile. Les rampes calculées du fichier compagnon servent à visualiser les couleurs dans Impeccable.
