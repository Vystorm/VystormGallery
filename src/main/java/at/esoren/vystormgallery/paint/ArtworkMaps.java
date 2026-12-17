package at.esoren.vystormgallery.paint;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

/**
 * One Bukkit map per artwork. The vanilla renderer is removed and an {@link ArtworkRenderer} draws from the store, so
 * every copy of the map in every frame shows the artwork as it is now. It is attached again at start (for every stored
 * map id) and whenever the server loads such a map ({@code MapInitializeEvent}), like Vystorm Snapshot does for photos.
 * <p>
 * Facts this relies on (read in the Paper 1.20.6, Purpur 26.3 and Spigot 26.2 server code): a map canvas pixel that
 * changes marks the changed rectangle of that map dirty for everyone who sees it, and the next update packet carries only
 * that rectangle; frames send map updates every 10 ticks (Paper: {@code maps.item-frame-cursor-update-interval}); Paper
 * calls the renderer only when something is dirty or every 5th update. So changes are pushed into the canvas right
 * away (outside render), and the painter additionally gets {@code Player#sendMap} (the full map) for quick feedback.
 * <p>
 * Server thread only.
 */
final class ArtworkMaps {
    /** What a canvas currently shows. */
    enum Shown { PICTURE, PUBLISHED, HIDDEN, PENDING, DELETED, NOTHING }

    private final ArtworkStore store;
    private final Predicate<Player> moderator;
    private final BooleanSupplier approvalRequired;
    private final Map<Integer, ArtworkRenderer> renderers = new java.util.concurrent.ConcurrentHashMap<>();
    private PreviewRenderer preview;

    ArtworkMaps(ArtworkStore store, Predicate<Player> moderator, BooleanSupplier approvalRequired) {
        this.store = store; this.moderator = moderator; this.approvalRequired = approvalRequired;
    }

    /** A new map for a new artwork (world: where the player is). */
    @SuppressWarnings("deprecation")
    MapView create(World world, Artwork artwork) {
        MapView view = Bukkit.createMap(world);
        if (store.bind(artwork, view.getId()) != ArtworkStore.Result.SAVED) return null;
        attach(view);
        return view;
    }

    /** Attaches the renderer to every stored artwork map that exists (start). */
    @SuppressWarnings("deprecation")
    void attachAll() {
        for (int id : store.mapIds()) {
            MapView view = Bukkit.getMap(id);
            if (view != null) attach(view);
        }
        if (store.previewMap() >= 0) {
            MapView view = Bukkit.getMap(store.previewMap());
            if (view != null) attachPreview(view);
        }
    }

    /** Called for every map the server loads; only artwork maps (and the preview map) are touched. */
    @SuppressWarnings("deprecation")
    void attach(MapView view) {
        if (view == null) return;
        int id = view.getId();
        if (id == store.previewMap()) { attachPreview(view); return; }
        Artwork artwork = store.byMap(id);
        if (artwork == null) return;
        ArtworkRenderer current = renderers.get(id);
        boolean contextual = contextual(artwork);
        if (current != null && view.getRenderers().contains(current) && current.isContextual() == contextual) return;
        for (MapRenderer renderer : new ArrayList<>(view.getRenderers())) view.removeRenderer(renderer);
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
        view.setLocked(true);
        ArtworkRenderer renderer = new ArtworkRenderer(this, artwork.id, contextual);
        view.addRenderer(renderer);
        renderers.put(id, renderer);
    }

    /** A pending artwork (approval on, not approved yet) differs per viewer: artist and staff see it, others do not. */
    boolean contextual(Artwork artwork) { return artwork != null && !artwork.hidden && approvalRequired.getAsBoolean() && !artwork.approved; }

    /** What the given viewer sees of the artwork (viewer null: everybody, for a shared canvas). */
    Shown shown(UUID artworkId, Player viewer) {
        Artwork artwork = store.get(artworkId);
        if (artwork == null) return Shown.DELETED;
        if (artwork.hidden) return Shown.HIDDEN;
        if (approvalRequired.getAsBoolean() && !artwork.approved) {
            Shown publicVersion = artwork.publishedSnapshot ? Shown.PUBLISHED : Shown.PENDING;
            if (viewer == null) return publicVersion;
            return viewer.getUniqueId().equals(artwork.artist) || moderator.test(viewer) ? Shown.PICTURE : publicVersion;
        }
        return Shown.PICTURE;
    }

