---
paths:
  - "app/src/main/java/com/defi/watchface/TileStore.java"
  - "app/src/main/java/com/defi/watchface/ShortcutsTileService.java"
  - "app/src/main/java/com/defi/watchface/TemplateTileService.java"
  - "app/src/main/java/com/defi/watchface/ThermostatTileService.java"
  - "app/src/main/java/com/defi/watchface/TodoTileService.java"
  - "app/src/main/java/com/defi/watchface/TodoActivity.java"
  - "app/src/main/java/com/defi/watchface/TodoListActivity.java"
  - "app/src/main/java/com/defi/watchface/AssistActivity.java"
  - "app/src/main/AndroidManifest.xml"
  - "mobile/src/main/java/com/defi/watchface/mobile/HaLink.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/HaCommandService.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/MdiIcons.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/MainActivity.java"
  - "mobile/src/main/res/layout/activity_main.xml"
  - "mobile/src/main/assets/**"
---

# Tuiles et Assist Home Assistant — détail

> Sorti de CLAUDE.md le 02/12/2026. Chargée d'office avec les tuiles, `TileStore`, `Todo*Activity`, `AssistActivity`, `HaLink`, `HaCommandService`, `MdiIcons`, `MainActivity`, le manifeste de la montre.

### Tuiles et Assist Home Assistant (remplacent l'appli HA de la montre, 12/11/2026)
Un fork de l'appli HA a été essayé puis supprimé le 12/11/2026 : sa connexion manuelle depuis la
montre était cassée par PKCE (`Code verifier required`, correctif home-assistant/android#7775).

| Tuile (carrousel) | Service | Données (téléphone → montre) | Commande (montre → téléphone) |
|---|---|---|---|
| Raccourcis HA (13 entités + 🎤, rangées 3-4-3 jusqu'à 2-3-4-3-2, cercles de 44 dp au-delà de 8 ; à partir de 4 rangées, deux rangées décalées d'un demi-pas s'emboîtent sans écart, sinon le bord du rond rogne la première et la dernière) | `ShortcutsTileService` | `/ha/tiles` : état, nom, icône | `/ha/action` « entity_id », échec `/ha/action/fail` |
| Modèle HA 1 à 4 | `TemplateTileService$Slot1…4` | `/ha/template/1…4` | — |
| Thermostat HA | `ThermostatTileService` | `/ha/thermostat` | `/ha/climate` « + » / « - », échec `/ha/climate/fail` |
| Liste HA (entité `todo`) | `TodoTileService`, `TodoListActivity`, `TodoActivity` | `/ha/todo` : tâches à faire, 20 faites, nombre de faites | `/ha/todo` « check\|uncheck\|delete⏎uid », « add⏎texte », « rename⏎uid⏎texte », échec `/ha/todo/fail` |
| Assist (appli + 🎤) | `AssistActivity` | réponse `/ha/assist/reply` | `/ha/assist` « texte » |

- **Réglages dans l'appli du téléphone** (section « Tuiles de la montre ») : entités des Raccourcis
  (13 lignes « entité / nom court / pastille de couleur », ▲ ▼ pour changer l'ordre ; enregistrées
  dans une seule préférence `tile_entities`, `entity_id | nom | couleur` par ligne, lue par
  `HaLink.parseTileEntities`). Couleur (`HaLink.TILE_COLORS`) : fond d'une action ou d'une entité
  allumée, à la place du jaune ; **rouge = action sensible**, lancée seulement au second appui dans
  les 4 s (« Sûr ? », `TileStore.confirm`) ; son identifiant cliquable est `r:<entity_id>` (et non
  `e:`), pour que la confirmation tienne même dans un processus neuf, mémoire vide (redémarrage du
  matin) ; entités illisibles, tout bouton demande confirmation. Ex. : `script.urgence_montre | Urgence | rouge`, qui
  déclenche l'automatisation du bouton jaune 1 de la télécommande (`Q:\scripts.yaml`) ; un capteur
  (`binary_sensor`) ne s'actionne pas depuis la tuile ; l'icône vient de l'attribut `icon` de
  l'entité (cf. « Icônes » plus bas), d'où `icon: mdi:alarm-light` sur le script. Puis
  4 modèles (Jinja, ou un simple `sensor.x` dont l'attribut
  `texte` est affiché : `sensor.montre_imprimante`, `sensor.montre_ecole` de `template.yaml`), le `climate`
  et la liste `todo` (réglage absent : `todo.liste_de_francois_revillet`, `HaLink.DEFAULT_TODO` ;
  champ vidé : pas de liste). L'appli du téléphone est en thème sombre (`Theme.AppCompat`).
- **Liste** : l'état d'une entité `todo` n'est que le nombre de tâches à faire ; les tâches
  viennent de l'abonnement WebSocket `todo/item/subscribe` (liste entière renvoyée à chaque
  changement). Sur la tuile : ○ coche (appui confirmé par la nouvelle liste, contour bleu en
  attente, rouge si refusé), ✓ décoche, le texte ouvre `TodoActivity` (champ modifiable : clavier ou
  dictée du système ; 🗑 supprime au second appui), + ouvre directement la saisie du système.
  Tâches faites **masquées** : le bouton « ✓N » à côté du + les affiche jusqu'à ce qu'on quitte la
  tuile (`onTileLeaveEvent`). Une tuile ne défile pas : 4 lignes au plus (à 5, le + touchait le bas
  du rond) ; au-delà, « Tout voir » (et le titre) ouvre `TodoListActivity`, la liste entière qui
  défile, mêmes gestes, redessinée à chaque liste reçue (`TileStore.todoListener`).
  Services `todo.update_item` (`status`, `rename`), `todo.add_item`, `todo.remove_item`, la tâche
  désignée par son `uid`.
- ⚠️ **Une activité lancée depuis une tuile doit être `exported="true"`**, sinon le système refuse
  sans erreur visible (`ProtoTilesPlTileViewInstance: Activity constraints not met`).
- ⚠️ Le clavier plein écran de la montre annonce ✓ (`IME_ACTION_DONE`) **avant** de recopier le texte
  dans le champ (encore l'ancien 400 ms après) : `TodoActivity` enregistre à l'arrivée du texte
  (`TextWatcher`), repli au bout de 1,5 s (vérifié à la main le 16/11/2026). Un test par `adb shell input text` n'atteint jamais le
  champ (texte resté dans la zone du clavier) : tester le renommage à la main.
- **Rafraîchissement** : abonnements HA (`subscribe_entities`, `render_template` qui ne renvoie que
  quand le résultat change). Les changements partent **non urgents** (aucun réveil de la montre,
  livrés quand elle est éveillée). Quand une tuile s'affiche (`onTileEnterEvent`, au plus 1 fois / 5 s),
  la montre envoie `/ha/tiles/get` et le téléphone renvoie l'état en urgent (≈ 0,6 s mesuré), puis reste
  en direct 1 min ; 10 s après un appui aussi.
- **Appui** : la tuile attend le nouvel état (2,5 s au plus) avant de se redessiner ; contour bleu =
  appui pas encore confirmé, rouge = refusé. Bascule comme l'appli HA (`lock`/`unlock`,
  `cover.toggle`, `turn_on` des scènes et scripts, `press` des boutons, sinon `homeassistant.toggle`).
  Thermostat : appuis cumulés depuis la consigne demandée (`target_temp_step`, bornes min/max), gardée
  2,5 min ou jusqu'à ce que HA la relise : ⚠️ **Netatmo (`climate.cuisine`) ne relit le cloud qu'une
  fois par minute**, HA garde l'ancienne consigne jusque-là (un délai de 4 s faisait repartir chaque
  appui de l'ancienne valeur). Depuis le 16/11/2026, l'automatisation HA `netatmo_setpoint_webhook`
  applique la consigne dès le webhook Netatmo (≈ 2 s), que l'intégration ignore (cf. `Q:\CLAUDE.md`). Le téléphone renvoie aussitôt la consigne demandée (`requested`,
  affichée en bleu) ; refus de HA : retour à sa consigne. Une égalité vue **pendant** l'appel
  `set_temperature` ne confirme rien (`climateCallsInFlight`) : l'intégration Netatmo réécrit son
  ancienne consigne dans l'état juste avant de répondre.
