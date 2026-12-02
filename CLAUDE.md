# CLAUDE.md — Projet watchface-defi

## Contexte
Cadran personnalisé "myPersonnalCadran" pour **OnePlus Watch 2** (Wear OS 5 / Android 14 depuis la
mise à jour OnePlus — le projet a démarré sous Wear OS 4 —, écran rond 466x466px, 320 dpi = 233 dp).
Deux modules : `app` (montre : cadran, tuiles Home Assistant, Assist) et `mobile` (téléphone :
relais des notifications, lien avec Home Assistant, réglages). Le téléphone fait tout le travail
réseau ; la montre ne parle jamais à Home Assistant. Vue d'ensemble pour un humain : `README.md`.

## Architecture

### Approche : Java Canvas + Complications Wear OS
- **WFF (Watch Face Format XML) ne fonctionne PAS** sur OnePlus Watch 2 Wear OS 4 pour les cadrans tiers.
  Le moteur WFF du système n'intercepte pas les services tiers, provoquant un écran noir.
- Le cadran utilise `ListenableWatchFaceService` (API Java-friendly) de `androidx.wear.watchface`
  avec un `CanvasRenderer` pour le dessin et des `ComplicationSlots` pour les données.

### Données OHealth via Complications
Les données santé/météo viennent des **ComplicationProviders** de Heytap (OHealth) :

| Donnée | Provider | Slot ID |
|--------|----------|---------|
| Pas | `com.heytap.wearable.health/.complication.wearos.StepComplicationService` | 100 |
| Calories | `com.heytap.wearable.health/.complication.wearos.CaloriesComplicationService` | 101 |
| FC | `com.heytap.wearable.health/.complication.wearos.HeartRateComplicationService` | 102 |
| Météo | `com.heytap.wearable.weather/.complication.wearos.WeatherProviderService` | 103 |
| Batterie | Système (`DATA_SOURCE_WATCH_BATTERY`) | 104 |
| Température | `com.heytap.wearable.weather/.complication.wearos.TemperatureProviderService` | 105 |
| Activité | `com.heytap.wearable.health/.complication.wearos.DailyActivityComplicationService` | 106 |

**Important** : Les capteurs hardware (SensorManager) ne fonctionnent PAS en arrière-plan sur
l'OnePlus Watch 2 à cause de l'architecture bi-processeur (Snapdragon W5 + BES 2600 co-processeur).
Seules les apps OnePlus/OHealth ont accès au co-processeur. Les Complications sont le seul moyen
d'obtenir des données cohérentes avec OHealth.

### Notifications bridgées (téléphone → montre)
Les notifications bridgées via OHealth passent par le **co-processeur MCU (BES 2600)** et le SysUI OnePlus,
sans transiter par le `NotificationManager` Android. Le `NotificationListenerService` côté montre ne les voit pas.

**Solution** : module `mobile` (app compagnon téléphone) qui capture les notifs côté téléphone
et les envoie à la montre via la **Wearable DataLayer API** (`play-services-wearable`).
Détail (un élément DataLayer par notif, notifs sensibles, file `NotificationHolder`, bulle, lecture en entier, réponses rapides, test sans SMS, doublons, republications, vibration) : `.claude/rules/notifications.md`, chargée d'office en ouvrant un fichier des notifications ; la lire aussi avant de tester les notifications. ⚠️ Notifs sensibles : le rôle `COMPANION_DEVICE_WATCH` se redonne par adb après chaque désinstallation de l'appli du téléphone.

### Réveil du téléphone arrêté depuis la montre (17/11/2026)
Alarme de Google Horloge relayée et arrêtée depuis la montre (écran d'alarme, `AlarmVibrator`, mode coucher et sommeil profond qui coupent la vibration, alarme d'essai) : `.claude/rules/alarme-telephone.md`, chargée d'office avec `AlarmVibrator`, `NotificationHolder`, `ScreenWaker`… ; la lire aussi avant de tester une alarme.

### Débogage sans fil du téléphone gardé actif (`AdbWifiKeeper`, 25/11/2026)
Rétablit le débogage sans fil après un changement de Wi-Fi : `.claude/rules/adb-wifi-telephone.md`, chargée d'office avec `AdbWifiKeeper.java`. ⚠️ Jamais de nom de réseau dans le dépôt, qui est public.

