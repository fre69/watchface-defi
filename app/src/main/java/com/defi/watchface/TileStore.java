package com.defi.watchface;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.wear.tiles.TileService;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemBuffer;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.SettableFuture;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Données des tuiles Home Assistant, relayées par l'appli du téléphone (HaLink) :
 * état des entités de la tuile Raccourcis (/ha/tiles) et texte des tuiles
 * Modèle 1 à 4 (/ha/template/1 à 4), Thermostat (/ha/thermostat), Liste (/ha/todo).
 * Le téléphone ne les envoie que quand elles changent ;
 * la montre ne parle jamais à Home Assistant.
 */
public final class TileStore {
    private static final String TAG = "DefiTiles";
    static final String TILES_PATH = "/ha/tiles";
    static final String TEMPLATE_PATH = "/ha/template/";
    static final int TEMPLATE_SLOTS = 4;
    static final String ACTION_PATH = "/ha/action";
    /** Une tuile s'affiche : le téléphone renvoie aussitôt l'état qu'il connaît */
    static final String TILES_GET_PATH = "/ha/tiles/get";
    static final String THERMOSTAT_PATH = "/ha/thermostat";
    static final String CLIMATE_PATH = "/ha/climate";
    /** Liste de tâches (DataLayer) et commandes de la tuile Liste (message) */
    static final String TODO_PATH = "/ha/todo";
    /** Échec d'un ajout, d'un renommage ou d'une suppression : signalé sur la tuile */
    private static final long TODO_ERROR_MS = 30_000L;
    /**
     * Délai maximal d'une lecture de la DataLayer : sans lui, une pièce jointe pas encore
     * arrivée bloque le fil des tuiles, et plus aucune tuile ne répond
     */
    private static final long AWAIT_S = 5;
    /** Icône illisible : pas de nouvelle lecture avant ce délai (chaque /ha/tiles la redemanderait) */
    private static final long ICON_RETRY_MS = 2 * 60_000L;
    /** Passages répétés d'une tuile à l'autre : une seule demande par période */
    private static final long REFRESH_MIN_INTERVAL_MS = 5_000L;

    /** Appui sans nouvel état reçu au-delà de ce délai : la tuile reprend l'état connu */
    static final long PENDING_MS = 5_000L;
    /** Attente du nouvel état avant de redessiner la tuile après un appui */
    static final long PRESS_WAIT_MS = 2_500L;

    public static final class Entity {
        public final String id;
        public final String name;
        public final String state;
        public final boolean active;
        public final boolean available;
        public final boolean stateless;
        /** Icône MDI dessinée par le téléphone (« mdi:pool|ffffffff »), vide si aucune */
        public final String iconKey;
        /** Couleur choisie dans l'appli du téléphone (« rouge »…), vide : celle de l'état */
        public final String color;

        Entity(DataMap m) {
            id = m.getString("id", "");
            name = m.getString("name", id);
            state = m.getString("state", "");
            active = m.getBoolean("active", false);
            available = m.getBoolean("available", false);
            stateless = m.getBoolean("stateless", false);
            iconKey = m.getString("iconKey", "");
            color = m.getString("color", "");
        }

        /** Rouge : action sensible (alerte), lancée seulement au second appui */
        public boolean needsConfirm() {
            return "rouge".equals(color);
        }
    }

    private static List<Entity> entities = Collections.emptyList();

    /** Icône prête pour la tuile : pixels ARGB_8888 bruts */
    public static final class Icon {
        public final int width;
        public final int height;
        public final byte[] argb;

        Icon(Bitmap bmp) {
            width = bmp.getWidth();
            height = bmp.getHeight();
            ByteBuffer buf = ByteBuffer.allocate(bmp.getByteCount());
            bmp.copyPixelsToBuffer(buf);
            argb = buf.array();
        }
    }

    /** Tuile Thermostat */
    public static final class Thermostat {
        public final String name;
        public final String action;
        public final double target;
        public final double current;
        public final boolean available;
        /** Consigne demandée, pas encore relue dans HA (Netatmo : jusqu'à 1 min) */
        public final boolean requested;

        Thermostat(DataMap m) {
            name = m.getString("name", "");
            action = m.getString("action", "");
            target = m.getDouble("target", Double.NaN);
            current = m.getDouble("current", Double.NaN);
            available = m.getBoolean("available", false);
            requested = m.getBoolean("requested", false);
        }
    }

