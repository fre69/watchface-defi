package com.defi.watchface;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.CapabilityInfo;
import com.google.android.gms.wearable.DataClient;
import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableListenerService;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

public class DataLayerListenerService extends WearableListenerService {

    private static final String TAG = "DefiDataLayer";
    /** Une notification du téléphone par élément : /notification/<clé encodée> */
    private static final String NOTIF_PREFIX = "/notification/";
    /**
     * Lecture d'une pièce jointe : tous les événements DataLayer passent par un
     * seul fil, une pièce pas encore arrivée (chemin cloud) bloquerait sans délai
     * les suppressions, les accusés et l'alarme suivante
     */
    private static final long ASSET_TIMEOUT_S = 5;
    /** Icône d'une alarme qui sonne : l'écran d'alarme ne l'attend pas plus */
    private static final long ALARM_ICON_TIMEOUT_S = 2;

    /** Accusés du téléphone : réponse rapide, bouton d'alarme, appui sur la tuile Raccourcis, réponse d'Assist */
    @Override
    public void onMessageReceived(MessageEvent event) {
        String path = event.getPath();
        if ((ReplySender.REPLY_PATH + "/ok").equals(path) || (ReplySender.ACTION_PATH + "/ok").equals(path))
            NotificationHolder.replyResult(true);
        else if ((ReplySender.REPLY_PATH + "/fail").equals(path) || (ReplySender.ACTION_PATH + "/fail").equals(path))
            NotificationHolder.replyResult(false);
        else if ((TileStore.ACTION_PATH + "/fail").equals(path))
            TileStore.actionFailed(this, new String(event.getData(), StandardCharsets.UTF_8));
        else if ((TileStore.CLIMATE_PATH + "/fail").equals(path))
            TileStore.climateFailed(this);
        else if ((TileStore.TODO_PATH + "/fail").equals(path))
            TileStore.todoFailed(this, new String(event.getData(), StandardCharsets.UTF_8));
        else if (AssistActivity.REPLY_PATH.equals(path))
            AssistActivity.onReply(event.getData());
    }

    /** Téléphone joignable ou non : témoin de lien coupé sur le cadran et les tuiles */
    @Override
    public void onCapabilityChanged(CapabilityInfo info) {
        if (!PhoneLink.CAPABILITY.equals(info.getName()))
            return;
        boolean wasDown = PhoneLink.isDown();
        PhoneLink.setReachable(!info.getNodes().isEmpty());
        // Les tuiles ne lisent le lien qu'en se redessinant : sans cela, le 📵 n'apparaît jamais
        if (PhoneLink.isDown() != wasDown)
            TileStore.linkChanged(this);
    }

    @Override
    public void onDataChanged(DataEventBuffer dataEvents) {
        for (DataEvent event : dataEvents) {
            String path = event.getDataItem().getUri().getPath();
            boolean notif = path != null && path.startsWith(NOTIF_PREFIX);
            String key = notif ? "phone:" + path.substring(NOTIF_PREFIX.length()) : null;

            // Notification lue ou effacée sur le téléphone : élément supprimé, la
            // montre la retire de sa file, sans allumer l'écran
            if (event.getType() == DataEvent.TYPE_DELETED) {
                if (notif) {
                    Log.d(TAG, "Notification removed on phone: " + key);
                    NotificationHolder.clearPending(key);
                    // Alarme arrêtée sur le téléphone (ou depuis la bulle) : fin de la vibration
                    if (!NotificationHolder.isAlarmShown())
                        AlarmVibrator.stop();
                }
                continue;
            }
            if (event.getType() != DataEvent.TYPE_CHANGED) continue;
            // Tuiles Raccourcis et Modèle : redessinées sans allumer l'écran
            if (TileStore.apply(this, event.getDataItem())) continue;
            // Météo et voiture de Home Assistant : affichées sans allumer l'écran
            if (HomeData.apply(this, event.getDataItem())) continue;
            // Battement de cœur du téléphone : témoin de lien coupé
            boolean wasDown = PhoneLink.isDown();
            if (PhoneLink.apply(event.getDataItem())) {
                if (PhoneLink.isDown() != wasDown)
                    TileStore.linkChanged(this);
                continue;
            }
            if (!notif) continue;

            DataMap map = DataMapItem.fromDataItem(event.getDataItem()).getDataMap();

            String appName = map.getString("appName", "");
            String title = map.getString("title", "");
            String text = map.getString("text", "");

            Log.d(TAG, "Received from phone: " + appName + " / " + title + " / " + text);

            // Alarme qui sonne : bulle ouverte d'office avec ses boutons, vibration,
            // écran allumé même en Ne pas déranger (une alarme le traverse)
            java.util.ArrayList<String> actions = map.getStringArrayList("actions");
            boolean alarm = map.getBoolean("alarm", false) && actions != null && !actions.isEmpty();
            Bitmap icon = loadAssetBitmap(map.getAsset("icon"),
                    alarm ? ALARM_ICON_TIMEOUT_S : ASSET_TIMEOUT_S);
            if (alarm) {
                NotificationHolder.setAlarm(key, appName, title, text, icon,
                        actions.toArray(new String[0]), path.substring(NOTIF_PREFIX.length()));
                ScreenWaker.wake(this, true);
                ScreenWaker.showWatchFace(this);
                AlarmVibrator.start(this);
                continue;
            }

            Bitmap picture = loadAssetBitmap(map.getAsset("picture"), ASSET_TIMEOUT_S);

            // Réponse possible : la bulle propose Oui / Non / OK / ✎ (envoyés par le téléphone)
            String replyId = map.getBoolean("canReply", false)
                    ? path.substring(NOTIF_PREFIX.length()) : null;
            // Heure du message (0 : téléphone ancien) : distingue une republication d'un
            // nouveau message au même texte
            long posted = map.getLong("posted", 0);
            boolean isNew = NotificationHolder.set(key, appName, title, text, icon, picture, null,
                    replyId, posted);
            // Les notifications OHealth (popup et vibration) sont coupées : la montre
            // signale seule les nouvelles, pas les doublons ni les republications
            // identiques, qui n'allument pas l'écran (rien de nouveau à voir ; le
            // cadran affiché se redessine de lui-même). Bulle 15 s, écran tenu autant, vibration
            if (isNew) {
                NotificationHolder.peek();
                ScreenWaker.wake(this, false, NotificationHolder.PEEK_DURATION_MS);
                ScreenWaker.buzz(this);
            }
        }
    }

    /** Image d'une pièce jointe, null si absente, illisible ou pas arrivée à temps */
    private Bitmap loadAssetBitmap(Asset asset, long timeoutS) {
        if (asset == null) return null;
        try {
            DataClient client = Wearable.getDataClient(this);
            DataClient.GetFdForAssetResponse r =
                    Tasks.await(client.getFdForAsset(asset), timeoutS, TimeUnit.SECONDS);
            // Flux et descripteur fermés aussitôt, pas au passage du ramasse-miettes
            try (InputStream is = r.getInputStream()) {
                return BitmapFactory.decodeStream(is);
            } finally {
                r.release();
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to load asset bitmap", e);
            return null;
        }
    }
}