- **Icônes** : attribut `icon` de l'entité (sinon icône par défaut du domaine, `MdiIcons.defaultIcon`),
  dessinée sur le téléphone avec la police MDI 7.4.47 (`mobile/src/main/assets/mdi.ttf`, Apache 2.0,
  table `mdi.txt` tirée du CSS de `@mdi/font`) dans la couleur de l'état, envoyée en PNG ; la montre
  la passe en ARGB_8888 brut pour la tuile.
- **Modèles** : HTML restreint des tuiles HA (`<b>`, `<big>`, `<small>`, `<font color>`, `<br>`) rendu en
  `Spannable` (`TemplateTileService.html`) : texte normal à la taille par défaut des tuiles (aucune
  imposée, ≈ 18 sp mesuré), `<big>` 20 sp comme l'appli HA ; `<small>` 16 sp, plus grand que dans
  l'appli HA (12,8 sp, illisible au poignet). Une ligne `<small>` doit rester courte (≈ 22 caractères)
  pour tenir dans le rond : le modèle la coupe par `<br>` (bus et délai de `sensor.montre_ecole`).
  `<p>` (ajout propre à la montre) sépare deux blocs d'un petit interligne : une ligne d'espace
  insécable en 8 sp, retour qui termine la ligne précédente compris (dans la police normale, il
  agrandirait cette ligne). Retours à la ligne gardés ;
  marges latérales étroites (une ligne comme « 274 dans ~16 min (17:37) » y tient).