    private static Thermostat thermostat;

    /** Tâche de la tuile Liste */
    public static final class TodoItem {
        public final String uid;
        public final String summary;
        public final boolean done;

        TodoItem(DataMap m) {
            uid = m.getString("uid", "");
            summary = m.getString("summary", "");
            done = m.getBoolean("done", false);
        }
    }

    /** Liste reçue : tâches à faire dans l'ordre, puis quelques tâches faites */
    public static final class Todo {
        public final String name;
        public final String error;
        public final boolean loaded;
        public final List<TodoItem> items;
        /** Tâches faites dans HA (la liste n'en porte que les 20 premières) */
        public final int doneCount;

        Todo(DataMap m) {
            name = m.getString("name", "");
            error = m.getString("error", "");
            loaded = m.getBoolean("loaded", false);
            List<TodoItem> list = new ArrayList<>();
            ArrayList<DataMap> maps = m.getDataMapArrayList("items");
            if (maps != null)
                for (DataMap e : maps)
                    list.add(new TodoItem(e));
            items = Collections.unmodifiableList(list);
            int done = 0;
            for (TodoItem it : list)
                if (it.done)
                    done++;
            doneCount = m.getInt("doneCount", done);
        }
    }

    private static Todo todo;
    /** Tuile Liste : tâches faites affichées (bouton ✓), masquées en quittant la tuile */
    static volatile boolean todoShowDone;
    /** Liste entière ouverte (TodoListActivity) : prévenue de chaque changement */
    static volatile Runnable todoListener;
    private static String todoErrorText = "";
    private static long todoErrorAt;
    private static long climatePressedAt;
    private static long climateFailedAt;
    private static long lastRefreshRequest;

    private static Map<String, Icon> icons = new HashMap<>();
    private static final String[] templates = { "", "", "", "" };
    private static boolean loaded;
    /** Bouton rouge touché une fois : entity_id → heure ; le second appui dans ce délai lance l'action */
    private static final Map<String, Long> armed = new HashMap<>();
    static final long CONFIRM_MS = 4_000L;
    /** Appuis en attente du nouvel état : entity_id → heure de l'appui */
    private static final Map<String, Long> pressed = new HashMap<>();
    /** Échecs signalés par le téléphone : entity_id → heure */
    private static final Map<String, Long> failed = new HashMap<>();
    /** Icônes illisibles : clé → heure de l'échec */
    private static final Map<String, Long> iconFailedAt = new HashMap<>();
    /** Attentes d'appui par tuile : seul un élément de cette tuile les libère */
    private static final Map<Class<? extends TileService>, List<SettableFuture<Void>>> waiters = new HashMap<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** Fil des lectures de la DataLayer pour les tuiles (jamais le fil principal) */
    static final Executor BACKGROUND = Executors.newSingleThreadExecutor();

    private TileStore() {
    }

    public static synchronized List<Entity> getEntities() {
        return entities;
    }

    /** Texte (HTML restreint) de la tuile Modèle n° slot, de 1 à 4 */
    public static synchronized String getTemplate(int slot) {
        return templates[slot - 1];
    }

    public static synchronized Map<String, Icon> getIcons() {
        return icons;
    }

    /** Version des ressources de la tuile : change quand le jeu d'icônes change */
    public static synchronized String iconsVersion() {
        return Integer.toHexString(new TreeMap<>(icons).keySet().hashCode());
    }

    /** Identifiant de ressource d'une icône (les clés contiennent « : » et « | ») */
    public static String iconResId(String key) {
        return "icon_" + Integer.toHexString(key.hashCode());
    }

    public static synchronized Thermostat getThermostat() {
        return thermostat;
    }

    public static synchronized Todo getTodo() {
        return todo;
    }

    /** Ajout, renommage ou suppression refusé récemment : texte à afficher, sinon null */
    public static synchronized String todoError() {
        return System.currentTimeMillis() - todoErrorAt < TODO_ERROR_MS ? todoErrorText : null;
    }

    /** Clé des appuis en attente pour une tâche (même table que les entités) */
    static String todoKey(String uid) {
        return "todo:" + uid;
    }

    /** + ou − pas encore confirmé par une nouvelle consigne */
    public static synchronized boolean isClimatePending() {
        return System.currentTimeMillis() - climatePressedAt < PENDING_MS;
    }

