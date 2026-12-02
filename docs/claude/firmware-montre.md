# Firmware de la montre : allumage de l'écran, sommeil profond, Google Fit

> Sorti de CLAUDE.md le 02/12/2026. Comportement du système OnePlus relevé par adb et dans le code décompilé.

### Allumage de l'écran — ce que fait vraiment le firmware (vérifié le 2026-10-13, Wear OS 5)
Lu dans le code décompilé (`wear-services.jar`, `services.jar`, `HeyClockworkSysUi.apk`) et mesuré :
- **Un cadran tiers interdit le mode co-processeur** : la SysUI pose `Settings.Global bs_third_wf=1`,
  et `BmState` refuse alors de basculer l'écran vers le MCU. La montre reste en `BM_ANDROID_STATE`
  (`adb shell dumpsys bm.manager -ms`), écran éteint compris : c'est une veille Android ordinaire.
- **La SysUI n'allume l'écran pour une notification que si l'AOD est affiché ou si le MCU tient
  l'écran** (`ScreenWakeupController.requestWakeup`). Cadran tiers + AOD coupé ⇒ jamais : d'où la
  dépendance au lever de poignet.
- **Un WakeLock `SCREEN_BRIGHT | ACQUIRE_CAUSES_WAKEUP` fonctionne** (permission `WAKE_LOCK` seule) :
  `PowerGroup` reçoit `WAKE_REASON_APPLICATION` ; en mode MCU il appellerait même
  `BmManager.switchToAndroidIfNeeded`. `TURN_SCREEN_ON` n'est pas exigée
  (`REQUIRE_TURN_SCREEN_ON_PERMISSION` : `enableSinceTargetSdk=10000`).
- Lever de poignet : `Settings.Global ambient_tilt_to_wake` (0/1), surveillé en direct et synchronisé
  vers le MCU (`BmSettingsChioce`). Toucher pour réveiller : `Settings.System touch_to_wake_switch`.
  `secure doze_pulse_on_notifications` et `system enable_notification_without_tap_or_tilt` ne sont
  lus par aucun composant de la montre : sans effet.
- **Mode intelligent** : `Settings.System smart_mode_switch`, 1 = `SMART_MODE_BALANCE` (défaut),
  0 = `SMART_MODE_PERFORMANCE`. À 0, `BmManagerService.setSmartMode` coupe le mode BM du noyau
  (`BmSwitchUtil.setKernelBmMode(false)`), `noteGoToWatchFace` ne bascule jamais vers le MCU et la
  surveillance `BmStateWatchdog` s'arrête. À 1 avec notre cadran, cette surveillance retente la
  bascule toutes les 3 s et se la voit refuser (`frw: third wf or widget`). La ligne `high_pref` de
  `batterystats` (`HighPrefPowerCalculator`) n'est qu'un calcul : temps passé à 0 × 0,72 mA
  (`heytap.high_perf` du `power_profile.xml`), pas une mesure. ⚠️ **Le MCU a le dernier mot** :
  au démarrage, il renvoie sa valeur (`BmDataExchange.handDealMsg`, message 103) et Android
  l'écrit. Passé à 1 par adb le 23/11/2026, le réglage était revenu à 0 après le redémarrage du
  lendemain matin.
- **Sommeil profond** (`Settings.System device_deep_sleep=1`, `start_deep_sleep_time=21:00`,
  `over_deep_sleep_time=6:00`) : la montre **éteint Android** pour la nuit (`sys.boot.reason` =
  `shutdown,enter_deepin_sleep_mode`), le MCU seul tient l'écran, l'heure et la santé, comme en mode
  éco, puis Android **redémarre** à l'heure de fin. Pendant ce temps, ni cadran, ni notifications
  relayées, ni alarme du téléphone sur la montre. Tout réglage qui ne survit pas à un redémarrage
  (appops de Google Fit…) est perdu **chaque matin**.
- En charge (USB compris), la montre ne quitte jamais l'état Android (`frw: charging`) ; pour tester
  la veille sans débrancher : `adb shell dumpsys battery unplug` (puis `dumpsys battery reset`).

### Google Fit coupé sur la montre (2026-10-19)
Les services Google (`FitRecordingBroker`) tenaient le capteur de pas en continu, en doublon
d'OHealth (aucune appli Fit sur le téléphone). Reconnaissance d'activité retirée au niveau de l'UID,
effective au prochain redémarrage des services Google :
`adb shell appops set --uid com.google.android.gms ACTIVITY_RECOGNITION ignore` (rétablir : `allow`).
Vérifier ensuite que `dumpsys sensorservice` ne montre plus `LocalSensorAdapter` sur `Step_Sensor`.
⚠️ **Le blocage saute à chaque redémarrage de la montre, donc chaque matin à la sortie du sommeil
profond** (cf. « Allumage de l'écran ») ; constaté le 23/11/2026 : la permission de GMS est `SYSTEM_FIXED`, et Android recale le mode appops sur
la permission au démarrage. Le processus GMS, persistant, garde son abonnement tant qu'il n'est pas
relancé (`am kill` n'y fait rien). Après chaque redémarrage : remettre l'appops, puis
`adb shell am force-stop com.google.android.gms` (GMS repart seul ; la DataLayer est coupée quelques
secondes). Pas de solution durable sans root : `pm disable …/.fitness.service.recording.FitRecordingBroker`
est refusé (`Shell cannot change component state`, Android 14). Coût mesuré quand Fit tourne : ≈ 5 mAh/jour (surtout les
capteurs, 4,5), soit ≈ 4 % de la consommation quotidienne de la montre. Le reste de GMS (≈ 1,7 mAh)
n'est pas à couper : il porte la DataLayer (`Wear_Transport`), dont dépend tout le projet.
