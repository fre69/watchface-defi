---
paths:
  - "app/src/main/java/com/defi/watchface/AlarmVibrator.java"
  - "app/src/main/java/com/defi/watchface/NotificationHolder.java"
  - "app/src/main/java/com/defi/watchface/ScreenWaker.java"
  - "app/src/main/java/com/defi/watchface/DataLayerListenerService.java"
  - "app/src/main/java/com/defi/watchface/DefiWatchFaceService.java"
  - "app/src/main/java/com/defi/watchface/ReplySender.java"
  - "app/src/main/java/com/defi/watchface/ReplyActivity.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/PhoneNotificationListenerService.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/ReplyListenerService.java"
---

# Alarme du téléphone arrêtée depuis la montre

> Sorti de CLAUDE.md le 02/12/2026. Chargée d'office avec les fichiers de l'alarme. Sommeil profond et mode co-processeur : `docs/claude/firmware-montre.md`.

### Réveil du téléphone arrêté depuis la montre (17/11/2026)
Le réveil est **Google Horloge** (`com.google.android.deskclock`), pour que les automatisations HA
puissent régler l'heure de l'alarme. OHealth n'en relaie pas la sonnerie, contrairement à l'horloge
OnePlus qu'il synchronise lui-même : la notification qui sonne porte **`FLAG_LOCAL_ONLY`** (« ne pas
envoyer aux montres »), qu'aucune autre appli ne peut retirer, et Google Horloge n'a pas de réglage pour ça.
- Notif qui sonne (relevée par `dumpsys notification --noredact`) : canal `Firing`, catégorie `alarm`,
  `fullScreenIntent`, drapeaux `NO_CLEAR|FOREGROUND_SERVICE|LOCAL_ONLY`, actions `[Répéter, Arrêter]`,
  texte « mar. 07:00 • Balayez pour arrêter » (coupé avant « • »). L'« Alarme à venir » (canal
  `Upcoming Alarms v2`, action « Ignorer l'alarme ») est une notif ordinaire, relayée comme les autres.
- `PhoneNotificationListenerService.isRingingAlarm` la laisse passer malgré le filtre des notifs de
  service, et l'envoie avec `alarm=true` et `actions` (libellés), **sans horodatage** (republiée à
  l'identique, elle ne relance rien). Le `fullScreenIntent` écarte les **minuteurs** (canal `Timers v2`,
  ni titre ni texte, actions Arrêter / Ajouter 1 min) : un minuteur en cours ne doit pas faire vibrer.