    public static synchronized boolean hasClimateFailed() {
        return System.currentTimeMillis() - climateFailedAt < PENDING_MS;
    }

    /** Appui en cours, pas encore confirmé par un nouvel état */
    public static synchronized boolean isPending(String id) {
        Long t = pressed.get(id);
        return t != null && System.currentTimeMillis() - t < PENDING_MS;
    }

    /** Premier appui sur un bouton rouge, en attente de confirmation */
    public static synchronized boolean isArmed(String id) {
        Long t = armed.get(id);
        return t != null && System.currentTimeMillis() - t < CONFIRM_MS;
    }

    /**
     * Appui sur un bouton rouge : true au second appui (l'action part, l'armement est
     * consommé), false au premier (la tuile affiche « Sûr ? » et se redessine sans au bout
     * du délai)
     */
    static boolean confirm(Context ctx, String id) {
        synchronized (TileStore.class) {
            if (isArmed(id)) {
                armed.remove(id);
                return true;
            }
            armed.put(id, System.currentTimeMillis());
        }
        Context app = ctx.getApplicationContext();
        main.postDelayed(() -> TileService.getUpdater(app).requestUpdate(ShortcutsTileService.class),
                CONFIRM_MS + 100);
        return false;
    }

    /** Échec signalé par le téléphone dans les 5 dernières secondes */
    public static synchronized boolean hasFailed(String id) {
        Long t = failed.get(id);
        return t != null && System.currentTimeMillis() - t < PENDING_MS;
    }

    /**
     * Relit les derniers éléments gardés par la DataLayer (montre redémarrée,
     * appli relancée) ; une seule fois. Bloquant : jamais sur le fil principal.
     */
    static void ensureLoaded(Context ctx) {
        synchronized (TileStore.class) {
            if (loaded)
                return;
            loaded = true;
        }
        long t0 = System.currentTimeMillis();
        try {
            DataItemBuffer items = Tasks.await(Wearable.getDataClient(ctx.getApplicationContext()).getDataItems(),
                    AWAIT_S, TimeUnit.SECONDS);
            try {
                for (DataItem item : items)
                    apply(ctx, item);
            } finally {
                items.release();
            }
        } catch (Exception e) {
            Log.w(TAG, "Lecture de la DataLayer impossible", e);
        }
        Log.d(TAG, "Données des tuiles relues en " + (System.currentTimeMillis() - t0) + " ms");
    }

