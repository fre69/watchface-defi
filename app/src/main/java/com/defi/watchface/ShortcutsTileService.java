package com.defi.watchface;

import static androidx.wear.protolayout.ColorBuilders.argb;
import static androidx.wear.protolayout.DimensionBuilders.dp;
import static androidx.wear.protolayout.DimensionBuilders.sp;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.wear.protolayout.ActionBuilders;
import androidx.wear.protolayout.LayoutElementBuilders;
import androidx.wear.protolayout.ModifiersBuilders;
import androidx.wear.protolayout.ResourceBuilders;
import androidx.wear.protolayout.TimelineBuilders;
import androidx.wear.tiles.EventBuilders;
import androidx.wear.tiles.RequestBuilders;
import androidx.wear.tiles.TileBuilders;
import androidx.wear.tiles.TileService;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Tuile Raccourcis : jusqu'à 13 entités Home Assistant avec leur état réel
 * (allumé en couleur), plus un bouton micro pour Assist, en rangées 3-3-3 ou 3-4-3,
 * puis sur 4 ou 5 rangées jusqu'à 2-3-4-3-2 (cercles plus petits au-delà de 8),
 * comme la tuile de l'appli Home Assistant. Un appui bascule
 * l'entité ; la tuile attend le nouvel état (au plus 2,5 s) avant de se
 * redessiner, et cercle de bleu une entité dont l'appui n'est pas confirmé.
 */
public class ShortcutsTileService extends TileService {

    private static final String CLICK_PREFIX = "e:";
    /** Entité rouge (action sensible) : toujours confirmée par un second appui */
    private static final String CLICK_SENSITIVE_PREFIX = "r:";
    private static final int MAX_ENTITIES = 13;
    /** Cercles de 50 dp jusqu'à 8 boutons, 44 dp au-delà (rangée de 4 au milieu) */
    private static final int CIRCLE_DP = 50;
    private static final int CIRCLE_SMALL_DP = 44;
    private static final int GAP_DP = 5;
    /** 4 rangées et plus : écart entre deux rangées alignées (les rangées décalées n'en ont pas) */
    private static final int GAP_TIGHT_DP = 3;
    /** Taille des cercles de la tuile en cours de construction */
    private int circleDp = CIRCLE_DP;

    private static final int C_ACTIVE = 0xFFFFC107;
    private static final int C_IDLE = 0xFF2A2A35;
    private static final int C_UNAVAILABLE = 0xFF141418;
    private static final int C_ACTION = 0xFF1E3A5F;
    private static final int C_PENDING = 0xFF66BBFF;
    private static final int C_FAILED = 0xFFFF4466;

    @NonNull
    @Override
    protected ListenableFuture<TileBuilders.Tile> onTileRequest(@NonNull RequestBuilders.TileRequest request) {
        String clicked = request.getCurrentState().getLastClickableId();
        boolean sensitive = clicked.startsWith(CLICK_SENSITIVE_PREFIX);
        if (sensitive || clicked.startsWith(CLICK_PREFIX)) {
            String id = clicked.substring(sensitive ? CLICK_SENSITIVE_PREFIX.length() : CLICK_PREFIX.length());
            // Hors du fil principal : un processus neuf (réinstallation, redémarrage du matin)
            // relit d'abord la DataLayer, sinon la tuile redessinée serait vide
            return TileStore.logged("Raccourcis", Futures.<TileBuilders.Tile>submitAsync(() -> {
                TileStore.ensureLoaded(this);
                // Bouton rouge : le premier appui demande confirmation, rien ne part. « r: »
                // le dit sans dépendre des entités en mémoire (vides dans un processus neuf) ;
                // « e: » d'une entité rouge vient d'une mise en page en cache plus ancienne
                // Entités illisibles (DataLayer muette) : on ne sait pas si le bouton est
                // rouge, confirmation par prudence
                boolean confirm = sensitive || TileStore.getEntities().isEmpty();
                if (!confirm)
                    for (TileStore.Entity e : TileStore.getEntities())
                        if (e.id.equals(id) && e.needsConfirm())
                            confirm = true;
                if (confirm && !TileStore.confirm(this, id))
                    return Futures.immediateFuture(tile());
                // Nouvel état attendu du téléphone avant de redessiner
                ListenableFuture<Void> wait = TileStore.press(this, id);
                return Futures.transform(wait, v -> tile(), MoreExecutors.directExecutor());
            }, TileStore.BACKGROUND));
        }
        // Premier affichage après un redémarrage : relire la DataLayer hors du fil principal
        return TileStore.logged("Raccourcis", Futures.submit(() -> {
            TileStore.ensureLoaded(this);
            return tile();
        }, TileStore.BACKGROUND));
    }

