package at.esoren.vystormgallery.paint;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenOpenResult;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.Screens;
import at.esoren.vystormgallery.GalleryFlags;
import at.esoren.vystormgallery.GalleryPlugin;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * The screen editor, reduced form for Core 0.71.0: one Core map widget of 1x2 tiles (128x254 map pixels) shows the
 * artwork (top 128 rows) and the 244 colours (below); a click paints at the click position, a held right button
 * repeats (about 5 times a second) and the samples are joined by lines; tools, mirror, undo and redo are buttons.
 * There is no pointer between clicks and no drag preview (Core 0.71.0 has neither), and every change resends both
 * map tiles to the editor's player (Core sends whole tiles), at most every {@code painting.easel.preview-ticks}.
 * <p>
 * Shown only where Core can draw screen maps: Paper/Purpur with Core's screen pack in pinned mode and clients below
 * 26.3 (Core 0.65.1 hides screen maps on 26.3 clients). Everyone else gets one line pointing to the easel.
 * When Core's {@code screen-canvas} parts exist (pointer samples, press and hold, partial redraw), this class is the
 * place to use them: the engine, store and pushes stay as they are.
 * <p>
 * Server thread only (on Folia the editor's thread).
 */
final class PaintScreen {
    static final String SCREEN_ID = "vystormgallery:paint";
    /** Protocol of Minecraft 26.3: Core 0.65.1 draws no screen maps for this client and newer. */
    static final int PROTOCOL_26_3 = 777;
    static final int CANVAS_ROWS = PaintCanvas.SIZE, PALETTE_TOP = 130, CELL_W = 8, CELL_H = 7, COLUMNS = 16, CURRENT_TOP = 244;
    static final ScreenWidget.MapGrid GRID = new ScreenWidget.MapGrid(1, 2);
    static final double W = 1.5, H = 0.9, MAP_U = 0.04, MAP_V = 0.04, MAP_H = 0.82, MAP_W = MAP_H * GRID.pixelWidth() / GRID.pixelHeight();

    private final GalleryPlugin plugin;
    private final API core;
    private final PaintFeature paint;
    private final Lang lang;
    private final Map<UUID, Editor> editors = new java.util.concurrent.ConcurrentHashMap<>();
    private org.bukkit.scheduler.BukkitTask ticker;

    private final class Editor {
        final UUID player, artwork;
        final EaselPen pen;
        final ScreenLayout layout;
        final ScreenWidget map;
        ScreenSession session;
        boolean dirty = true, closed, mapsChecked;
        long lastSent = Long.MIN_VALUE, opened = PaintFeature.now();

        Editor(UUID player, UUID artwork, PaintBrush brush, ScreenLayout layout, ScreenWidget map) {
            this.player = player; this.artwork = artwork; this.layout = layout; this.map = map;
            pen = new EaselPen(brush, 4, 6);
        }
    }

    PaintScreen(GalleryPlugin plugin, API core, PaintFeature paint) {
        this.plugin = plugin; this.core = core; this.paint = paint; this.lang = paint.lang();
    }

    /** True when Core would draw a screen map for this player's client (the same test Core 0.71.0 uses internally). */
    static boolean clientDrawsScreenMaps(Player player) {
        try {
            int protocol = (int) player.getClass().getMethod("getProtocolVersion").invoke(player);
            return protocol >= 0 && protocol < PROTOCOL_26_3;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) { return false; }
    }

    /** Opens the editor; false (and nothing opened) where screen maps cannot be drawn: the caller points to the easel. */
    boolean open(Player player, Artwork artwork) {
        String refused = paint.refusal(player, artwork);
        if (refused != null) { lang.send(player, refused, "reason", "-"); return true; }
        if (!clientDrawsScreenMaps(player)) return false;
        paint.store.pixels(artwork);
        PaintFeature.Painter painter = paint.painter(player);
        ScreenLayout layout = layout(player);
        ScreenWidget map = layout.widgets().stream().filter(w -> w.id().equals("canvas")).findFirst().orElseThrow();
        Editor editor = new Editor(player.getUniqueId(), artwork.id, painter.brush, layout, map);
        Screens screens = core.gui().screens().of(plugin.owner);
        ScreenOpenResult result = screens.open(player, ScreenSpec.builder(SCREEN_ID, layout).mode(ScreenSpec.Mode.PINNED).backdrop(ScreenSpec.Backdrop.DIM)
                .onInput((session, input) -> input(editor, session, input))
                .fallback(p -> lang.send(p, "paint.screen-unavailable")).build());
        if (!result.opened()) return true; // Core ran the fallback (falling, in water, damage, screens off ...)
        if (result.mode() != ScreenSpec.Mode.PINNED) { screens.close(player); return false; }
        editor.session = screens.session(player).orElse(null);
        if (editor.session == null) return false;
        editors.put(player.getUniqueId(), editor);
        send(editor, true);
        if (ticker == null) ticker = core.tasks().of(plugin.owner, "gallery-paint-screen").timer(1L, 1L, this::tick);
        return true;
    }

    private ScreenLayout layout(Player player) {
        List<ScreenWidget> widgets = new ArrayList<>();
        widgets.add(ScreenWidget.fill("background", 0, 0, W, H, 0xF01B1F27));
        widgets.add(ScreenWidget.map("canvas", MAP_U, MAP_V, MAP_W, MAP_H, GRID, lang.component(player, "paint.screen-unavailable")));
        double left = MAP_U + MAP_W + 0.05, colW = 0.24, rowH = 0.065, gap = 0.012;
        widgets.add(ScreenWidget.label("title", left, 0.04, W - left - 0.04, 0.06, lang.component(player, "paint.screen-title")));
        PaintTool[] tools = PaintTool.values();
        for (int i = 0; i < tools.length; i++) {
            double u = left + (i % 2) * (colW + gap), v = 0.12 + (i / 2) * (rowH + gap);
            widgets.add(ScreenWidget.button("tool-" + tools[i].name().toLowerCase(Locale.ROOT), u, v, colW, rowH, lang.component(player, tools[i].key())));
        }
        double v = 0.12 + 4 * (rowH + gap) + 0.02;
        widgets.add(ScreenWidget.button("mirror", left, v, colW, rowH, lang.component(player, "paint.label-mirror")));
        widgets.add(ScreenWidget.button("undo", left + colW + gap, v, colW, rowH, lang.component(player, "paint.menu-undo")));
        v += rowH + gap;
        widgets.add(ScreenWidget.button("redo", left, v, colW, rowH, lang.component(player, "paint.menu-redo")));
        widgets.add(ScreenWidget.button("close", left + colW + gap, v, colW, rowH, lang.component(player, "paint.screen-close")));
        v += rowH + gap + 0.02;
        widgets.add(ScreenWidget.label("status", left, v, 2 * colW + gap, 0.06, ""));
        widgets.add(ScreenWidget.label("hint", left, v + 0.07, 2 * colW + gap, 0.12, lang.component(player, "paint.screen-hint")));
        return new ScreenLayout(W, H, widgets);
    }

    private void input(Editor editor, ScreenSession session, ScreenInput input) {
        Player player = Bukkit.getPlayer(editor.player);
        Artwork artwork = paint.store.get(editor.artwork);
        if (player == null || editor.closed) return;
        if (input instanceof ScreenInput.Closed) { close(editor); return; }
        if (!(input instanceof ScreenInput.Click click) || click.widgetId() == null) return;
        String refused = paint.refusal(player, artwork);
        if (refused != null) { session.close(); lang.send(player, refused, "reason", "-"); return; }
        PaintBrush brush = paint.painter(player).brush;
        String id = click.widgetId();
        switch (id) {
            case "canvas" -> {
                int[] pixel = editor.map.mapPixel(click.u(), click.v(), editor.layout.width(), editor.layout.height());
                if (pixel == null) return;
                if (pixel[1] < CANVAS_ROWS) {
                    if (!plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, player.getLocation())) { editor.pen.end(); return; }
                    int point = EaselPen.point(pixel[0], pixel[1]);
                    if (click.right()) editor.pen.press(PaintFeature.now(), artwork, point);
                    else editor.pen.click(artwork, point);
                } else {
                    byte colour = paletteAt(paint.store.palette(), pixel[0], pixel[1]);
                    if (colour != 0) { editor.pen.end(); brush.colour(colour); }
                }
            }
            case "mirror" -> { editor.pen.end(); brush.mirror(!brush.mirror()); }
            case "undo", "redo" -> {
                if (!plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, player.getLocation())) return;
                editor.pen.end();
                boolean done = id.equals("undo") ? artwork.history().undo(artwork.canvas()) : artwork.history().redo(artwork.canvas());
                if (done) artwork.changed();
            }
            case "close" -> { session.close(); return; }
            default -> {
                if (id.startsWith("tool-")) { editor.pen.end(); brush.tool(PaintTool.parse(id.substring(5), brush.tool())); }
            }
        }
        editor.dirty = true;
        paint.screenChanged(player, artwork);
    }

    private void tick() {
        long now = PaintFeature.now();
        for (Editor editor : List.copyOf(editors.values())) {
            Player player = Bukkit.getPlayer(editor.player);
            Artwork artwork = paint.store.get(editor.artwork);
            if (player == null || artwork == null || editor.session == null || !editor.session.isOpen()) { close(editor); continue; }
            GalleryPlugin.onThread(plugin, player, () -> { // the painter's thread (Folia)
                if (editor.closed) return;
                if (editor.pen.down()) {
                    editor.pen.idle(now); // no pointer between clicks: only the end of the stroke
                    if (!editor.pen.down()) { editor.dirty = true; paint.screenChanged(player, artwork); }
                }
                if (!editor.mapsChecked && now - editor.opened > 40) {
                    editor.mapsChecked = true;
                    if (!editor.session.showsMap("canvas")) lang.send(player, "paint.screen-no-maps");
                }
                if (editor.dirty && PaintFeature.elapsed(now, editor.lastSent, paint.previewTicks())) send(editor, false);
            });
        }
        if (editors.isEmpty() && ticker != null) { ticker.cancel(); ticker = null; }
    }

    private void send(Editor editor, boolean first) {
        Player player = Bukkit.getPlayer(editor.player);
        Artwork artwork = paint.store.get(editor.artwork);
        if (player == null || artwork == null || editor.session == null) return;
        PaintBrush brush = paint.painter(player).brush;
        editor.session.setMap("canvas", picture(artwork.canvas(), paint.store.palette(), brush.colour()));
        editor.session.setText("status", lang.component(player, "paint.screen-status", "tool", lang.plain(player, brush.tool().key()),
                "colour", paint.store.palette().hex(brush.colour()), "mirror", brush.mirror() ? lang.plain(player, "paint.mirror-on") : ""));
        editor.dirty = false;
        editor.lastSent = PaintFeature.now();
    }

    /** The widget's 128x254 map pixels: the artwork, then the palette (16 columns of 8x7 swatches), then the current colour. */
    static byte[] picture(PaintCanvas canvas, PaintPalette palette, byte current) {
        int width = GRID.pixelWidth(), height = GRID.pixelHeight();
        byte[] out = new byte[width * height];
        Arrays.fill(out, (byte) 119);
        System.arraycopy(canvas.pixels(), 0, out, 0, PaintCanvas.PIXELS);
        List<Byte> order = palette.hueOrder();
        for (int i = 0; i < order.size(); i++) {
            int cx = (i % COLUMNS) * CELL_W, cy = PALETTE_TOP + (i / COLUMNS) * CELL_H;
            byte colour = order.get(i);
            for (int y = cy; y < cy + CELL_H - 1; y++) for (int x = cx; x < cx + CELL_W - 1; x++) out[y * width + x] = colour;
            if (colour == current) for (int x = cx; x < cx + CELL_W - 1; x++) { out[cy * width + x] = PaintPalette.WHITE; out[(cy + CELL_H - 2) * width + x] = PaintPalette.WHITE; }
        }
        for (int y = CURRENT_TOP; y < height - 1; y++) for (int x = 1; x < width - 1; x++) out[y * width + x] = current;
        return out;
    }

    /** The colour under a palette pixel, 0 when there is none. */
    static byte paletteAt(PaintPalette palette, int x, int y) {
        if (y < PALETTE_TOP || y >= CURRENT_TOP) return 0;
        int column = x / CELL_W, row = (y - PALETTE_TOP) / CELL_H, index = row * COLUMNS + column;
        List<Byte> order = palette.hueOrder();
        return column < COLUMNS && index >= 0 && index < order.size() ? order.get(index) : 0;
    }

    private void close(Editor editor) {
        if (editor.closed) return;
        editor.closed = true;
        editor.pen.end();
        editors.remove(editor.player, editor);
        Artwork artwork = paint.store.get(editor.artwork);
        Player player = Bukkit.getPlayer(editor.player);
        if (artwork != null) {
            // only push and save: closing runs on quit and disable too, where nothing may be scheduled
            int[] rect = artwork.canvas().takeDirty();
            if (rect != null) paint.maps.push(artwork, rect);
            paint.store.savePixels(artwork);
        }
    }

    /** Ends the open stroke of every editor on this artwork (before undo, clear or moderation). */
    void endStrokes(UUID artwork) {
        for (Editor editor : editors.values()) if (editor.artwork.equals(artwork)) editor.pen.end();
    }

    void forget(UUID player) {
        Editor editor = editors.get(player);
        if (editor == null) return;
        if (editor.session != null && editor.session.isOpen()) editor.session.close();
        close(editor);
    }

    void closeAll() { for (Editor editor : List.copyOf(editors.values())) forget(editor.player); }
}