    PaintCanvas pixels(UUID artworkId) {
        Artwork artwork = store.get(artworkId);
        return artwork == null ? null : store.pixels(artwork);
    }

    /**
     * After the pixels changed: writes the changed rectangle into every canvas of the artwork's map, so the next frame
     * update sends just that part. {@code rect} {x, y, w, h}; null redraws everything (state change).
     */
    void push(Artwork artwork, int[] rect) {
        ArtworkRenderer renderer = artwork.mapId < 0 ? null : renderers.get(artwork.mapId);
        if (renderer == null) return;
        boolean contextual = contextual(artwork);
        if (renderer.isContextual() != contextual) { reattach(artwork); return; }
        renderer.push(rect);
    }

    /** Flags changed (hidden, approval): swaps the renderer when the per-viewer need changed, else redraws. */
    @SuppressWarnings("deprecation")
    void reattach(Artwork artwork) {
        if (artwork == null || artwork.mapId < 0) return;
        MapView view = Bukkit.getMap(artwork.mapId);
        if (view == null) return;
        ArtworkRenderer old = renderers.get(artwork.mapId);
        if (old != null && old.isContextual() == contextual(artwork)) { old.push(null); return; }
        renderers.remove(artwork.mapId);
        attach(view);
    }

    /** The artwork was deleted: its copies show an empty canvas until the next restart, then a plain empty map. */
    void deleted(int mapId) {
        ArtworkRenderer renderer = renderers.get(mapId);
        if (renderer != null) renderer.push(null);
    }

    @SuppressWarnings("deprecation")
    MapView view(Artwork artwork) { return artwork == null || artwork.mapId < 0 ? null : Bukkit.getMap(artwork.mapId); }

    /** Sends the whole map to one player now (the painter), outside the 10-tick frame rhythm. */
    void send(Player player, Artwork artwork) {
        MapView view = view(artwork);
        if (view != null) player.sendMap(view);
    }

    // ---- preview map for moderators: shows each viewer the artwork they chose to review ----

    @SuppressWarnings("deprecation")
    MapView previewView(World world) {
        MapView view = store.previewMap() >= 0 ? Bukkit.getMap(store.previewMap()) : null;
        if (view == null) {
            view = Bukkit.createMap(world);
            store.previewMap(view.getId());
        }
        attachPreview(view);
        return view;
    }

    void preview(Player moderatorPlayer, Artwork artwork, UUID reporter) {
        if (preview == null) return;
        preview.choose(moderatorPlayer.getUniqueId(), artwork == null ? null : artwork.id, reporter);
    }

    void forget(UUID player) { if (preview != null) preview.choose(player, null, null); }

    private void attachPreview(MapView view) {
        if (preview != null && view.getRenderers().contains(preview)) return;
        for (MapRenderer renderer : new ArrayList<>(view.getRenderers())) view.removeRenderer(renderer);
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
        view.setLocked(true);
        preview = new PreviewRenderer(this);
        view.addRenderer(preview);
    }

    // ---- drawing ----

    /** Pixels for a state other than the picture: diagonal stripes, so every language reads it as "not shown". */
    static byte patternPixel(Shown shown, int x, int y) {
        return switch (shown) {
            case HIDDEN -> ((x + y) / 8) % 2 == 0 ? (byte) 26 : (byte) 25;     // grey stripes
            case PENDING -> ((x + y) / 8) % 2 == 0 ? (byte) 34 : (byte) 33;    // light stripes
            case DELETED, NOTHING -> (byte) 34;                                 // white
            case PICTURE, PUBLISHED -> PaintPalette.WHITE;
        };
    }