    /** Tuile affichée : état frais demandé au téléphone (redessin à la réception) */
    @Override
    protected void onTileEnterEvent(@NonNull EventBuilders.TileEnterEvent event) {
        Log.d("DefiTiles", "Tuile affichée : " + getClass().getSimpleName());
        TileStore.requestFresh(this);
    }

    @NonNull
    @Override
    protected ListenableFuture<ResourceBuilders.Resources> onTileResourcesRequest(
            @NonNull RequestBuilders.ResourcesRequest request) {
        // Icônes des entités, dessinées par le téléphone (pixels ARGB_8888)
        ResourceBuilders.Resources.Builder res = new ResourceBuilders.Resources.Builder()
                .setVersion(TileStore.iconsVersion());
        for (Map.Entry<String, TileStore.Icon> e : TileStore.getIcons().entrySet()) {
            TileStore.Icon icon = e.getValue();
            res.addIdToImageMapping(TileStore.iconResId(e.getKey()), new ResourceBuilders.ImageResource.Builder()
                    .setInlineResource(new ResourceBuilders.InlineImageResource.Builder()
                            .setData(icon.argb)
                            .setWidthPx(icon.width)
                            .setHeightPx(icon.height)
                            .setFormat(ResourceBuilders.IMAGE_FORMAT_ARGB_8888)
                            .build())
                    .build());
        }
        return Futures.immediateFuture(res.build());
    }

