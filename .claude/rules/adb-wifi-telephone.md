---
paths:
  - "mobile/src/main/java/com/defi/watchface/mobile/AdbWifiKeeper.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/PhoneNotificationListenerService.java"
  - "mobile/src/main/AndroidManifest.xml"
---

# Débogage sans fil du téléphone gardé actif

> Sorti de CLAUDE.md le 02/12/2026. Chargée d'office avec `AdbWifiKeeper.java`.

### Débogage sans fil du téléphone gardé actif (`AdbWifiKeeper`, 25/11/2026)
Le téléphone bascule seul entre les deux Wi-Fi de la maison, et Android coupe le débogage sans fil à
chaque changement de réseau (`AdbDebuggingManager: Detected wifi network change. Disabling adbwifi`),
port 5555 compris. `AdbWifiKeeper` (lancé par `PhoneNotificationListenerService`) le rétablit
(`Settings.Global adb_wifi_enabled=1`) **seulement s'il était actif juste avant** (coupure à moins de
10 s d'un changement de réseau ; une coupure à la main reste une coupure) et sur un **réseau de
confiance** : un réseau où l'utilisateur active lui-même le débogage est appris (préférence privée
`adb_wifi` / `trusted_ssids`, jamais de nom de réseau dans le dépôt, qui est public).
- Permissions par adb : `pm grant com.defi.watchface.distance android.permission.WRITE_SECURE_SETTINGS`,
  puis `ACCESS_FINE_LOCATION` et `ACCESS_BACKGROUND_LOCATION` (sans elles, le nom du réseau est masqué).
  ⚠️ OxygenOS refuse `pm grant` (« user 2000 lacks GRANT_RUNTIME_PERMISSIONS ») tant que l'option
  développeur « Désactiver la surveillance des autorisations » n'est pas active. Elle ne sert qu'au
  moment du `pm grant` : recoupée ensuite, les permissions restent accordées (vérifié le 25/11/2026).
- Sans `WRITE_SECURE_SETTINGS`, il ne fait rien (journal `DefiAdbWifi`).