- Montre : `NotificationHolder.setAlarm` ouvre aussitôt un **écran d'alarme** (heure en gros, nom de
  l'alarme, un seul gros bouton « Arrêter ») ; **tout l'écran** est le bouton (demande de François :
  au réveil, pas de précision), « Répéter » n'est pas proposé (`getStopIndex` : Arrêter / Stop /
  Ignorer…, sinon le dernier). Écran tenu 15 min au plus (Google Horloge coupe seule à 10 min).
  `AlarmVibrator` vibre en usage `ALARM` (passe Ne pas déranger) et **tient l'écran allumé** (WakeLock
  `defi:alarm`) jusqu'au premier appui, à l'arrêt, ou 1 min (choix de François : plus long coûte trop
  de batterie) ; `ScreenWaker.wake(ctx, true)` allume même en Ne pas déranger. Au début, **5 s du son
  d'alarme de la montre** (`RingtoneManager.TYPE_ALARM`, usage `ALARM` : flux alarme, que le mode
  silencieux ne coupe pas), créé et arrêté sur le fil principal : le fil de la DataLayer disparaît
  ensuite (« Handler on a dead thread » à l'arrêt).
- ⚠️ **Le mode coucher OnePlus coupe aussi toute vibration** (`Settings.Global bedtime_mode=1`, ou
  `zen_mode=1`) : `VibratorManagerService.shouldVibrateAlways` ne laisse passer que sa liste blanche
  (`com.heytap.wearable.clock`, `.health`, `.heartrate`, `.sports`, `.relax`, `android`…), alarme
  comprise (`ignored_for_settings` le 25/11/2026 à 6:25 avec `vibrate_on=1`). `AlarmVibrator` quitte le
  mode coucher à l'alarme : `adb shell pm grant com.defi.watchface.distance
  android.permission.WRITE_SECURE_SETTINGS` (sinon journal `DefiAlarm` : « WRITE_SECURE_SETTINGS
  refusée »). Ne pas déranger (`zen_mode`) n'est pas levé : à éviter la nuit si l'alarme doit vibrer
- ⚠️ Le service de vibration relit les réglages **de façon asynchrone** : une vibration demandée 8 ms
  après les avoir rétablis est encore refusée. `AlarmVibrator` attend 500 ms (`SETTINGS_SETTLE_MS`)
  quand il a dû changer un réglage. Vérifié le 25/11/2026 : mode coucher et `vibrate_on=0` simulés,
  alarme vibrée 500 ms après
- ⚠️ **Le sommeil profond coupe les vibrations au réveil** : au redémarrage de 6:00,
  `DeepinSleepManager` passe `Settings.System vibrate_on` à 0 tant qu'il croit l'utilisateur endormi,
  et le service de vibration refuse alors tout, alarme comprise (`ignored_for_settings` dans
  `dumpsys vibrator_manager`, constaté le 24/11/2026 à 6:30). `AlarmVibrator` le remet à 1 à l'arrivée
  de l'alarme, et de nouveau s'il est recoupé. Il faut l'accès spécial « modifier les paramètres
  système » : `adb shell appops set com.defi.watchface.distance WRITE_SETTINGS allow` (sinon journal
  `DefiAlarm` : « accès WRITE_SETTINGS refusé »). Vérifié le 24/11/2026 avec `vibrate_on=0`.
- Régler une alarme d'essai sans toucher le téléphone : `notify.mobile_app_cph2609` avec
  `message: command_activity`, `intent_package_name: com.google.android.deskclock`,
  `intent_action: android.intent.action.SET_ALARM`, `intent_extras:
  android.intent.extra.alarm.HOUR:9,android.intent.extra.alarm.MINUTES:43,android.intent.extra.alarm.MESSAGE:Test,android.intent.extra.alarm.SKIP_UI:true`
  (même appel que l'automatisation du réveil d'école, `Q:\automations.yaml`).
- Appui : `/action` « id du chemin\nrang\nlibellé » ; `ReplyListenerService` vérifie le libellé et
  envoie le `PendingIntent` de l'action, accuse `/action/ok|fail` (échec : « Réessayer »). L'arrêt
  supprime la notif, donc l'élément DataLayer, ce qui ferme l'écran. Vérifié le 17/11/2026 : arrêt
  par un appui hors du bouton, notif disparue du téléphone en moins d'1 s. L'arrêt ne touche que
  l'alarme qui sonne : deux alarmes à 3 min d'écart, la première arrêtée depuis la montre, la
  seconde a sonné (vérifié le 01/12/2026). Les alarmes ponctuelles réglées par `SET_ALARM` sont
  supprimées de Google Horloge une fois arrêtées ; l'intent `DISMISS_ALARM` n'agit pas sur une
  alarme qui ne sonne pas encore (supprimer une alarme d'essai : par l'écran de l'appli).
- L'écran d'alarme vit dans le **cadran** : si une tuile ou une appli est affichée,
  `ScreenWaker.showWatchFace` ramène le cadran par l'intent de la touche accueil (`MAIN`/`HOME`
  avec l'extra **`android.intent.extra.FROM_HOME_KEY`** : sans lui, la SysUI, dont les tuiles font
  partie, reçoit l'intent et reste sur la tuile). Le lancement depuis l'arrière-plan est accepté
  (`BAL_ALLOW_PERMISSION process allowed by token` : la DataLayer livre ses événements avec un jeton).
  Vérifié le 17/11/2026, montre sur une tuile.
- Tester sans attendre : `am start -a android.intent.action.SET_ALARM --ei android.intent.extra.alarm.HOUR 7
  --ei android.intent.extra.alarm.MINUTES 0 --es android.intent.extra.alarm.MESSAGE "'Test'"
  --ez android.intent.extra.alarm.SKIP_UI true -p com.google.android.deskclock` sur le téléphone ;
  arrêt de secours : `am start -a android.intent.action.DISMISS_ALARM --es
  android.intent.extra.alarm.SEARCH_MODE android.label --es android.intent.extra.alarm.MESSAGE "'Test'"`.