### Témoin de lien téléphone coupé (`PhoneLink`)
📵 rouge quand les notifications ne peuvent plus arriver : `.claude/rules/lien-telephone.md`, chargée d'office avec `PhoneLink`, `HeartbeatReceiver`… ; la lire avant de tester une coupure (⚠️ Bluetooth perdu ≠ lien coupé).

### Données Home Assistant (téléphone → montre)
L'appli `mobile` garde un WebSocket ouvert vers Home Assistant (`HaLink`, jeton longue durée,
`subscribe_entities`) et relaie l'état à la montre par la DataLayer ; la montre ne parle jamais à HA
(moins de batterie, et ça tient même si Wear OS ferme une appli). Le `NotificationListenerService`,
que le système garde en vie, porte le lien ; reconnexion seule (coupure, réseau retrouvé).
- **URL et jeton** se saisissent dans l'appli du téléphone (préférences privées, `allowBackup=false`) :
  jamais dans le dépôt, qui est public. Sans `https://`, l'appli l'ajoute.
- Chemins `/ha/weather`, `/ha/car`, `/ha/agenda`, vigilance : `.claude/rules/ha-donnees-cadran.md`, chargée d'office avec `HaLink`, `HomeData`, `DefiWatchFaceService`.

### Tuiles et Assist Home Assistant (remplacent l'appli HA de la montre, 12/11/2026)
L'appli HA officielle de la montre ne sert plus : ses notifications ne marchent pas (OnePlus coupe son
processus écran éteint) et elle parle à HA par le Wi-Fi de la montre. Ses tuiles et son Assist sont
repris ici, sur le même principe que le reste : **le téléphone parle à HA, la montre jamais**.
Tableau des tuiles et de leurs chemins DataLayer, réglages des Raccourcis, Liste `todo`, Thermostat (Netatmo), icônes MDI, modèles, Assist : `.claude/rules/ha-tuiles-assist.md`, chargée d'office avec les tuiles, `TileStore`, `Todo*Activity`, `AssistActivity`, `HaLink`, `HaCommandService`, `MainActivity` et le manifeste de la montre. ⚠️ Une activité lancée depuis une tuile doit être `exported="true"` ; installer les deux APK ensemble quand le protocole montre ↔ téléphone change.

### Firmware de la montre
Enquête sur l'allumage de l'écran, le mode co-processeur, le mode intelligent, le sommeil profond, la veille en charge ou Google Fit (capteur de pas, batterie) : lire d'abord `docs/claude/firmware-montre.md`. ⚠️ Tout réglage qui ne survit pas à un redémarrage est perdu chaque matin (sommeil profond).

### Fichiers clés

**Module `app` (montre, Wear OS)** :
- `app/src/main/java/com/defi/watchface/DefiWatchFaceService.java` — Service + Renderer + Complications
- `app/src/main/java/com/defi/watchface/DataLayerListenerService.java` — Réception notifs DataLayer
- `app/src/main/java/com/defi/watchface/DefiNotificationListenerService.java` — Listener notifs locales
- `app/src/main/java/com/defi/watchface/NotificationHolder.java` — Données notification partagées
- `app/src/main/java/com/defi/watchface/ScreenWaker.java` — Allumage de l'écran à l'arrivée d'une notif
- `app/src/main/java/com/defi/watchface/HomeData.java` — Météo de la maison et dernière voiture reçues de HA
- `app/src/main/java/com/defi/watchface/PhoneLink.java` — Témoin de lien téléphone coupé
- `app/src/main/java/com/defi/watchface/ReplySender.java` / `ReplyActivity.java` — Réponses rapides depuis la bulle et boutons d'alarme
- `app/src/main/java/com/defi/watchface/AlarmVibrator.java` — Vibration pendant qu'une alarme du téléphone sonne
- `app/src/main/java/com/defi/watchface/TileStore.java` — Données des tuiles HA, appuis en attente, demande d'état frais
- `app/src/main/java/com/defi/watchface/ShortcutsTileService.java`, `TemplateTileService.java`,
  `ThermostatTileService.java`, `TodoTileService.java` — Tuiles Home Assistant