    /** Applique un élément reçu ; false s'il ne concerne pas les tuiles */
    static boolean apply(Context ctx, DataItem item) {
        String path = item.getUri().getPath();
        if (TILES_PATH.equals(path)) {
            DataMap m = DataMapItem.fromDataItem(item).getDataMap();
            List<Entity> list = new ArrayList<>();
            Map<String, Icon> newIcons = new HashMap<>();
            Map<String, Icon> known = getIcons();
            // Une seule échéance pour toutes les icônes : 5 s par icône, en série, tenaient le
            // fil (celui des notifications quand l'élément arrive par onDataChanged) jusqu'à 65 s
            long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(AWAIT_S);
            ArrayList<DataMap> maps = m.getDataMapArrayList("entities");
            if (maps != null) {
                for (DataMap e : maps) {
                    Entity ent = new Entity(e);
                    list.add(ent);
                    if (ent.iconKey.isEmpty() || newIcons.containsKey(ent.iconKey))
                        continue;
                    // Icône déjà connue : réutilisée ; sinon lue dans l'élément (bloquant, hors fil principal)
                    Icon icon = known.get(ent.iconKey);
                    if (icon == null)
                        icon = loadIcon(ctx, ent.iconKey, e.getAsset("icon"), deadline);
                    if (icon != null)
                        newIcons.put(ent.iconKey, icon);
                }
            }
            synchronized (TileStore.class) {
                icons = newIcons;
                // Un état qui change confirme l'appui (scène, bouton : leur état est l'heure du dernier appui)
                for (Entity e : list) {
                    Entity old = find(entities, e.id);
                    if (old == null || !old.state.equals(e.state))
                        pressed.remove(e.id);
                }
                entities = list;
            }
            changed(ctx, ShortcutsTileService.class);
            return true;
        }
        if (THERMOSTAT_PATH.equals(path)) {
            Thermostat t = new Thermostat(DataMapItem.fromDataItem(item).getDataMap());
            synchronized (TileStore.class) {
                // Consigne changée : le + ou − est confirmé
                if (thermostat == null || thermostat.target != t.target)
                    climatePressedAt = 0;
                thermostat = t;
            }
            changed(ctx, ThermostatTileService.class);
            return true;
        }
        if (TODO_PATH.equals(path)) {
            Todo t = new Todo(DataMapItem.fromDataItem(item).getDataMap());
            synchronized (TileStore.class) {
                // Seule une tâche qui a changé confirme sa commande : le téléphone renvoie aussi
                // la liste inchangée quand une tuile s'affiche (/ha/tiles/get), ce qui libérait
                // un cochage pas encore pris en compte
                if (todo == null) {
                    pressed.keySet().removeIf(k -> k.startsWith("todo:"));
                } else {
                    Map<String, TodoItem> before = new HashMap<>();
                    for (TodoItem it : todo.items)
                        before.put(todoKey(it.uid), it);
                    Map<String, TodoItem> after = new HashMap<>();
                    for (TodoItem it : t.items)
                        after.put(todoKey(it.uid), it);
                    // Tâche disparue (supprimée, ou faite au-delà des 20 gardées), cochée ou
                    // décochée, renommée : la commande a abouti
                    pressed.keySet().removeIf(k -> {
                        if (!k.startsWith("todo:"))
                            return false;
                        TodoItem now = after.get(k), old = before.get(k);
                        return now == null || old == null || now.done != old.done
                                || !now.summary.equals(old.summary);
                    });
                }
                todo = t;
            }
            notifyTodo();
            changed(ctx, TodoTileService.class);
            return true;
        }
        if (path != null && path.startsWith(TEMPLATE_PATH)) {
            int slot;
            try {
                slot = Integer.parseInt(path.substring(TEMPLATE_PATH.length()));
            } catch (NumberFormatException e) {
                return true;
            }
            if (slot < 1 || slot > TEMPLATE_SLOTS)
                return true;
            String text = DataMapItem.fromDataItem(item).getDataMap().getString("text", "");
            synchronized (TileStore.class) {
                templates[slot - 1] = text;
            }
            changed(ctx, TemplateTileService.slotClass(slot));
            return true;
        }
        return false;
    }

    /**
     * Lit l'icône d'une entité avant l'échéance commune ; une icône en échec n'est pas relue
     * avant ICON_RETRY_MS. Bloquant : jamais sur le fil principal.
     */
    private static Icon loadIcon(Context ctx, String key, Asset asset, long deadline) {
        if (asset == null)
            return null;
        long now = System.currentTimeMillis();
        synchronized (TileStore.class) {
            Long t = iconFailedAt.get(key);
            if (t != null && now - t < ICON_RETRY_MS)
                return null;
        }
        long left = deadline - now;
        if (left <= 0)
            return null;
        Icon icon = null;
        try (InputStream is = Tasks.await(Wearable.getDataClient(ctx.getApplicationContext())
                .getFdForAsset(asset), left, TimeUnit.MILLISECONDS).getInputStream()) {
            Bitmap bmp = BitmapFactory.decodeStream(is);
            if (bmp != null)
                icon = new Icon(bmp.copy(Bitmap.Config.ARGB_8888, false));
        } catch (Exception e) {
            Log.w(TAG, "Icône illisible : " + key, e);
        }
        synchronized (TileStore.class) {
            if (icon != null)
                iconFailedAt.remove(key);
            else
                iconFailedAt.put(key, System.currentTimeMillis());
        }
        return icon;
    }

    /** Le téléphone n'a pas pu exécuter l'appui (Home Assistant injoignable, refus) */
    static void actionFailed(Context ctx, String id) {
        synchronized (TileStore.class) {
            pressed.remove(id);
            failed.put(id, System.currentTimeMillis());
        }
        changed(ctx, ShortcutsTileService.class);
        scheduleExpiry(ctx, ShortcutsTileService.class, PENDING_MS);
    }

    private static Entity find(List<Entity> list, String id) {
        for (Entity e : list)
            if (e.id.equals(id))
                return e;
        return null;
    }

