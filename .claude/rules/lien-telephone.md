---
paths:
  - "app/src/main/java/com/defi/watchface/PhoneLink.java"
  - "app/src/main/java/com/defi/watchface/DataLayerListenerService.java"
  - "app/src/main/java/com/defi/watchface/TileStore.java"
  - "app/src/main/java/com/defi/watchface/DefiWatchFaceService.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/HeartbeatReceiver.java"
  - "mobile/src/main/res/values/wear.xml"
---

# Témoin de lien téléphone coupé

> Sorti de CLAUDE.md le 02/12/2026. Chargée d'office avec `PhoneLink`, `HeartbeatReceiver`, `wear.xml`…

### Témoin de lien téléphone coupé (`PhoneLink`)
📵 rouge à gauche du pourcentage de batterie quand les notifications ne peuvent plus arriver :
- **Téléphone injoignable** : l'appli `mobile` annonce la capability `defi_phone`
  (`res/values/wear.xml`) ; `DataLayerListenerService.onCapabilityChanged` suit les nœuds joignables.
  Téléphone sans cette capability (ancienne appli) : état inconnu, pas de témoin.
- **Appli du téléphone muette** : `HeartbeatReceiver` écrit `/phone/alive` toutes les 15 min
  (AlarmManager `setAndAllowWhileIdle` : un `Handler` ne compte pas le temps de veille profonde),
  sans urgence, seulement si l'écoute des notifications est branchée (sinon `requestRebind`).
  Plus d'1 h sans battement : témoin.
- ⚠️ **Bluetooth perdu ≠ lien coupé** (vérifié le 2026-10-19) : Wear OS rallume aussitôt le Wi-Fi
  de la montre (`svc wifi disable` n'y résiste pas) et la DataLayer passe par le cloud
  (`hops=2, isNearby=false`) ; une notif y est arrivée en 5 s. Le témoin ne s'allume que si aucun
  chemin ne reste. Test réel : mode avion sur le téléphone.
- ⚠️ `pm disable-user` de l'appli du téléphone retire son accès aux notifications, et la
  capability n'est pas retirée aussitôt. Rétablir l'accès :
  `adb shell cmd notification allow_listener com.defi.watchface.distance/com.defi.watchface.mobile.PhoneNotificationListenerService`