    @SuppressWarnings({"deprecation", "removal"})
    static void draw(MapCanvas canvas, Shown shown, PaintCanvas pixels, int[] rect) {
        int x0 = rect == null ? 0 : rect[0], y0 = rect == null ? 0 : rect[1];
        int x1 = rect == null ? PaintCanvas.SIZE : Math.min(PaintCanvas.SIZE, x0 + rect[2]), y1 = rect == null ? PaintCanvas.SIZE : Math.min(PaintCanvas.SIZE, y0 + rect[3]);
        byte[] source = (shown == Shown.PICTURE || shown == Shown.PUBLISHED) && pixels != null ? pixels.pixels() : null;
        for (int y = y0; y < y1; y++)
            for (int x = x0; x < x1; x++)
                canvas.setPixel(x, y, source != null ? source[y * PaintCanvas.SIZE + x] : patternPixel(shown, x, y));
    }

    /** Draws one artwork; remembers per canvas what it shows so unchanged renders cost nothing. */
    static final class ArtworkRenderer extends MapRenderer {
        private record State(UUID viewer, Shown shown, int version) {}
        private final ArtworkMaps maps;
        private final UUID artwork;
        private final Map<MapCanvas, State> canvases = java.util.Collections.synchronizedMap(new WeakHashMap<>());

        ArtworkRenderer(ArtworkMaps maps, UUID artwork, boolean contextual) {
            super(contextual);
            this.maps = maps; this.artwork = artwork;
        }

        @Override
        public void render(MapView map, MapCanvas canvas, Player player) {
            Shown shown = maps.shown(artwork, isContextual() ? player : null);
            PaintCanvas pixels = shown == Shown.PUBLISHED ? maps.store.publishedPixels(maps.store.get(artwork)) : shown == Shown.PICTURE ? maps.pixels(artwork) : null;
            int version = pixels == null ? 0 : pixels.version();
            State before = canvases.get(canvas);
            if (before != null && before.shown() == shown && before.version() == version) return;
            draw(canvas, shown, pixels, null);
            canvases.put(canvas, new State(isContextual() && player != null ? player.getUniqueId() : null, shown, version));
        }

        /** Writes a change into the canvases drawn so far (rect null: everything, state may have changed). */
        void push(int[] rect) {
            for (Map.Entry<MapCanvas, State> entry : new ArrayList<>(canvases.entrySet())) {
                State state = entry.getValue();
                Player viewer = state.viewer() == null ? null : Bukkit.getPlayer(state.viewer());
                if (isContextual() && viewer == null) continue;
                Shown shown = maps.shown(artwork, viewer);
                PaintCanvas pixels = shown == Shown.PUBLISHED ? maps.store.publishedPixels(maps.store.get(artwork)) : shown == Shown.PICTURE ? maps.pixels(artwork) : null;
                draw(entry.getKey(), shown, pixels, shown == state.shown() ? rect : null);
                entry.setValue(new State(state.viewer(), shown, pixels == null ? 0 : pixels.version()));
            }
        }
    }

    /** The moderators' preview map: every viewer sees the artwork they chose in the review list (others: white). */
    static final class PreviewRenderer extends MapRenderer {
        private final ArtworkMaps maps;
        private record Selection(UUID art, UUID reporter) {}
        private final Map<UUID, Selection> chosen = new java.util.concurrent.ConcurrentHashMap<>();
        private final Map<MapCanvas, int[]> drawn = java.util.Collections.synchronizedMap(new WeakHashMap<>());

        PreviewRenderer(ArtworkMaps maps) { super(true); this.maps = maps; }

        void choose(UUID viewer, UUID artwork, UUID reporter) { if (artwork == null) chosen.remove(viewer); else chosen.put(viewer, new Selection(artwork, reporter)); }

        @Override
        public void render(MapView map, MapCanvas canvas, Player player) {
            Selection selection = player == null ? null : chosen.get(player.getUniqueId());
            Artwork artwork = selection == null ? null : maps.store.get(selection.art());
            PaintCanvas pixels = artwork == null || !maps.moderator.test(player) ? null : selection.reporter() == null
                    ? maps.store.reviewPixels(artwork) : maps.store.reviewPixels(artwork, selection.reporter());
            int[] key = {System.identityHashCode(pixels), pixels == null ? -1 : pixels.version()};
            int[] before = drawn.get(canvas);
            if (before != null && before[0] == key[0] && before[1] == key[1]) return;
            draw(canvas, pixels == null ? Shown.NOTHING : Shown.PICTURE, pixels, null);
            drawn.put(canvas, key);
        }
    }
}
