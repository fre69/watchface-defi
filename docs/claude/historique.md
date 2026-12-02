# Problèmes résolus et pistes abandonnées

> Sorti de CLAUDE.md le 02/12/2026. « Allumage de l'écran » cité plus bas : `docs/claude/firmware-montre.md`.

## Problèmes résolus
- **Calories + Météo** : Résolu en ajoutant `<queries>` (visibilité packages Android 11+)
  et la permission `RECEIVE_COMPLICATION_DATA` dans le manifest. Les données remontent
  maintenant correctement via les ComplicationProviders OHealth.
- **Notifications bridgées** : Le `NotificationListenerService` côté montre ne reçoit pas
  les notifs bridgées via MCU/OHealth. Résolu avec un module `mobile` compagnon qui capture
  les notifs sur le téléphone et les envoie via Wearable DataLayer API.
- **Allumage de l'écran sans lever de poignet** : `ScreenWaker` (WakeLock `ACQUIRE_CAUSES_WAKEUP`)
  à l'arrivée d'une notification. L'ancien constat « WakeLock inopérant, AP coupé » (mars 2026,
  Wear OS 4) est faux sur Wear OS 5 : cf. « Allumage de l'écran » plus haut.
- **Appli Home Assistant de la montre** (12/11/2026) : notifications perdues (processus coupé écran
  éteint) et Wi-Fi de la montre allumé pour chaque échange. Remplacée par les tuiles et Assist de ce
  projet : appli désinstallée de la montre et appareil « montre » supprimé de HA. Un message urgent de la DataLayer réveille la
  montre en veille Android : les tuiles n'en reçoivent que quand on les regarde.

## Historique des tentatives
1. **WFF XML déclaratif** : ne fonctionne pas sur OnePlus Watch 2 (Wear OS 4 ne supporte pas WFF tiers)
2. **WallpaperService + Canvas brut** : fonctionne visuellement mais pas d'accès aux données OHealth
3. **ListenableWatchFaceService + Complications** : approche actuelle, données OHealth via le système de complications standard Wear OS
