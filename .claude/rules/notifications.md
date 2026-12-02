---
paths:
  - "app/src/main/java/com/defi/watchface/NotificationHolder.java"
  - "app/src/main/java/com/defi/watchface/DataLayerListenerService.java"
  - "app/src/main/java/com/defi/watchface/DefiNotificationListenerService.java"
  - "app/src/main/java/com/defi/watchface/NotificationReadActivity.java"
  - "app/src/main/java/com/defi/watchface/ReplyActivity.java"
  - "app/src/main/java/com/defi/watchface/ReplySender.java"
  - "app/src/main/java/com/defi/watchface/ScreenWaker.java"
  - "app/src/main/java/com/defi/watchface/DefiWatchFaceService.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/PhoneNotificationListenerService.java"
  - "mobile/src/main/java/com/defi/watchface/mobile/ReplyListenerService.java"
---

# Notifications bridgées — détail

> Sorti de CLAUDE.md le 02/12/2026. Chargée d'office en ouvrant un fichier des notifications (montre ou téléphone). Comportement du firmware (allumage de l'écran, sommeil profond) : `docs/claude/firmware-montre.md`.

### Notifications bridgées (téléphone → montre)
- La DataLayer envoie le contenu enrichi (titre, texte, picture), en **urgent** (`setUrgent()`)
- **Un élément DataLayer par notification** : `/notification/<clé sbn en Base64 URL>`, supprimé
  (`deleteDataItems`) quand la notif disparaît du téléphone ; la montre reçoit `TYPE_DELETED`.
  Un élément unique réécrit à chaque fois perdait des événements rapprochés (« Tout effacer »).
  `purgeStaleItems()` supprime au branchement de l'écoute les éléments de notifs disparues entre-temps
- ⚠️ **Notifications sensibles masquées** (Android 15+, téléphone sous Android 16) : l'assistant de
  notifications classe certaines notifs sensibles (`mSensitiveContent=true` dans `dumpsys notification
  --noredact`) : codes de vérification, mais aussi un SMS publicitaire ordinaire. Leur contenu est
  remplacé par « Contenu privé » pour tout écouteur sans `RECEIVE_SENSITIVE_NOTIFICATIONS`
  (`signature|role`). Notre appli la déclare et la reçoit du rôle compagnon de montre, qu'OHealth détient
  aussi : `adb shell cmd role add-role-holder android.app.role.COMPANION_DEVICE_WATCH
  com.defi.watchface.distance 0` (à refaire après une désinstallation). Vérifié le 24/11/2026 avec un
  faux code : texte complet sur la montre
- Conversations (MessagingStyle) : texte = **dernier message** de `EXTRA_MESSAGES` (auteur en
  préfixe dans un groupe) ; `EXTRA_TEXT` n'est souvent qu'un résumé ou le premier message
- Le cadran garde une **file** (`NotificationHolder`, la plus récente en tête, 20 au plus ; même clé
  = mise à jour qui remplace). **Pastille** à droite de l'heure (icône de la plus récente, nombre en
  attente) ; un appui sur la pastille ou l'heure ouvre la plus récente (bulle 60 s). Le bouton du
  bas est un **›** tant qu'il en reste (« +N » à droite) et passe à la suivante, puis un ✕
- **Bulle compacte** (26/11/2026) : heure en petit (38 px, déjà en grand sur le cadran), puis icône et nom de l'appli sur **une seule ligne**, puis
  le titre (tronqué « … ») ; le texte prend toute la hauteur restante jusqu'aux réponses rapides ou
  au bouton du bas (nombre de lignes calculé, 7 sans réponses, au lieu de 4), aligné à gauche **en épousant le rond** (`layoutRoundText` : chaque ligne commence sur le bord du cercle à sa hauteur et en prend la largeur ; « : ; ! ? » » jamais en début de ligne), terminé par « … »
- **Lecture en entier** (`NotificationReadActivity`) : la bulle coupe le texte, et un
  cadran ne reçoit que des appuis (un glissement ouvre la zone de notifications du système, jamais
  le défilement). Un appui sur la bulle d'une notification du téléphone, hors boutons, ouvre une page
  qui défile au doigt ou à la couronne (indicateur rond de Wear OS) : icône, appli, titre, image,
  texte complet, réponses rapides en bas ; glissement vers la droite = retour au cadran. Une notif
  locale garde l'ancien geste (ouvre son appli et ferme la bulle)