    private TileBuilders.Tile tile() {
        return new TileBuilders.Tile.Builder()
                .setResourcesVersion(TileStore.iconsVersion())
                // Aucun rafraîchissement périodique : le téléphone pousse chaque changement
                .setFreshnessIntervalMillis(0)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout()))
                .build();
    }

    private LayoutElementBuilders.LayoutElement layout() {
        List<TileStore.Entity> list = TileStore.getEntities();
        LayoutElementBuilders.Column.Builder col = new LayoutElementBuilders.Column.Builder();
        if (PhoneLink.isDown())
            col.addContent(text("📵 téléphone injoignable", 12, 0xFFFF4466, 1))
                    .addContent(spacer(6));
        int count = Math.min(list.size(), MAX_ENTITIES) + 1;
        circleDp = count > 8 ? CIRCLE_SMALL_DP : CIRCLE_DP;
        List<LayoutElementBuilders.LayoutElement> items = new ArrayList<>();
        for (int i = 0; i < Math.min(list.size(), MAX_ENTITIES); i++)
            items.add(button(list.get(i)));
        if (items.isEmpty())
            col.addContent(text("Raccourcis à régler dans l'appli du téléphone", 14, 0xFFAAAAAA, 3))
                    .addContent(spacer(GAP_DP));
        items.add(micButton());
        // Écran rond : rangées plus courtes en haut et en bas
        int[] rows = rowSizes(items.size());
        // 5 rangées (2-3-4-3-2) : 5 × 44 + 4 × 3 = 232 dp, la hauteur de l'écran, sans marge
        // 4 rangées et plus : sans marge, et sans écart entre deux rangées décalées d'un
        // demi-pas (nombres de cercles de parité différente) : leurs cercles s'emboîtent
        // (≈ 50 dp entre centres pour 44 de diamètre). 2-3-4-3-2 tient ainsi en 220 dp, sans
        // que le bord du rond rogne la rangée du haut ni celle du bas
        boolean tight = rows.length >= 4;
        int k = 0;
        for (int r = 0; r < rows.length; r++) {
            LayoutElementBuilders.Row.Builder row = new LayoutElementBuilders.Row.Builder();
            for (int i = 0; i < rows[r]; i++, k++) {
                if (i > 0)
                    row.addContent(new LayoutElementBuilders.Spacer.Builder().setWidth(dp(GAP_DP)).build());
                row.addContent(items.get(k));
            }
            if (r > 0) {
                boolean staggered = (rows[r] + rows[r - 1]) % 2 == 1;
                int vGap = !tight ? GAP_DP : staggered ? 0 : GAP_TIGHT_DP;
                if (vGap > 0)
                    col.addContent(spacer(vGap));
            }
            col.addContent(row.build());
        }
        return new LayoutElementBuilders.Box.Builder()
                .setWidth(androidx.wear.protolayout.DimensionBuilders.expand())
                .setHeight(androidx.wear.protolayout.DimensionBuilders.expand())
                // Écran rond : le texte ne doit pas toucher le bord
                .setModifiers(new ModifiersBuilders.Modifiers.Builder()
                        .setPadding(new ModifiersBuilders.Padding.Builder().setAll(dp(tight ? 0 : 20)).build())
                        .build())
                .addContent(col.build())
                .build();
    }

    /** Nombre de cercles par rangée pour n cercles (micro compris) */
    private static int[] rowSizes(int n) {
        switch (n) {
            // Au-delà de 10 : rangées courtes en haut et en bas, là où le rond est étroit ;
            // rangées voisines décalées autant que possible (emboîtées, cf. layout)
            case 14: return new int[] { 2, 3, 4, 3, 2 };
            case 13: return new int[] { 2, 3, 4, 3, 1 };
            case 12: return new int[] { 2, 3, 4, 3 };
            case 11: return new int[] { 3, 4, 3, 1 };
            case 10: return new int[] { 3, 4, 3 };
            case 9: return new int[] { 3, 3, 3 };
            case 8: return new int[] { 2, 3, 3 };
            case 7: return new int[] { 2, 3, 2 };
            case 6: return new int[] { 3, 3 };
            case 5: return new int[] { 2, 3 };
            case 4: return new int[] { 2, 2 };
            default: return new int[] { n };
        }
    }

    private LayoutElementBuilders.LayoutElement button(TileStore.Entity e) {
        int bg, fg = 0xFFFFFFFF;
        int custom = customColor(e.color);
        boolean armed = TileStore.isArmed(e.id);
        if (!e.available) {
            bg = C_UNAVAILABLE;
            fg = 0xFF666670;
        } else if (custom != 0 && (e.stateless || e.active)) {
            // Couleur choisie : fond d'une action, ou d'une entité allumée (à la place du jaune)
            bg = custom;
        } else if (e.stateless) {
            bg = C_ACTION;
        } else if (e.active) {
            bg = C_ACTIVE;
            fg = 0xFF000000;
        } else {
            bg = C_IDLE;
        }
        ModifiersBuilders.Modifiers.Builder mods = new ModifiersBuilders.Modifiers.Builder()
                .setBackground(new ModifiersBuilders.Background.Builder()
                        .setColor(argb(bg))
                        .setCorner(new ModifiersBuilders.Corner.Builder().setRadius(dp(circleDp / 2f)).build())
                        .build())
                .setClickable(new ModifiersBuilders.Clickable.Builder()
                        .setId((e.needsConfirm() ? CLICK_SENSITIVE_PREFIX : CLICK_PREFIX) + e.id)
                        .setOnClick(new ActionBuilders.LoadAction.Builder().build())
                        .build());
        // Bouton rouge touché une fois : contour blanc et « Sûr ? » jusqu'au second appui
        if (armed)
            mods.setBorder(new ModifiersBuilders.Border.Builder()
                    .setWidth(dp(3)).setColor(argb(0xFFFFFFFF)).build());
        // Appui pas encore confirmé (bleu) ou refusé (rouge) : l'état dessiné est incertain
        else if (TileStore.hasFailed(e.id) || TileStore.isPending(e.id))
            mods.setBorder(new ModifiersBuilders.Border.Builder()
                    .setWidth(dp(3))
                    .setColor(argb(TileStore.hasFailed(e.id) ? C_FAILED : C_PENDING))
                    .build());
        LayoutElementBuilders.LayoutElement content;
        if (armed) {
            content = text("Sûr ?", circleDp >= CIRCLE_DP ? 12 : 11, 0xFFFFFFFF, 1);
        } else if (!e.iconKey.isEmpty() && TileStore.getIcons().containsKey(e.iconKey)) {
            // Icône de l'entité, comme dans l'appli Home Assistant, et son nom en petit
            content = new LayoutElementBuilders.Column.Builder()
                    .addContent(new LayoutElementBuilders.Image.Builder()
                            .setResourceId(TileStore.iconResId(e.iconKey))
                            .setWidth(dp(circleDp >= CIRCLE_DP ? 24 : 21))
                            .setHeight(dp(circleDp >= CIRCLE_DP ? 24 : 21))
                            .build())
                    .addContent(text(e.name, circleDp >= CIRCLE_DP ? 8 : 7, fg, 1))
                    .build();
        } else {
            content = text(e.name, 10, fg, 2);
        }
        return new LayoutElementBuilders.Box.Builder()
                .setWidth(dp(circleDp))
                .setHeight(dp(circleDp))
                .setModifiers(mods.build())
                .addContent(content)
                .build();
    }

    /** Teintes des couleurs choisies dans l'appli du téléphone (mêmes que ses pastilles) */
    private static int customColor(String c) {
        switch (c) {
            case "rouge": return 0xFFC62828;
            case "orange": return 0xFFEF6C00;
            case "vert": return 0xFF2E7D32;
            case "bleu": return 0xFF1565C0;
            case "violet": return 0xFF6A1B9A;
            default: return 0;
        }
    }

    private LayoutElementBuilders.LayoutElement micButton() {
        return new LayoutElementBuilders.Box.Builder()
                .setWidth(dp(circleDp))
                .setHeight(dp(circleDp))
                .setModifiers(new ModifiersBuilders.Modifiers.Builder()
                        .setBackground(new ModifiersBuilders.Background.Builder()
                                .setColor(argb(0xFF3A2A55))
                                .setCorner(new ModifiersBuilders.Corner.Builder().setRadius(dp(circleDp / 2f)).build())
                                .build())
                        .setClickable(new ModifiersBuilders.Clickable.Builder()
                                .setId("assist")
                                .setOnClick(new ActionBuilders.LaunchAction.Builder()
                                        .setAndroidActivity(new ActionBuilders.AndroidActivity.Builder()
                                                .setPackageName(getPackageName())
                                                .setClassName(AssistActivity.class.getName())
                                                .build())
                                        .build())
                                .build())
                        .build())
                .addContent(text("🎤", 18, 0xFFFFFFFF, 1))
                .build();
    }

    static LayoutElementBuilders.Text text(String s, int size, int color, int maxLines) {
        return new LayoutElementBuilders.Text.Builder()
                .setText(s)
                .setMaxLines(maxLines)
                .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
                .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
                .setFontStyle(new LayoutElementBuilders.FontStyle.Builder()
                        .setSize(sp(size))
                        .setColor(argb(color))
                        .build())
                .build();
    }

    static LayoutElementBuilders.Spacer spacer(int heightDp) {
        return new LayoutElementBuilders.Spacer.Builder().setHeight(dp(heightDp)).build();
    }
}