- **Assist** : dictée du système (`RecognizerIntent`, Gboard en fr-FR) ; côté téléphone,
  `assist_pipeline/run` (étape `intent` seule) sur le **pipeline préféré** de HA, comme l'appli HA :
  son agent (« Assistant Maison » : commandes locales d'abord, puis Claude), sa langue. ⚠️ Pas
  `conversation/process` sans `agent_id` : il prend l'agent intégré de HA (phrases types, sans IA),
  qui ne suit pas le fil (« éteins-le » → « je ne connais pas cet appareil »). Réponse attendue 30 s. Dialogue : `conversation_id` gardé 5 min par le téléphone, historique gardé autant à
  l'écran ; écoute relancée seule quand HA attend une suite (`continue_conversation`). Boutons
  toujours visibles en bas : 🎤 écoute **dans la page** (`SpeechRecognizer`, permission
  `RECORD_AUDIO`, `<queries>` sur `android.speech.RecognitionService`), texte affiché pendant qu'on
  parle et envoyé dès qu'on se tait, sans l'écran de Gboard et son ✓ ; ✎ saisie du système
  (dictée ou clavier, modifiable avant envoi) pour corriger ; ↺ nouvelle conversation (écran vidé,
  `/ha/assist/new` : le téléphone oublie le `conversation_id`).
  Questions numérotées : la montre envoie « n⏎texte », le téléphone renvoie n en tête de la réponse,
  la montre ignore une réponse d'une autre question (en retard après le délai ou un ↺) ; après ↺,
  le téléphone ne rappelle plus la montre pour les pipelines en cours. ⚠️ Installer les deux APK
  ensemble : un ancien téléphone poserait « n⏎texte » tel quel à HA.
  `singleTask` : relancer Assist (tuile, bouton) reprend la page ouverte (`onNewIntent` → dictée)
  au lieu d'en empiler une nouvelle. ⚠️ **Jamais de filtre `ASSIST` / `VOICE_ASSIST`** (retiré le
  16/11/2026) : avec deux activités candidates, l'appui long sur le bouton ouvre un sélecteur à chaque
  fois, et Gemini (`com.google.android.wearable.assistant`, titulaire du rôle `ASSISTANT`) n'y figure
  pas. Assist HA se lance par le 🎤 des Raccourcis ou la liste des applis.
- Téléphone éteint ou sans réseau : les tuiles gardent la dernière valeur et affichent « 📵 »
  (`TileStore.linkChanged`, appelé quand `PhoneLink.isDown()` change, les redessine toutes).
- Lien HA côté téléphone : un affichage de tuile ou une commande relance aussitôt la connexion si
  aucun socket n'est ouvert (sans attendre le recul de 5 min), sauf après un jeton refusé. Un
  `entity_id` mal formé dans les réglages est écarté de `subscribe_entities` (HA refuserait tout
  l'abonnement) et signalé dans le statut de l'appli.
- ⚠️ **Toute lecture de la DataLayer a un délai** (`Tasks.await(…, 5 s)`) : les tuiles partagent un seul
  fil (`TileStore.BACKGROUND`), et une pièce jointe pas encore arrivée (l'image d'une ancienne tuile
  Caméra) les bloquait toutes, sans erreur.
- ⚠️ **Après une réinstallation**, le système garde un moment des liaisons mortes vers l'ancien
  processus (`dumpsys activity services` : `ConnectionRecord … DEAD`) : une tuile reste sur l'icône
  d'attente (« no valid tile data »). Elle revient d'elle-même en repassant dessus ; ce n'est pas un
  défaut de la tuile. `DefiTiles` journalise chaque tuile fournie ou en échec (`TileStore.logged`).
- Retirer une tuile sans la montre : même commande que l'ajout, `--es operation remove-tile`.