    /**
     * Appui sur une entité de la tuile : l'envoie au téléphone et rend une
     * attente qui se termine au nouvel état, ou au bout de 2,5 s
     */
    static ListenableFuture<Void> press(Context ctx, String id) {
        synchronized (TileStore.class) {
            pressed.put(id, System.currentTimeMillis());
            failed.remove(id);
        }
        ListenableFuture<Void> f = awaitState(ShortcutsTileService.class);
        scheduleExpiry(ctx, ShortcutsTileService.class, PENDING_MS);
        Context app = ctx.getApplicationContext();
        sendToPhone(app, ACTION_PATH, id.getBytes(StandardCharsets.UTF_8), () -> actionFailed(app, id));
        return f;
    }

    /**
     * Tuile affichée (onTileEnterEvent) : demande l'état frais au téléphone. Le
     * téléphone n'envoie sinon les changements qu'en non urgent, sans réveiller
     * la montre ; la tuile se redessine à la réception
     */
    static void requestFresh(Context ctx) {
        synchronized (TileStore.class) {
            long now = System.currentTimeMillis();
            if (now - lastRefreshRequest < REFRESH_MIN_INTERVAL_MS)
                return;
            lastRefreshRequest = now;
        }
        sendToPhone(ctx.getApplicationContext(), TILES_GET_PATH, new byte[0], null);
    }

    /** + (1) ou − (-1) sur la tuile Thermostat ; attente de la nouvelle consigne */
    static ListenableFuture<Void> pressClimate(Context ctx, int direction) {
        synchronized (TileStore.class) {
            climatePressedAt = System.currentTimeMillis();
            climateFailedAt = 0;
        }
        ListenableFuture<Void> f = awaitState(ThermostatTileService.class);
        scheduleExpiry(ctx, ThermostatTileService.class, PENDING_MS);
        Context app = ctx.getApplicationContext();
        sendToPhone(app, CLIMATE_PATH, (direction < 0 ? "-" : "+").getBytes(StandardCharsets.UTF_8),
                () -> climateFailed(app));
        return f;
    }

    /**
     * Commande de la tuile Liste : « check » ou « uncheck » d'une tâche (la tuile attend
     * la nouvelle liste, 2,5 s au plus), « add », « rename », « delete » (écran d'édition,
     * qui n'attend rien : la tuile se redessine à l'arrivée de la liste)
     */
    static ListenableFuture<Void> todoCommand(Context ctx, String verb, String uid, String text) {
        StringBuilder cmd = new StringBuilder(verb).append('\n');
        cmd.append("add".equals(verb) ? text : uid);
        if ("rename".equals(verb))
            cmd.append('\n').append(text);
        synchronized (TileStore.class) {
            if (uid != null) {
                pressed.put(todoKey(uid), System.currentTimeMillis());
                failed.remove(todoKey(uid));
            }
        }
        ListenableFuture<Void> f = awaitState(TodoTileService.class);
        if (uid != null)
            scheduleExpiry(ctx, TodoTileService.class, PENDING_MS);
        Context app = ctx.getApplicationContext();
        String payload = cmd.toString();
        sendToPhone(app, TODO_PATH, payload.getBytes(StandardCharsets.UTF_8), () -> todoFailed(app, payload));
        return f;
    }

    /** Commande refusée (« verbe\nuid ou texte… ») : tâche cerclée de rouge ou message */
    static void todoFailed(Context ctx, String cmd) {
        String[] parts = cmd.split("\n", 3);
        String verb = parts[0], arg = parts.length > 1 ? parts[1] : "";
        synchronized (TileStore.class) {
            if ("check".equals(verb) || "uncheck".equals(verb)) {
                pressed.remove(todoKey(arg));
                failed.put(todoKey(arg), System.currentTimeMillis());
            } else {
                if (!"add".equals(verb))
                    pressed.remove(todoKey(arg));
                todoErrorText = "add".equals(verb) ? "« " + arg + " » non ajouté"
                        : "delete".equals(verb) ? "Suppression refusée" : "Modification refusée";
                todoErrorAt = System.currentTimeMillis();
            }
        }
        notifyTodo();
        changed(ctx, TodoTileService.class);
        // Contour rouge (5 s) ou message d'erreur (30 s) : effacés à l'échéance
        boolean box = "check".equals(verb) || "uncheck".equals(verb);
        scheduleExpiry(ctx, TodoTileService.class, box ? PENDING_MS : TODO_ERROR_MS);
    }

    private static void notifyTodo() {
        Runnable l = todoListener;
        if (l != null)
            l.run();
    }