- `app/src/main/java/com/defi/watchface/TodoActivity.java` — Ajout et édition d'une tâche de la tuile Liste
- `app/src/main/java/com/defi/watchface/TodoListActivity.java` — Liste entière qui défile (« Tout voir »)
- `app/src/main/java/com/defi/watchface/AssistActivity.java` — Dialogue avec Assist (appli « Assist HA »,
  icône `res/drawable/ic_assist.xml` : rond bleu HA, `mdi:microphone-message`)
- `app/src/main/AndroidManifest.xml` — Déclaration des services
- `app/build.gradle` — Dépendances (watchface, watchface-guava, guava, play-services-wearable, tiles, protolayout)

**Module `mobile` (téléphone)** :
- `mobile/src/main/java/com/defi/watchface/mobile/PhoneNotificationListenerService.java` — Capture notifs + envoi DataLayer
- `mobile/src/main/java/com/defi/watchface/mobile/HaLink.java` — WebSocket Home Assistant + envoi DataLayer
- `mobile/src/main/java/com/defi/watchface/mobile/HeartbeatReceiver.java` — Battement de cœur vers la montre
- `mobile/src/main/java/com/defi/watchface/mobile/ReplyListenerService.java` — Exécution des réponses rapides et des boutons d'alarme
- `mobile/src/main/java/com/defi/watchface/mobile/HaCommandService.java` — Commandes des tuiles et d'Assist
- `mobile/src/main/java/com/defi/watchface/mobile/MdiIcons.java` — Icônes MDI des Raccourcis
- `mobile/src/main/java/com/defi/watchface/mobile/MainActivity.java` — Activation du listener, URL/jeton HA, réglage des tuiles, batterie
- `mobile/src/main/AndroidManifest.xml`
- `mobile/build.gradle`

**Design** :
- `design-reference/DESIGN_SPEC.md` — Spécifications couleurs et layout
- `design-reference/watchface-v4-mockup.jsx` — Mockup React du rendu cible

### Palette couleurs
Couleurs des zones du cadran : `.claude/rules/cadran-palette.md`, chargée d'office avec `DefiWatchFaceService.java` et `design-reference/`.

## Build & Deploy
Compiler, installer sur la montre ou le téléphone, ajouter une tuile au carrousel, capture d'écran de la montre, permissions et réglages adb après une installation neuve : lire d'abord `docs/claude/build-installation-adb.md`. ⚠️ Compiler par `.\gradlew.bat` (le script `gradlew` échoue sous Git Bash) ; `adb install -r` garde les permissions accordées.

## Configuration technique
- **Résolution écran** : 466x466 (détectée dynamiquement via `onSurfaceChanged`)
- **compileSdk** : 34
- **minSdk** : 33 (Wear OS 4)
- **Java** : 17 (Eclipse Adoptium)
- **Gradle** : 8.4
- **AGP** : 8.2.0
- **Tuiles** : `androidx.wear.tiles` 1.4.1, `androidx.wear.protolayout` 1.2.1 (images inline
  ARGB_8888 / RGB_565, `onTileEnterEvent`)
- **Téléphone** : minSdk 28, OkHttp 4.12 (WebSocket HA)

## Problèmes connus
- **Sommeil/Stress** : Pas de ComplicationProvider dédié trouvé sur la montre. `DailyActivityComplicationService` renvoie les pas au lieu de l'activité complète.
- **Popup notifications OHealth** : Impossible de désactiver les popups du SysUI OnePlus via ADB (`heads_up_notifications_enabled`, `notification_bubbles`). Le SysUI gère l'affichage directement depuis le MCU, indépendamment des réglages Android.
- **Fiche système par-dessus le cadran** : pour une notification *locale* à la montre, la SysUI
  affiche sa propre fiche (titre, texte, « Effacer ») quand l'écran s'allume. Les notifs du
  téléphone reçues par DataLayer n'ont pas de notification locale : c'est la bulle du cadran.

## Historique
Problèmes déjà résolus (complications Calories / Météo, notifications bridgées, allumage sans lever de poignet, appli HA de la montre) et pistes abandonnées (WFF, WallpaperService) : `docs/claude/historique.md`, à lire avant de rouvrir l'une d'elles.