- **Réponses rapides** : si la notif du téléphone a une action « Répondre » à saisie libre
  (`WearableExtender` d'abord, sinon `actions`), `canReply=true` ; la bulle propose Oui / Non / OK / ✎
  (✎ = `ReplyActivity`, saisie du système via `androidx.wear:wear-input`). La montre envoie
  `/reply` (MessageClient : « id du chemin\ntexte ») ; `ReplyListenerService` (téléphone) remplit le
  `RemoteInput` et déclenche l'action, comme Android Auto, puis accuse `/reply/ok|fail`. Vérifié le
  2026-10-19 avec Messages (SMS). Une notif mise à jour dont le dernier message est le sien (sans
  `sender` ni `sender_person`) n'est pas relayée : c'est l'écho de sa réponse.
  Zones d'appui des réponses et du bouton › / ✕ coupées à mi-chemin (`replyCloseSplitY`) : un appui
  sur le haut de l'anneau envoyait « Non » ou « OK ». Vérifié le 01/12/2026, rien n'est parti
- **Tester la bulle sans SMS** : `notify.mobile_app_cph2609` avec `data: actions: [{action: REPLY}]`
  donne une notif avec réponses rapides, **à condition d'un canal d'importance haute**
  (`channel: Test montre`, `importance: high`). Sur le canal par défaut de l'appli HA (« general »,
  importance 2 = silencieuse), elle n'arrive pas à notre écoute : les notifs silencieuses ne lui
  sont pas livrées (aucun filtre dans le code ni dans `dumpsys notification`), elles ne réveillent
  donc jamais la montre. Le push HA peut aussi mettre plusieurs minutes à arriver
- Les petites icônes sont teintées en blanc côté téléphone (silhouettes : celle de Messages sortait
  noire sur noir), sauf une icône pleine (> 85 % opaque) gardée en couleurs : Google Horloge donne
  son icône d'appli, qui sortait en carré blanc
- **Doublons montre / téléphone** : une appli installée des deux côtés envoie le même message deux
  fois (WhatsApp, désinstallé de la montre le 2026-10-19 : les réponses rapides le remplacent). Même appli + titre + texte = une seule entrée,
  qui garde l'action de la copie locale (appui = WhatsApp de la montre) ; un doublon arrivé jusqu'à
  2 min après la lecture de son jumeau est absorbé. Effacer une copie retire l'entrée
- **Republication ≠ nouveau message** (01/12/2026) : le téléphone envoie `posted`, l'heure du
  dernier message (`time` du dernier élément de `EXTRA_MESSAGES`, sinon `when`), et ne renvoie pas
  une notif identique au dernier envoi (même contenu, même `posted`). Montre (`NotificationHolder.set`) :
  même clé et même contenu = republication tant que le message attend ou s'affiche, quel que soit
  `posted` (une appli qui reconstruit sa notif sans `setWhen` a un `when` neuf) ; une fois lu, même
  `posted` = republication sans limite d'âge, `posted` différent = nouveau message. Une republication
  est fusionnée sur place (la bulle garde son entrée) et n'allume pas l'écran
- Téléphone : envois, suppressions et purge passent par **un seul fil** (`SENDER`), dans l'ordre des
  événements (un envoi lent, avec photo, recréait l'élément d'une notif déjà annulée) ; la purge lit
  les éléments DataLayer avant les notifications actives
- Notification lue ou effacée (téléphone, ou notif locale de la montre) : retirée de la file
  **sans allumer l'écran**, et sa bulle se ferme si elle était affichée. Clés préfixées
  `phone:` / `local:`
- « Tout effacer » dans la zone de notifications **de la montre** : les notifs relayées par OHealth
  n'y sont pas des notifications Android (invisibles au listener de la montre), mais OHealth les
  efface aussi sur le téléphone, d'où la suppression DataLayer (vérifié le 2026-10-19 avec un SMS,
  moins d'1 s). Les notifs `cmd notification post` (paquet Shell) ne sont pas relayées par OHealth :
  inutilisables pour tester ce chemin
- `ScreenWaker` allume l'écran à la réception (sauf Ne pas déranger), ce qui permet de couper
  le lever de poignet
- **Message nouveau** (`NotificationHolder.set` renvoie faux pour un doublon absorbé ou une
  republication identique) : les notifications OHealth (popup et vibration) sont coupées depuis le
  24/11/2026, le cadran prend le relais. **Bulle ouverte d'elle-même 15 s** (`NotificationHolder.peek`,
  `PEEK_DURATION_MS`), écran tenu autant (`ScreenWaker.wake(ctx, false, 15 s)`) ; sans appui elle se
  referme et le message reste non lu, avec la pastille ; un appui en fait une bulle ouverte à la main
  (`confirmPeek`, 60 s). **Vibration** (`ScreenWaker.buzz`) : deux impulsions de 300 ms à pleine
  puissance (deux de 120 ms passaient inaperçues au poignet, 25/11/2026). ⚠️ Pas l'usage
  `NOTIFICATION` : les services Wear OS (`NotificationCollectorService`) suppriment en permanence les
  effets des notifications (`mListenersDisablingEffects` hint 2 dans `dumpsys notification`), la
  vibration est refusée (`ignored_app_ops`). Usage `COMMUNICATION_REQUEST`, Ne pas déranger vérifié
  par le code. Les notifs locales de la montre vibrent déjà par le système
