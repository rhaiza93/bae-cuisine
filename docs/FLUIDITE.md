# Fluidité : objectif « zéro lag »

Le Monsieur Cuisine connect a un processeur modeste. Tout ce qui suit est une exigence, pas une option :
une version qui ne la respecte pas n'est pas livrée.

## Cibles mesurables

| Action | Cible |
|---|---|
| Toucher → réaction visible (bouton, carte, onglet) | < 50 ms |
| Ouvrir une fiche recette | < 150 ms, photo comprise |
| Défilement des listes et grilles (2 900 recettes) | 60 images/s, aucune saccade |
| Recherche (à chaque lettre) | < 30 ms |
| Commande au robot (pause, « c'est ajouté »…) → écran du téléphone à jour | < 300 ms |
| Démarrage de l'appli web sur le téléphone | affichage immédiat (liste en cache), mise à jour derrière |

## Mémoire : le robot n'a que 1 Go de RAM

Android 6 et les services Lidl en prennent déjà une bonne part. Budget ferme de Bae Cuisine :

| Partie | Budget | Comment |
|---|---|---|
| Interface (processus principal) | **≤ 60 Mo** | `largeHeap=false` (déjà le cas) ; vues Android classiques, pas de WebView |
| Pilotage moteur (processus `:machine`, déjà séparé) | ≤ 20 Mo | aucune image, aucune recette complète en mémoire |
| Serveur web pour le téléphone | ≤ 8 Mo | 3 fils de requêtes + 1 fil par flux en direct (4 au maximum, 2 par téléphone) ; fichiers de l’appli gardés compressés (~120 Ko), liste des recettes gardée compressée (~150 Ko) ; arrêté par défaut |
| Cache des vignettes | 12 Mo | LruCache ; vignettes 360 px décodées en RGB_565 (~250 Ko chacune) |
| Grande photo | 1 à la fois | décodée à la taille de l'écran (1280 × 800, RGB_565 ≈ 2 Mo), libérée en quittant la fiche |
| Index des recettes | ≈ 1 Mo | résumés seulement (titre, thème, cuisine, type, durée, arrêts) ; fiche complète lue en SQLite à l'ouverture |

Règles :

- **Pas de WebView sur le robot** : une WebView coûte 40 à 60 Mo. Les schémas animés sont redessinés en natif
  (vecteurs Android et `ValueAnimator`, joués seulement quand ils sont à l'écran).
- **Liste de recettes compressée sur disque** (`recettes.json.gz`, refaite quand le catalogue change) : le
  serveur l'envoie telle quelle au téléphone, sans la recompresser en mémoire à chaque demande.
- **Appli Lidl d'origine arrêtée** quand Bae Cuisine pilote le robot (elle libère sa mémoire) ; voir
  [ROBOT-PREPARATION.md](ROBOT-PREPARATION.md).
- **`onTrimMemory`** : vider le cache des vignettes dès qu'Android le demande.
- **Contrôle** : `adb shell dumpsys meminfo app.toque` après 10 minutes d'utilisation ; au-delà du budget, la
  version n'est pas livrée.

## Robot (appli Toque, vues Android classiques)

- **Photos locales et petites** : `tools/web-dev/vignettes.py` produit pour chaque recette une vignette carrée
  360 px (~15 Ko) et une grande photo 1080 px (~80 Ko) en WebP. Elles sont copiées sur le robot avec le pack
  de recettes. Jamais de téléchargement ni de décodage d'une photo pleine taille pendant l'affichage.
- **Cache mémoire des vignettes** (LruCache 12 Mo, voir le budget) et décodage hors du fil principal ; taille
  de décodage = taille affichée.
- **Classement précalculé** : thème, cuisine, type, nombre d'arrêts et mots-clés normalisés sont calculés à
  l'import et stockés en base (colonnes indexées). Aucune expression régulière à l'affichage.
- **Recherche** sur une colonne normalisée indexée (ou FTS4) ; résultat limité et paginé.
- **Listes** : `RecyclerView` (vues recyclées, identifiants stables, `setHasFixedSize`), jamais une
  `LinearLayout` remplie de 2 000 cartes.
- **État de la machine isolé** : la température, la vitesse et le minuteur ne mettent à jour que leurs propres
  `TextView` ; jamais de reconstruction de l'écran à chaque mesure.
- **Pas d'effets coûteux** : pas de flou ni d'ombres animées ; transitions courtes (150–250 ms) en translation
  et opacité uniquement.
- **Démarrage** : écran d'accueil affiché depuis la base locale, la synchro Lidl tourne ensuite en tâche de fond.

## Serveur web intégré (téléphone)

- **Flux en direct** `GET /api/events` (Server-Sent Events) : l'état est poussé dès qu'il change ; le
  téléphone n'attend pas la prochaine interrogation. Repli automatique sur `GET /api/state` chaque seconde.
- **Photos** : `GET /api/image/{id}` (vignette) et `?s=l` (grande), servies depuis le stockage local avec
  `Cache-Control: max-age=86400` : le téléphone ne les recharge pas plus d'une fois par jour (pas
  `immutable` : une photo remplacée par une synchro garde la même adresse).
- **Liste de recettes** gardée dans le téléphone (localStorage) : l'appli s'ouvre instantanément.
- **Fiche préchargée** dès que le doigt touche une carte.
- **Page Cuisson** mise à jour en place (chiffres, anneau, balance) : reconstruite seulement quand la phase
  ou l'étape change.

Tout cela est déjà en place dans l'appli web et le simulateur (`tools/web-dev/robot-simule.js`) ; le serveur
Kotlin du robot doit faire pareil.