    static void climateFailed(Context ctx) {
        synchronized (TileStore.class) {
            climatePressedAt = 0;
            climateFailedAt = System.currentTimeMillis();
        }
        changed(ctx, ThermostatTileService.class);
        scheduleExpiry(ctx, ThermostatTileService.class, PENDING_MS);
    }

    /**
     * Attente du nouvel état d'une tuile après un appui : libérée par un élément de cette
     * tuile (changed), ou au bout de PRESS_WAIT_MS
     */
    private static ListenableFuture<Void> awaitState(Class<? extends TileService> tile) {
        SettableFuture<Void> f = SettableFuture.create();
        synchronized (TileStore.class) {
            waiters.computeIfAbsent(tile, k -> new ArrayList<>()).add(f);
        }
        main.postDelayed(() -> {
            synchronized (TileStore.class) {
                List<SettableFuture<Void>> list = waiters.get(tile);
                if (list != null)
                    list.remove(f);
            }
            f.set(null);
        }, PRESS_WAIT_MS);
        return f;
    }

    /**
     * Redessine la tuile quand un contour bleu (en attente) ou rouge (refusé) arrive à
     * échéance : sans élément reçu, rien d'autre ne l'efface tant qu'on regarde la tuile
     */
    private static void scheduleExpiry(Context ctx, Class<? extends TileService> tile, long delayMs) {
        Context app = ctx.getApplicationContext();
        main.postDelayed(() -> {
            TileService.getUpdater(app).requestUpdate(tile);
            if (tile == TodoTileService.class)
                notifyTodo();
        }, delayMs + 100);
    }

    /**
     * Lien avec le téléphone perdu ou retrouvé (DataLayerListenerService) : redessine toutes
     * les tuiles et la liste ouverte, pour afficher ou retirer le 📵. Sans cela, une tuile
     * qu'on ne fait que regarder garde son rendu en cache, sans témoin.
     */
    public static void linkChanged(Context ctx) {
        Context app = ctx.getApplicationContext();
        TileService.getUpdater(app).requestUpdate(ShortcutsTileService.class);
        for (int slot = 1; slot <= TEMPLATE_SLOTS; slot++)
            TileService.getUpdater(app).requestUpdate(TemplateTileService.slotClass(slot));
        TileService.getUpdater(app).requestUpdate(ThermostatTileService.class);
        TileService.getUpdater(app).requestUpdate(TodoTileService.class);
        notifyTodo();
    }

    /** Message au téléphone ; onFail (peut être null) si aucun téléphone ne le reçoit */
    private static void sendToPhone(Context app, String path, byte[] payload, Runnable onFail) {
        new Thread(() -> {
            try {
                Set<Node> nodes = Tasks.await(Wearable.getCapabilityClient(app)
                        .getCapability(PhoneLink.CAPABILITY, CapabilityClient.FILTER_REACHABLE)).getNodes();
                if (nodes.isEmpty()) {
                    Log.w(TAG, "Téléphone injoignable : " + path + " non envoyé");
                    if (onFail != null)
                        onFail.run();
                    return;
                }
                for (Node n : nodes)
                    Tasks.await(Wearable.getMessageClient(app).sendMessage(n.getId(), path, payload));
            } catch (Exception e) {
                Log.w(TAG, path + " non envoyé", e);
                if (onFail != null)
                    onFail.run();
            }
        }).start();
    }

    /**
     * Journalise l'issue d'une demande de tuile : une exception dans la construction
     * d'une tuile ne laisse sinon qu'un « no valid tile data » côté système
     */
    static <T> ListenableFuture<T> logged(String tile, ListenableFuture<T> f) {
        Futures.addCallback(f, new FutureCallback<T>() {
            @Override
            public void onSuccess(T result) {
                Log.d(TAG, tile + " : tuile fournie");
            }

            @Override
            public void onFailure(Throwable t) {
                Log.e(TAG, tile + " : échec de la tuile", t);
            }
        }, MoreExecutors.directExecutor());
        return f;
    }

    /** Redessine la tuile et libère ses attentes d'appui (pas celles des autres tuiles) */
    private static void changed(Context ctx, Class<? extends TileService> tile) {
        List<SettableFuture<Void>> list;
        synchronized (TileStore.class) {
            list = waiters.remove(tile);
        }
        if (list != null)
            for (SettableFuture<Void> f : list)
                f.set(null);
        TileService.getUpdater(ctx.getApplicationContext()).requestUpdate(tile);
    }
}
