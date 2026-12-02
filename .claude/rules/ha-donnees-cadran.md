---
paths:
  - "mobile/src/main/java/com/defi/watchface/mobile/HaLink.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/MainActivity.java"
  - "app/src/main/java/com/defi/watchface/HomeData.java"
  - "app/src/main/java/com/defi/watchface/DataLayerListenerService.java"
  - "app/src/main/java/com/defi/watchface/DefiWatchFaceService.java"
---

# Données Home Assistant affichées par le cadran

> Sorti de CLAUDE.md le 02/12/2026. Chargée d'office avec `HaLink`, `HomeData`, `DefiWatchFaceService`… Principe et règle du jeton : restés dans CLAUDE.md.

### Données Home Assistant (téléphone → montre)
- `/ha/weather` : station de la maison (`sensor.esp_meteo_*`, repli `weather.barcelonne`), ressenti,
  vent, pluie dans l'heure, vigilance Météo-France. Envoyé au plus toutes les 5 min (sauf changement
  de vigilance), au moins toutes les 30 min ; au-delà d'1 h sans envoi, le cadran revient à OHealth.
- `/ha/car` : photo Frigate `image.chemin_car` réduite à 320 px, légende `input_text.derniere_voiture`,
  présence `binary_sensor.chemin_car_occupancy` (cadre orange). Vignette affichée 24 h, appui = photo
  en grand 30 s. Vignette agrandie le 12/11/2026 (rayon 0,095 de l'écran, le plus grand cercle entre
  l'anneau des calories et l'heure) à la place d'une tuile Caméra (`camera.chemin_last_motion`),
  retirée : un instantané de caméra n'a ni état ni heure dans HA, et l'heure de capture n'est connue
  que pour les voitures (`input_text.derniere_voiture`), ce que la vignette montre déjà. Heure du passage : `lc` de l'entité, pas `lu` (le jeton de `entity_picture`, renouvelé
  toutes les 5 min, fait avancer `lu`).
- `/ha/agenda` : événements **du jour** de 6 agendas (`CALENDARS` dans `HaLink` : Nautile,
  Francois r, Famille, Gmail perso, Anniversaires, Jours fériés) par `calendar.get_events`
  (`return_response`) : l'état d'une entité `calendar.*` n'expose qu'un événement. Redemandé au
  changement d'un agenda, de jour, et toutes les 15 min ; envoyé seulement s'il change. Le cadran
  affiche, à la place de l'ancienne ligne FC, le rendez-vous en cours ou le prochain
  (« 16:30 Kiné »), sinon l'événement « journée entière » du jour ; la FC est montée tout en haut
- Couleurs de vigilance `#ffd600`/`#ff9100`/`#ff1744` et ordre des phénomènes : ceux de
  l'ancien capteur HA `sensor.montre_meteo` (retiré le 12/11/2026 avec sa tuile).
- La DataLayer garde le dernier élément de chaque chemin : `HomeData.load()` le relit au démarrage du cadran.
