package com.defi.watchface.mobile;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Base64;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.DataClient;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemBuffer;
import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class PhoneNotificationListenerService extends NotificationListenerService {

    private static final String TAG = "DefiPhoneNotif";
    /**
     * Un élément DataLayer par notification (/notification/<clé>), supprimé quand
     * elle disparaît du téléphone : la montre reçoit chaque arrivée et chaque
     * effacement, même groupés (« Tout effacer »), sans qu'ils s'écrasent
     */
    private static final String NOTIF_PREFIX = "/notification/";
    /** Délai d'un appel à la DataLayer : le fil d'envoi est unique, il ne doit jamais rester bloqué */
    private static final long DATA_TIMEOUT_S = 30;

    /**
     * Un seul fil pour envois, suppressions et purge : chacun est attendu avant le suivant,
     * dans l'ordre des événements. Avec un fil par envoi, une mise à jour retardée (photo
     * à compresser) pouvait passer après la suivante, ou recréer l'élément d'une notif
     * déjà annulée : notification fantôme sur la montre
     */
    private static final ExecutorService SENDER = Executors.newSingleThreadExecutor();
    /**
     * Signature du dernier envoi par chemin d'élément (hors alarmes) : une appli qui republie
     * à l'identique (enfants d'un groupe, retour du réseau) ne réveille pas la montre.
     * Lu et écrit seulement sur SENDER
     */
    private static final Map<String, String> lastSent = new ConcurrentHashMap<>();

    /** Écoute branchée par le système : condition du battement de cœur vers la montre */
    private static volatile boolean connected = false;
    /** Écoute branchée, pour retrouver une notification au moment d'y répondre */
    private static volatile PhoneNotificationListenerService instance = null;

    static boolean isConnected() {
        return connected;
    }

    @Override
    public void onListenerConnected() {
        Log.d(TAG, "Phone notification listener connected");
        connected = true;
        instance = this;
        // Battement aussitôt (la montre retire le témoin de lien coupé), puis toutes les 15 min
        HeartbeatReceiver.send(this);
        HeartbeatReceiver.schedule(this);
        // Ce service, que le système garde en vie, porte aussi le lien Home Assistant
        HaLink.get(this).start();
        // Débogage sans fil rétabli après une bascule entre les Wi-Fi de la maison
        AdbWifiKeeper.start(this);
        purgeStaleItems();
    }

    @Override
    public void onListenerDisconnected() {
        Log.w(TAG, "Phone notification listener disconnected");
        connected = false;
        instance = null;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn.getPackageName().equals(getPackageName())) return;

        Notification notif = sbn.getNotification();
        // Alarme qui sonne : notification de service, mais relayée avec ses boutons
        boolean alarm = isRingingAlarm(notif);
        // Skip service notifications (music players, apps running in background...)
        // and group summaries (duplicates of the individual notifications)
        if (!alarm && (notif.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE
                | Notification.FLAG_NO_CLEAR | Notification.FLAG_GROUP_SUMMARY)) != 0) return;

        Bundle extras = notif.extras;
        // Mise à jour après sa propre réponse : pas de nouvelle notification
        if (lastMessageFromSelf(extras))
            return;

        // App name
        String appName = "";
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(sbn.getPackageName(), 0);
            appName = pm.getApplicationLabel(ai).toString();
        } catch (PackageManager.NameNotFoundException e) {
            appName = sbn.getPackageName();
        }

        // Title & text
        CharSequence t = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence txt = extras.getCharSequence(Notification.EXTRA_TEXT);
        String title = t != null ? t.toString() : "";
        String text = txt != null ? txt.toString().trim() : "";
        String message = lastMessage(extras);
        if (message != null)
            text = message;
        // « mar. 07:00 • Balayez pour arrêter » : la consigne vaut pour le téléphone
        int hint = text.indexOf(" • ");
        if (alarm && hint > 0)
            text = text.substring(0, hint);

        // Picture
        Bitmap picture = null;
        if (extras.containsKey(Notification.EXTRA_PICTURE)) {
            Object picObj = extras.get(Notification.EXTRA_PICTURE);
            if (picObj instanceof Bitmap) {
                picture = (Bitmap) picObj;
            }
        }

        // Skip empty notifications
        if (text.isEmpty() && picture == null) return;

        // Icon
        Bitmap iconBmp = null;
        Icon smallIcon = notif.getSmallIcon();
        if (smallIcon != null) {
            try {
                Drawable d = smallIcon.loadDrawable(this);
                if (d != null) {
                    iconBmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(iconBmp);
                    d.setBounds(0, 0, 48, 48);
                    // Petite icône = silhouette (seul l'alpha compte, Android la
                    // teinte) : sans teinte, celle de Messages sort noire sur noir
                    d.setTint(0xFFFFFFFF);
                    d.draw(c);
                    // Icône pleine (Google Horloge donne son icône d'appli) : teintée,
                    // ce serait un carré blanc ; gardée en couleurs
                    if (isOpaque(iconBmp)) {
                        iconBmp.eraseColor(0);
                        d.setTintList(null);
                        d.draw(c);
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to load icon", e);
            }
        }

        // Boutons de l'alarme (« Répéter », « Arrêter ») : la montre renvoie le choisi
        ArrayList<String> actions = null;
        if (alarm) {
            actions = new ArrayList<>();
            for (Notification.Action a : notif.actions)
                actions.add(a.title != null ? a.title.toString() : "");
        }

        Log.d(TAG, "Sending to watch: " + appName + " / " + title + " / " + text
                + " picture=" + (picture != null) + (alarm ? " alarm, category=" + notif.category
                + " channel=" + notif.getChannelId() + " actions=" + actions : ""));

        // Heure du message : distingue une republication (même heure) d'un nouveau message
        // au même texte (« ok » deux fois) ; 0 si inconnue
        long posted = lastMessageTime(extras);
        if (posted <= 0)
            posted = Math.max(0, notif.when);

        sendToWatch(sbn.getKey(), appName, title, text, iconBmp, picture,
                replyAction(notif) != null, actions, posted);
    }

    /**
     * Alarme (réveil) qui sonne : Google Horloge, canal « Firing », écran plein
     * (fullScreenIntent), boutons « Répéter » et « Arrêter ». Elle porte
     * FLAG_LOCAL_ONLY : OHealth ne la relaie pas à la montre, contrairement à
     * l'horloge OnePlus qu'il connaît. Un minuteur, en cours comme en sonnerie,
     * n'a pas d'écran plein (canal « Timers v2 », ni titre ni texte) : écarté
     */
    static boolean isRingingAlarm(Notification n) {
        return (Notification.CATEGORY_ALARM.equals(n.category) || "Firing".equals(n.getChannelId()))
                && n.fullScreenIntent != null
                && (n.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE
                        | Notification.FLAG_NO_CLEAR)) != 0
                && n.actions != null && n.actions.length > 0;
    }

    /**
     * Bouton choisi sur la montre pour une alarme qui sonne : son action est
     * déclenchée comme par un appui dans le volet du téléphone. Le libellé doit
     * correspondre (l'alarme a pu être remplacée entre-temps). false : alarme
     * arrêtée ou disparue, ou écoute débranchée
     */
    static boolean runAction(String key, int index, String title) {
        PhoneNotificationListenerService s = instance;
        if (s == null)
            return false;
        StatusBarNotification[] found = s.getActiveNotifications(new String[] { key });
        if (found == null || found.length == 0 || found[0] == null)
            return false;
        Notification.Action[] actions = found[0].getNotification().actions;
        if (actions == null || index < 0 || index >= actions.length
                || actions[index].actionIntent == null
                || !title.equals(String.valueOf(actions[index].title)))
            return false;
        try {
            actions[index].actionIntent.send();
            return true;
        } catch (PendingIntent.CanceledException e) {
            Log.w(TAG, "Alarm action cancelled", e);
            return false;
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        // Lue ou effacée sur le téléphone : la montre la retire de sa file (sans
        // élément envoyé pour cette clé, la suppression ne fait rien)
        if (sbn.getPackageName().equals(getPackageName())) return;
        deleteFromWatch(sbn.getKey());
    }

    /** Chemin DataLayer d'une notification : clé encodée, sans caractère réservé */
    static String itemPath(String key) {
        return NOTIF_PREFIX + Base64.encodeToString(key.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    /** Clé de la notification à partir de son chemin (envoyé par la montre pour répondre) */
    static String keyFromPathId(String id) {
        return new String(Base64.decode(id, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING),
                StandardCharsets.UTF_8);
    }

    /**
     * Action « Répondre » à saisie libre : celle destinée aux montres en
     * priorité (WearableExtender), sinon celle de la notification ; null : aucune
     */
    static Notification.Action replyAction(Notification n) {
        List<Notification.Action> candidates =
                new ArrayList<>(new Notification.WearableExtender(n).getActions());
        if (n.actions != null)
            candidates.addAll(Arrays.asList(n.actions));
        for (Notification.Action a : candidates) {
            RemoteInput[] inputs = a.getRemoteInputs();
            if (inputs == null || a.actionIntent == null)
                continue;
            for (RemoteInput r : inputs)
                if (r.getAllowFreeFormInput())
                    return a;
        }
        return null;
    }

    /**
     * Répond à une notification comme Android Auto ou une montre : texte placé
     * dans le RemoteInput de son action « Répondre », que l'appli d'origine
     * (Messages, WhatsApp…) envoie elle-même. false : notification disparue,
     * sans action de réponse, ou écoute débranchée
     */
    static boolean reply(String key, String text) {
        PhoneNotificationListenerService s = instance;
        if (s == null)
            return false;
        StatusBarNotification[] found = s.getActiveNotifications(new String[] { key });
        if (found == null || found.length == 0 || found[0] == null)
            return false;
        Notification.Action action = replyAction(found[0].getNotification());
        if (action == null)
            return false;
        Intent intent = new Intent();
        Bundle results = new Bundle();
        for (RemoteInput r : action.getRemoteInputs())
            results.putCharSequence(r.getResultKey(), text);
        RemoteInput.addResultsToIntent(action.getRemoteInputs(), intent, results);
        try {
            action.actionIntent.send(s, 0, intent);
            return true;
        } catch (PendingIntent.CanceledException e) {
            Log.w(TAG, "Reply action cancelled", e);
            return false;
        }
    }

    private static Uri itemUri(String key) {
        return new Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(itemPath(key)).build();
    }

    private void sendToWatch(String key, String appName, String title, String text,
                             Bitmap icon, Bitmap picture, boolean canReply,
                             ArrayList<String> actions, long posted) {
        SENDER.execute(() -> {
            try {
                String path = itemPath(key);
                // Republication identique (même heure de message connue) : rien à envoyer.
                // Heure inconnue : envoi comme avant, la montre départage. Alarmes à part
                String sig = null;
                if (actions == null && posted > 0) {
                    sig = appName + "|" + title + "|" + text + "|" + canReply + "|"
                            + (picture != null) + "|" + posted;
                    if (sig.equals(lastSent.get(path))) {
                        Log.d(TAG, "Same notification republished, not sent again");
                        return;
                    }
                }
                PutDataMapRequest mapRequest = PutDataMapRequest.create(path);
                mapRequest.getDataMap().putString("appName", appName);
                mapRequest.getDataMap().putString("title", title);
                mapRequest.getDataMap().putString("text", text);
                mapRequest.getDataMap().putBoolean("canReply", canReply);
                if (actions != null) {
                    // Alarme : sans horodatage, la même notification republiée ne
                    // change pas l'élément et ne relance pas la vibration
                    mapRequest.getDataMap().putBoolean("alarm", true);
                    mapRequest.getDataMap().putStringArrayList("actions", actions);
                } else {
                    mapRequest.getDataMap().putLong("timestamp", System.currentTimeMillis());
                    // Heure du message : la montre reconnaît une republication du même message
                    mapRequest.getDataMap().putLong("posted", posted);
                }

                if (icon != null) {
                    mapRequest.getDataMap().putAsset("icon", bitmapToAsset(icon, true));
                }
                if (picture != null) {
                    Bitmap scaled = scaleBitmap(picture, 200);
                    mapRequest.getDataMap().putAsset("picture", bitmapToAsset(scaled, false));
                }

                // Urgent : la montre allume son écran à la réception (lever de
                // poignet coupé) ; sans urgence, Google tolère 30 min de retard
                PutDataRequest request = mapRequest.asPutDataRequest();
                request.setUrgent();

                DataClient dataClient = Wearable.getDataClient(this);
                Tasks.await(dataClient.putDataItem(request), DATA_TIMEOUT_S, TimeUnit.SECONDS);
                if (sig != null)
                    lastSent.put(path, sig);
                else
                    lastSent.remove(path);
                Log.d(TAG, "DataItem sent to watch");
            } catch (Exception e) {
                Log.e(TAG, "Failed to send to watch", e);
            }
        });
    }

    /** Montre hors de portée : elle reçoit la suppression à la reconnexion */
    private void deleteFromWatch(String key) {
        SENDER.execute(() -> {
            String path = itemPath(key);
            // Notification revenue plus tard sous la même clé : nouvel envoi
            lastSent.remove(path);
            try {
                int n = Tasks.await(Wearable.getDataClient(this).deleteDataItems(itemUri(key)),
                        DATA_TIMEOUT_S, TimeUnit.SECONDS);
                if (n > 0)
                    Log.d(TAG, "Notification removed, deleted for watch: " + path);
            } catch (Exception e) {
                Log.w(TAG, "Failed to delete watch item", e);
            }
        });
    }

    /**
     * Supprime les éléments des notifications disparues pendant que l'écoute
     * était débranchée (processus tué), et l'ancien élément unique /notification
     */
    private void purgeStaleItems() {
        SENDER.execute(() -> {
            try {
                // Éléments d'abord, notifications actives ensuite : une notif arrivée entre
                // les deux lectures n'a pas encore d'élément, elle ne peut pas passer pour
                // périmée (dans l'autre ordre, la montre perdait un message non lu)
                DataClient dc = Wearable.getDataClient(this);
                Uri prefix = new Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME)
                        .path("/notification").build();
                List<Uri> items = new ArrayList<>();
                DataItemBuffer buffer = Tasks.await(dc.getDataItems(prefix, DataClient.FILTER_PREFIX),
                        DATA_TIMEOUT_S, TimeUnit.SECONDS);
                try {
                    for (DataItem item : buffer)
                        items.add(item.getUri());
                } finally {
                    buffer.release();
                }
                Set<String> active = new HashSet<>();
                StatusBarNotification[] sbns = getActiveNotifications();
                if (sbns != null)
                    for (StatusBarNotification sbn : sbns)
                        active.add(itemPath(sbn.getKey()));
                // Signatures des notifs disparues : une notif revenue sous la même clé repart
                lastSent.keySet().retainAll(active);
                int stale = 0;
                for (Uri uri : items) {
                    if (active.contains(uri.getPath()))
                        continue;
                    Tasks.await(dc.deleteDataItems(uri), DATA_TIMEOUT_S, TimeUnit.SECONDS);
                    stale++;
                }
                Log.d(TAG, "Stale watch items deleted: " + stale);
            } catch (Exception e) {
                Log.w(TAG, "Failed to purge watch items", e);
            }
        });
    }

    private Asset bitmapToAsset(Bitmap bitmap, boolean png) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (png) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos);
        } else {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 70, bos);
        }
        return Asset.createFromBytes(bos.toByteArray());
    }

    /** Plus de 85 % de pixels opaques : une image, pas une silhouette */
    private static boolean isOpaque(Bitmap bmp) {
        int[] px = new int[bmp.getWidth() * bmp.getHeight()];
        bmp.getPixels(px, 0, bmp.getWidth(), 0, 0, bmp.getWidth(), bmp.getHeight());
        int opaque = 0;
        for (int p : px)
            if ((p >>> 24) > 0xC0)
                opaque++;
        return opaque > px.length * 0.85f;
    }

    private Bitmap scaleBitmap(Bitmap src, int maxSize) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= maxSize && h <= maxSize) return src;
        float scale = Math.min((float) maxSize / w, (float) maxSize / h);
        return Bitmap.createScaledBitmap(src, (int) (w * scale), (int) (h * scale), true);
    }

    /**
     * Conversation (MessagingStyle) : le dernier message, préfixé de son auteur
     * dans un groupe. EXTRA_TEXT n'est souvent qu'un résumé (« 3 messages »)
     * ou le premier message. null : pas une conversation.
     */
    static String lastMessage(Bundle extras) {
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null || messages.length == 0
                || !(messages[messages.length - 1] instanceof Bundle))
            return null;
        Bundle last = (Bundle) messages[messages.length - 1];
        CharSequence text = last.getCharSequence("text");
        if (text == null)
            return null;
        CharSequence sender = last.getCharSequence("sender");
        Person person = last.getParcelable("sender_person");
        if (person != null && person.getName() != null)
            sender = person.getName();
        if (sender != null && extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION))
            return sender + " : " + text.toString().trim();
        return text.toString().trim();
    }

    /** Conversation (MessagingStyle) : heure du dernier message (« time »), 0 sinon */
    static long lastMessageTime(Bundle extras) {
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null || messages.length == 0
                || !(messages[messages.length - 1] instanceof Bundle))
            return 0;
        return ((Bundle) messages[messages.length - 1]).getLong("time", 0);
    }

    /**
     * Conversation dont le dernier message est le sien : la notification est
     * mise à jour après une réponse (depuis la bulle ou ailleurs). Rien de
     * nouveau à signaler. Un message de soi n'a ni sender ni sender_person.
     */
    static boolean lastMessageFromSelf(Bundle extras) {
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null || messages.length == 0
                || !(messages[messages.length - 1] instanceof Bundle))
            return false;
        Bundle last = (Bundle) messages[messages.length - 1];
        return last.getCharSequence("sender") == null && last.getParcelable("sender_person") == null;
    }
}
