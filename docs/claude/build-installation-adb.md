# Build, installation et commandes adb

> Sorti de CLAUDE.md le 02/12/2026. Après une désinstallation, voir aussi le rôle compagnon de montre (`.claude/rules/notifications.md`) et les permissions d'`AdbWifiKeeper` (`.claude/rules/adb-wifi-telephone.md`).

## Build & Deploy

```bash
# Build les deux modules : gradlew.bat (le script shell gradlew échoue sous Git Bash :
# « impossible de trouver la classe principale "-Xmx64m" »). Depuis PowerShell :
.\gradlew.bat :app:assembleDebug :mobile:assembleDebug

# Install montre (USB sur le socle ou adb Wi-Fi) : -r garde les permissions accordées
# (même clé de débogage du poste). Désinstaller seulement si la signature diffère.
adb -s <montre> install -r app/build/outputs/apk/debug/app-debug.apk

# Install téléphone (USB ou WiFi debug)
adb -s <phone-serial> install -r mobile/build/outputs/apk/debug/mobile-debug.apk

# Ajouter une tuile au carrousel sans passer par la montre (elle se place en tête)
adb shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation add-tile \
  --ecn component 'com.defi.watchface.distance/com.defi.watchface.ShortcutsTileService'
# (TemplateTileService\$Slot1…4, ThermostatTileService, TodoTileService)

# Screenshot montre
adb exec-out screencap -p > screenshot.png
```

## Commandes ADB (non disponibles dans les menus de la montre)

```bash
# --- PERMISSIONS (après une installation neuve ; install -r les garde) ---
# Notification listener (lecture des notifications pour le cadran)
adb shell cmd notification allow_listener com.defi.watchface.distance/com.defi.watchface.DefiNotificationListenerService

# Runtime permissions (complications OHealth : pas, calories, FC, etc.)
adb shell pm grant com.defi.watchface.distance android.permission.BODY_SENSORS
adb shell pm grant com.defi.watchface.distance android.permission.ACTIVITY_RECOGNITION
adb shell pm grant com.defi.watchface.distance com.google.android.wearable.permission.RECEIVE_COMPLICATION_DATA

# Vibration de l'alarme malgré le sommeil profond (AlarmVibrator réécrit vibrate_on)
adb shell appops set com.defi.watchface.distance WRITE_SETTINGS allow
# ... et malgré le mode coucher (AlarmVibrator remet Settings.Global bedtime_mode à 0)
adb shell pm grant com.defi.watchface.distance android.permission.WRITE_SECURE_SETTINGS

# --- RÉGLAGES MONTRE (options absentes des paramètres UI) ---
# ⚠️ heads_up_notifications_enabled / notification_bubbles : la SysUI OnePlus ne lit
# pas ces clés (vérifié dans HeyClockworkSysUi.apk), elles ne coupent aucun popup

# Lever de poignet : 0 = coupé (ScreenWaker allume l'écran sur notification), 1 = actif
adb shell settings put global ambient_tilt_to_wake 0

# Écran de charge plein écran (fenêtre SysUI.Charging de com.heytap.wearable.offload) :
# aucun réglage dans l'UI. Ce drapeau d'usine n'est lu que par ChargeManager.startCharge()
# (vérifié dans HeyOffload.apk) et ne bloque que cet écran. Rétablir : settings delete …
adb shell settings put global aging_test_systemui 1

# État de bascule écran Android / co-processeur (BM_ANDROID_STATE attendu avec ce cadran)
adb shell dumpsys bm.manager -ms
```
