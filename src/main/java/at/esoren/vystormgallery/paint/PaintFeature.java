package at.esoren.vystormgallery.paint;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import at.esoren.vystormgallery.Feature;
import at.esoren.vystormgallery.GalleryFlags;
import at.esoren.vystormgallery.GalleryPlugin;
import at.esoren.vystormgallery.paint.internal.EaselLimits;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.MapInitializeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.map.MapView;
import org.bukkit.util.Vector;

/**
 * Painting in game (1.22.0): artworks are maps in item frames that their artist paints by looking at them with the
 * paintbrush and holding the right mouse button (the easel). One engine ({@link PaintCanvas}, {@link EaselPen}) and
 * one store ({@link ArtworkStore}) serve every front end; the screen editor ({@link PaintScreen}) is the second one.
 * <p>
 * Cost: nothing runs while nobody paints. A player becomes an active painter with a click of the brush on their own
 * artwork; only active painters are ticked (look ray against the few frames around them), and the ticker stops
 * when the last one has been idle for two seconds.
 * <p>
 * Server thread only (on Folia the thread of the player or frame concerned). Internal, not API: public only so that the gallery root package (plugin start, hub, commands, exhibitions) can call it.
 */
public final class PaintFeature implements Listener {
    public static final String PAINT = "vystormgallery.paint", UNLIMITED = "vystormgallery.paint.unlimited", MODERATE = "vystormgallery.paint.moderate";
    /** Idle painters stop being ticked after this many 50 ms steps. */
    static final int IDLE = 40;


    /** A painter's state: brush settings stay while the player is online, the rest only while painting. */
    final class Painter {
        final UUID id;
        final PaintBrush brush = new PaintBrush();
        EaselPen pen;
        long lastInputNanos = Long.MIN_VALUE, lastActive, lastSent = Long.MIN_VALUE, statusAt = Long.MIN_VALUE, refusedAt = Long.MIN_VALUE;
        boolean sendPending;
        List<ItemFrame> frames = List.of();
        long lastMiss = Long.MIN_VALUE, framesAt = Long.MIN_VALUE, reportedAt = Long.MIN_VALUE;
        Artwork current;
        Location strokeLocation;


        Painter(UUID id) { this.id = id; pen = new EaselPen(brush, 4, holdTicks); }
    }

    /** A look ray hit on an artwork frame. */
    record Hit(Artwork artwork, ItemFrame frame, int point) {}

    final GalleryPlugin plugin;
    final API core;
    final Lang lang;
    final ArtworkStore store;
    final ArtworkMaps maps;
    final PaintItems items;
    final PaintMenus menus;
    private final ExecutorService writer;
    private final org.bukkit.NamespacedKey brushPreferences;
    final Map<UUID, Painter> painters = new java.util.concurrent.ConcurrentHashMap<>();
    final Set<UUID> active = java.util.Collections.synchronizedSet(new LinkedHashSet<>());
    private TaskGroup tasks;
    /** Online players by id (a seam for server checks with stand-in players). */
    java.util.function.Function<UUID, Player> online = Bukkit::getPlayer;
    private org.bukkit.scheduler.BukkitTask ticker;
    private long lastAutosave = now();
    PaintPanels panels;
    PaintScreen screen;

    /** The parts of the feature; each works on the painters and the store above. */
    final PaintInput input = new PaintInput(this);
    final ArtworkGuard guard = new ArtworkGuard(this);
    final PaintModeration moderation = new PaintModeration(this);

    private double reach = 5;
    private int holdTicks = 6, previewTicks = 2, autosaveTicks = 600;

    public PaintFeature(GalleryPlugin plugin, API core, Lang lang) {
        this.plugin = plugin; this.core = core; this.lang = lang;
        brushPreferences = new org.bukkit.NamespacedKey(plugin.owner, "artist-brush");
        writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "VystormGallery artwork writer");
            thread.setDaemon(true);
            return thread;
        });
        store = new ArtworkStore(plugin.owner.getDataFolder().toPath(), plugin.owner.getLogger(), core.data().files(), writer);
        maps = new ArtworkMaps(store, this::moderator, this::approval);
        items = new PaintItems(plugin.owner, core.compat().platform(), lang);
        menus = new PaintMenus(plugin, core, this);
    }

    // ---- switches and settings ----

    public boolean on() { return GalleryPlugin.enabled(plugin, Feature.PAINTING); }
    public boolean approval() { return plugin.owner.getConfig().getBoolean(Feature.PAINT_APPROVAL.path, false); }
    boolean reports() { return GalleryPlugin.enabled(plugin, Feature.PAINT_REPORTS); }
    boolean protectFrames() { return GalleryPlugin.enabled(plugin, Feature.PAINT_PROTECT); }
    boolean screenEditor() { return GalleryPlugin.enabled(plugin, Feature.PAINT_SCREEN); }
    boolean moderator(Player player) { return player != null && player.hasPermission(MODERATE); }
    public boolean moderator(CommandSender sender) { return !(sender instanceof Player) || sender.hasPermission(MODERATE); }
    Lang lang() { return lang; }
    GalleryPlugin plugin() { return plugin; }

    /** Reads {@code painting.*} on start and reload. */
    public void load(ConfigurationSection config) {
        ConfigurationSection p = config == null ? null : config.getConfigurationSection("painting");
        store.limits(p == null ? ArtworkStore.DEFAULT_PER_PLAYER : p.getInt("max-per-player", ArtworkStore.DEFAULT_PER_PLAYER),
                p == null ? ArtworkStore.DEFAULT_TOTAL : p.getInt("max-total", ArtworkStore.DEFAULT_TOTAL));
        reach = EaselLimits.reach(p == null ? 5 : p.getDouble("easel.reach", 5));
        holdTicks = p == null ? 6 : EaselLimits.holdTicks(p.getInt("easel.hold-ticks", 6));
        previewTicks = p == null ? 2 : EaselLimits.previewTicks(p.getInt("easel.preview-ticks", 2));
        autosaveTicks = EaselLimits.autosaveTicks(p == null ? 30 : p.getInt("autosave-seconds", 30));
        for (Painter painter : painters.values()) { painter.pen.end(); painter.pen = new EaselPen(painter.brush, 4, holdTicks); }
        if (!on()) endAll();
        // approval switched on or off: pending artworks change what others see
        for (Artwork artwork : store.all()) if (!artwork.approved) maps.reattach(artwork);
    }

    /**
     * Starts the feature (1.22.0) from {@code GalleryPlugin.onEnable}: artwork store and easel, menus (panels where
     * Core offers them, else chests and a /vmenu entry) and the screen editor. Server thread.
     */
    public void start(EventStages stages) {
        enable(stages);
        try { panels = PaintPanels.register(plugin, core, this); }
        catch (RuntimeException failure) { plugin.owner.getLogger().fine("Paint panels unavailable; using chest menus: " + failure); }
        if (panels == null) core.gui().registerMenu(plugin.owner, "artworks", lang.ref("paint.menu-mine"), Material.FILLED_MAP,
                p -> GalleryPlugin.enabled(plugin, Feature.PAINTING) && p.hasPermission(PAINT), p -> menus.mine(p, 0),
                Vystorm.vystorm_core._uiMethods.menu.MenuCategory.COMMUNITY.group(), lang.ref("paint.menu-description"));
        try { screen = new PaintScreen(plugin, core, this); }
        catch (RuntimeException | LinkageError failure) { plugin.owner.getLogger().fine("Screen editor unavailable: " + failure); }
    }

    /** Stops the feature from {@code GalleryPlugin.onDisable}: screen editors and panels closed, then everything saved. */
    public void stop() {
        if (screen != null) screen.closeAll();
        if (panels != null) panels.close();
        disable();
    }

    /** {@code /vgallery reload}: an artwork file that could not be read is read again and the maps attached. */
    public void reloadIfReadOnly() {
        if (store.readOnly()) { store.reloadRepaired(); maps.attachAll(); }
    }

    /** The player's own artworks (the hub's button). */
    public void openMine(Player player) { menus.openMine(player); }

    void enable(EventStages stages) {
        store.palette(serverPalette());
        store.load();
        if (store.readOnly()) plugin.owner.getLogger().warning("Painting: artworks.yml could not be read; artworks are read-only until repaired and reloaded.");
        tasks = core.tasks().of(plugin.owner, "gallery-paint");
        tasks.timer(100L, 100L, () -> {
            if (elapsed(now(), lastAutosave, autosaveTicks)) { lastAutosave = now(); store.saveAll(); }
            Set<UUID> saved = new HashSet<>();
            UUID id;
            while ((id = store.nextSaved()) != null) saved.add(id);
            for (UUID work : saved) {
                Artwork a = store.get(work);
                if (a == null || a.unsaved || a.persistedRevision != a.revision || store.indexPending()) continue;
                Player artist = online.apply(a.artist);
                Painter editing = painters.get(a.artist);
                if (artist != null && (editing == null || !editing.pen.down())) GalleryPlugin.onThread(plugin, artist, () -> actionBar(artist, lang.component(artist, "paint.result-saved").append(Component.text(" · " + a.name))));
            }
        });
        plugin.owner.getServer().getPluginManager().registerEvents(this, plugin.owner);
        plugin.owner.getServer().getPluginManager().registerEvents(menus, plugin.owner);
        stages.handle(plugin.owner, PlayerInteractEntityEvent.class, EventStage.ACT, true, this::onFrameClick);
        stages.handle(plugin.owner, PlayerInteractEvent.class, EventStage.ACT, true, this::onInteract);
        stages.handle(plugin.owner, EntityDamageEvent.class, EventStage.PROTECT, this::protectFrame);
        stages.handle(plugin.owner, PlayerInteractEntityEvent.class, EventStage.PROTECT, this::protectRotation);
        stages.handle(plugin.owner, EntityDamageEvent.class, EventStage.ACT, this::onFrameHit);
        stages.handle(plugin.owner, HangingBreakEvent.class, EventStage.PROTECT, this::protectBreak);
        stages.handle(plugin.owner, CraftItemEvent.class, EventStage.PROTECT, this::onCraft);
        stages.handle(plugin.owner, InventoryClickEvent.class, EventStage.PROTECT, this::onCartography);
        ModernHooks.crafter(plugin.owner, this, core.compat().server());
        maps.attachAll();
        int artworks = store.all().size();
        if (artworks > 0) plugin.owner.getLogger().info("Painting: " + artworks + " artworks, renderers attached to their maps.");
    }

    void disable() {
        endAll();
        store.saveAll();
        writer.shutdown();
        try {
            if (!writer.awaitTermination(10, TimeUnit.SECONDS)) plugin.owner.getLogger().warning("Painting: artwork files still being written after 10 s.");
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        if (tasks != null) tasks.close();
        painters.forEach((id, state) -> { Player player = online.apply(id); if (player != null) saveBrush(player, state); });
        painters.clear();
        active.clear();
    }

    @SuppressWarnings({"deprecation", "removal"})
    private static PaintPalette serverPalette() {
        return PaintPalette.of(index -> {
            java.awt.Color colour = org.bukkit.map.MapPalette.getColor((byte) index);
            return colour.getRGB();
        });
    }

    /** Wall-clock steps of 50 ms: the client repeats a held button every 4 of its own ticks, whatever the server's TPS. */
    static long now() { return System.nanoTime() / 50_000_000L; }

    /** At least {@code gap} since {@code since}; {@code Long.MIN_VALUE} means never (no overflowing subtraction). */
    static boolean elapsed(long now, long since, long gap) { return since == Long.MIN_VALUE || now - since >= gap; }

    // ---- painters ----

    Painter painter(Player player) {
        return painters.computeIfAbsent(player.getUniqueId(), id -> {
            Painter state = new Painter(id);
            state.brush.restore(player.getPersistentDataContainer().get(brushPreferences, org.bukkit.persistence.PersistentDataType.STRING));
            return state;
        });
    }

    synchronized void activate(Painter painter) {
        painter.lastActive = now();
        if (active.add(painter.id) && ticker == null) ticker = tasks.timer(1L, 1L, this::tickPainters);
    }

    private void endAll() {
        for (Painter painter : painters.values()) painter.pen.end();
        for (UUID id : List.copyOf(active)) { Player player = online.apply(id); Painter painter = painters.get(id); if (player != null && painter != null) flush(player, painter, true); }
        active.clear();
        stopTicker();
    }

    private synchronized void stopTicker() {
        if (ticker != null && active.isEmpty()) { ticker.cancel(); ticker = null; }
    }

    /** Once per server tick while someone paints. */
    void tickPainters() {
        long now = now();
        for (UUID id : List.copyOf(active)) {
            Player player = online.apply(id);
            Painter painter = painters.get(id);
            if (player == null || painter == null || !on()) { active.remove(id); if (painter != null) painter.pen.end(); continue; }
            // the look ray and the frames around the painter: on his thread (Folia)
            GalleryPlugin.onThread(plugin, player, () -> tickPainter(id, player, painter, now));
        }
        if (now - lastAutosave >= autosaveTicks) { lastAutosave = now; store.saveAll(); }
        if (active.isEmpty()) { stopTicker(); store.saveAll(); }
    }

    private void tickPainter(UUID id, Player player, Painter painter, long now) {
        {
            if (painter.pen.down()) {
                if (!items.isBrush(player.getInventory().getItemInMainHand())) painter.pen.end();
                else {
                    Hit hit = look(player, painter, (Artwork) painter.pen.target());
                    if (hit != null) {
                        Location at = hit.frame().getLocation();
                        if (!at.equals(painter.strokeLocation) && !plugin.flags.allowed(GalleryFlags.Key.PAINT_ARTWORKS, player, at)) {
                            painter.pen.end();
                        } else {
                            painter.strokeLocation = at;
                        }
                    }
                    painter.pen.tick(now, hit == null ? EaselPen.NONE : hit.point());
                }
            }
            flush(player, painter, false);
            if (painter.pen.down()) painter.lastActive = now;
            else if (now - painter.lastActive > IDLE) { active.remove(id); flush(player, painter, true); }
        }
    }

    /** Sends what changed: the rectangle into the map (everyone), the whole map to the painter at most every few ticks. */
    void flush(Player player, Painter painter, boolean force) {
        Artwork artwork = painter.pen.down() ? (Artwork) painter.pen.target() : painter.current;
        if (artwork == null) return;
        if (artwork.loaded()) {
            int[] rect = artwork.canvas().takeDirty();
            if (rect != null) { changed(artwork, player); maps.push(artwork, rect); painter.sendPending = true; }
        }
        long now = now();
        if (painter.sendPending && (force || elapsed(now, painter.lastSent, previewTicks))) {
            maps.send(player, artwork);
            painter.lastSent = now;
            painter.sendPending = false;
        }
    }

    /** After a recorded change: with approval on, a changed artwork waits for approval again. */
    void changed(Artwork artwork, Player painterPlayer) {
        if (artwork.approved && artwork.publishedSnapshot && (!approval() || moderator(painterPlayer))) {
            artwork.publishedSnapshot = false;
            artwork.publishedPicture = null;
            store.flags(artwork);
        }
        if (approval() && (artwork.approved || artwork.submitted) && !moderator(painterPlayer)) {
            artwork.submitted = false;
            artwork.approved = false;
            store.flags(artwork);
            maps.reattach(artwork);
        }
    }

    /** The artwork owns its bounded history across artist sessions. */
    void painting(Painter painter, Artwork artwork) {
        painter.current = artwork;
    }

    // ---- look ray ----

    /** The nearest frame with the player's own artwork under the look ray (only {@code only} when given). */
    Hit look(Player player, Painter painter, Artwork only) {
        long now = now();
        if (elapsed(now, painter.framesAt, 20) || painter.frames.stream().anyMatch(f -> !f.isValid())) {
            painter.frames = frames(player);
            painter.framesAt = now;
        }
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        Hit best = null;
        double bestDistance = Double.MAX_VALUE;
        for (ItemFrame frame : painter.frames) {
            if (!frame.isValid() || !frame.getWorld().equals(eye.getWorld())) continue;
            Artwork artwork = artwork(frame);
            if (artwork == null || !artwork.artist.equals(player.getUniqueId()) || (only != null && artwork != only)) continue;
            EaselRay.Frame geometry = geometry(frame);
            int point = EaselRay.pixel(eye.getX(), eye.getY(), eye.getZ(), dir.getX(), dir.getY(), dir.getZ(), geometry, reach);
            if (point == EaselPen.NONE) continue;
            double distance = frame.getLocation().distanceSquared(eye);
            if (distance < bestDistance) { bestDistance = distance; best = new Hit(artwork, frame, point); }
        }
        return best;
    }

    private List<ItemFrame> frames(Player player) {
        double r = reach + 1;
        List<ItemFrame> found = new ArrayList<>();
        for (Entity entity : player.getNearbyEntities(r, r, r))
            if (entity instanceof ItemFrame frame) {
                Artwork artwork = artwork(frame);
                if (artwork != null && artwork.artist.equals(player.getUniqueId())) found.add(frame);
            }
        return found;
    }

    static EaselRay.Frame geometry(ItemFrame frame) {
        Location at = frame.getLocation();
        return new EaselRay.Frame(at.getBlockX(), at.getBlockY(), at.getBlockZ(), EaselRay.Face.of(frame.getFacing().name()),
                frame.getRotation().ordinal(), !frame.isVisible());
    }

    public Artwork artwork(ItemFrame frame) {
        int id = PaintItems.mapId(frame.getItem());
        return id < 0 ? null : store.byMap(id);
    }

    Artwork artwork(ItemStack item) {
        int id = PaintItems.mapId(item);
        return id < 0 ? null : store.byMap(id);
    }

    /** Null when the player may paint on the artwork now, else the language key that says why not. */
    String refusal(Player player, Artwork artwork) {
        if (!on()) return "feature-off";
        if (!player.hasPermission(PAINT)) return "denied";
        if (store.readOnly()) return "paint.result-unavailable";
        if (store.ban(player.getUniqueId()) != null) return "paint.banned";
        if (artwork == null || store.get(artwork.id) != artwork) return "paint.look-at-artwork";
        if (!artwork.artist.equals(player.getUniqueId())) return "paint.not-yours";
        if (artwork.hidden) return "paint.hidden";
        if (artwork.locked) return "paint.locked";
        store.pixels(artwork);
        if (approval() && artwork.approved && !artwork.publishedSnapshot && !store.publishPixels(artwork)) return "paint.result-unavailable";
        if (artwork.keepFile) return "paint.result-unavailable";
        return null;
    }

    /** The action bar line; a failure to send it (a stand-in player, an odd platform) never stops painting. */
    void actionBar(Player player, Component line) {
        try { core.compat().platform().sendActionBar(player, line); }
        catch (RuntimeException failure) { plugin.owner.getLogger().log(Level.FINE, "Action bar not sent", failure); }
    }

    // ---- inputs (the work is in PaintInput) ----

    /** Right click with the brush in the main hand (entity, block or air). Returns true when it was taken for painting. */
    boolean rightClick(Player player, Cancellable event) { return input.rightClick(player, event); }
    /** Left click (attack on the frame, swing or left-click on the wall behind). */
    boolean leftClick(Player player, Cancellable event) { return input.leftClick(player, event); }
    /** Stage ACT, cancelled events too. */
    void onFrameClick(PlayerInteractEntityEvent event) { input.onFrameClick(event); }
    /** Stage ACT, cancelled events too (air clicks arrive cancelled). */
    void onInteract(PlayerInteractEvent event) { input.onInteract(event); }
    /** Stage ACT. */
    void onFrameHit(EntityDamageEvent damage) { input.onFrameHit(damage); }

    /** Swings: left clicks on fixed frames raise no damage event (LESSONS 2026-11-17). */
    @EventHandler(priority = EventPriority.NORMAL)
    public void onSwing(PlayerAnimationEvent event) { input.onSwing(event); }

    /** Sneak + mouse wheel with the brush: next or previous tool. Switching to the brush shows how to paint. */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent event) { input.onHeld(event); }

    void saveBrush(Player player, Painter painter) {
        player.getPersistentDataContainer().set(brushPreferences, org.bukkit.persistence.PersistentDataType.STRING, painter.brush.encode());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { input.onQuit(event); }

    @EventHandler
    public void onMapLoad(MapInitializeEvent event) { maps.attach(event.getMap()); }

    /** One action-bar line: tool, colour (as an exact swatch), mirror and the controls. */
    void status(Player player, Painter painter, boolean hint) {
        long now = now();
        if (!elapsed(now, painter.statusAt, hint ? 200 : 4)) return;
        painter.statusAt = now;
        try { showStatus(player, painter, hint); }
        catch (RuntimeException failure) { plugin.owner.getLogger().log(Level.FINE, "Status line not shown", failure); }
    }

    private void showStatus(Player player, Painter painter, boolean hint) {
        byte colour = painter.brush.colour();
        Component swatch = Component.text("██").color(TextColor.color(store.palette().rgb(colour)));
        actionBar(player, lang.component(player, hint ? "paint.status-hint" : "paint.status",
                "tool", lang.plain(player, painter.brush.tool().key()), "colour", swatch,
                "mirror", painter.brush.mirror() ? lang.plain(player, "paint.mirror-on") : ""));
    }

    // ---- frame protection and copies (the work is in ArtworkGuard) ----

    void protectFrame(EntityDamageEvent event) { guard.protectFrame(event); }
    void protectRotation(PlayerInteractEntityEvent event) { guard.protectRotation(event); }
    void protectBreak(HangingBreakEvent event) { guard.protectBreak(event); }
    boolean mayCraft(ItemStack[] matrix, Player crafter) { return guard.mayCraft(matrix, crafter); }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareCraft(PrepareItemCraftEvent event) { guard.onPrepareCraft(event); }

    void onCraft(CraftItemEvent event) { guard.onCraft(event); }
    void onCartography(InventoryClickEvent event) { guard.onCartography(event); }
    String cartography(ItemStack map, ItemStack second, Player clicker) { return guard.cartography(map, second, clicker); }
    /** The crafter block (1.21+): automatic copies only when the artist allows copies. */
    public boolean mayAutoCraft(ItemStack result) { return guard.mayAutoCraft(result); }

    // ---- actions (menus, panels and commands) ----

    /** Sends the outcome of a store call. */
    void result(CommandSender sender, ArtworkStore.Result result) {
        if (result == ArtworkStore.Result.REVIEW_HOLD) return;
        lang.send(sender, "paint.result-" + result.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                "max", store.perPlayer(), "total", store.total());
    }

    boolean roomFor(Player player, int items) {
        int free = 0;
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (ItemStack item : contents) if (item == null || item.getType() == Material.AIR) free++;
        if (free >= items) return true;
        lang.send(player, "paint.inventory-full");
        return false;
    }

    private boolean hasBrush(Player player) {
        for (ItemStack item : player.getInventory().getContents()) if (items.isBrush(item)) return true;
        return false;
    }

    /** "New artwork": a blank canvas map (and a brush if the player has none). */
    void create(Player player, String requestedName) {
        if (!mayCreate(player)) return;
        boolean brush = !hasBrush(player);
        if (!roomFor(player, brush ? 2 : 1)) return;
        CreatedCanvas canvas = createCanvas(player, requestedName);
        if (canvas == null) return;
        Artwork artwork = canvas.artwork();
        player.getInventory().addItem(canvas.item());
        if (brush) player.getInventory().addItem(items.brush(player));
        lang.send(player, "paint.created", "name", artwork.name);
        lang.send(player, approval() && !artwork.approved ? "paint.created-pending" : "paint.created-hint");
    }

    boolean mayCreate(Player player) {
        if (!on()) { lang.send(player, "feature-off"); return false; }
        if (!player.hasPermission(PAINT)) { lang.send(player, "denied"); return false; }
        var ban = store.ban(player.getUniqueId());
        if (ban == null) return true;
        lang.send(player, "paint.banned", "reason", ban.reason().isEmpty() ? "-" : ban.reason());
        return false;
    }

    record CreatedCanvas(Artwork artwork, ItemStack item) {}

    CreatedCanvas createCanvas(Player player, String requestedName) {
        String name = requestedName == null || requestedName.isBlank()
                ? lang.plain(player, "paint.default-name", "number", store.byArtist(player.getUniqueId()).size() + 1) : requestedName;
        ArtworkStore.Outcome outcome = store.create(player.getUniqueId(), player.getName(), name, player.hasPermission(UNLIMITED), System.currentTimeMillis());
        if (outcome.result() != ArtworkStore.Result.SAVED) { result(player, outcome.result()); return null; }
        Artwork artwork = outcome.artwork();
        artwork.approved = !approval() || moderator(player);
        if (!artwork.approved) store.flags(artwork);
        MapView view = maps.create(player.getWorld(), artwork);
        if (view == null) { store.delete(artwork); result(player, ArtworkStore.Result.UNAVAILABLE); return null; }
        return new CreatedCanvas(artwork, items.canvas(player, artwork, view));
    }

    void giveBrush(Player player) {
        if (!on()) { lang.send(player, "feature-off"); return; }
        if (!player.hasPermission(PAINT)) { lang.send(player, "denied"); return; }
        if (!roomFor(player, 1)) return;
        player.getInventory().addItem(items.brush(player));
        lang.send(player, "paint.brush-given");
    }

    /** Another map item of the artwork (the artist or staff). */
    void copy(Player player, Artwork artwork) {
        if (artwork == null) { result(player, ArtworkStore.Result.MISSING); return; }
        if (!artwork.artist.equals(player.getUniqueId()) && !moderator(player)) { lang.send(player, "denied"); return; }
        MapView view = maps.view(artwork);
        if (view == null) { result(player, ArtworkStore.Result.UNAVAILABLE); return; }
        if (!roomFor(player, 1)) return;
        player.getInventory().addItem(items.canvas(player, artwork, view));
        lang.send(player, "paint.copy-given", "name", artwork.name);
    }

    ArtworkStore.Result rename(Player player, Artwork artwork, String name) {
        if (artwork == null) return ArtworkStore.Result.MISSING;
        if (refusal(player, artwork) != null) return ArtworkStore.Result.BANNED;
        ArtworkStore.Result result = store.rename(artwork, name);
        if (result == ArtworkStore.Result.SAVED) changed(artwork, player);
        return result;
    }

    ArtworkStore.Result copies(Player player, Artwork artwork, boolean allowed) {
        if (artwork == null) return ArtworkStore.Result.MISSING;
        if (refusal(player, artwork) != null) return ArtworkStore.Result.BANNED;
        artwork.copyAllowed = allowed;
        return store.flags(artwork);
    }

    /** The artist deletes an own artwork (staff use {@link #moderate}). */
    ArtworkStore.Result deleteOwn(Player player, Artwork artwork) {
        if (artwork == null) return ArtworkStore.Result.MISSING;
        // locked, hidden, banned or reported: staff decide; the reports stay as evidence
        if (artwork.artist.equals(player.getUniqueId()) && !artwork.reports.isEmpty()) {
            String works = String.join(", ", store.byArtist(artwork.artist).stream().filter(a -> a.reports.isEmpty() && !a.locked && !a.hidden).map(a -> a.name).toList());
            lang.send(player, "paint.review-hold", "name", artwork.name, "works", works.isEmpty() ? "—" : works);
            return ArtworkStore.Result.REVIEW_HOLD;
        }
        if (refusal(player, artwork) != null) return ArtworkStore.Result.BANNED;
        int map = artwork.mapId;
        endStrokesOn(artwork);
        ArtworkStore.Result result = store.delete(artwork);
        if (result == ArtworkStore.Result.SAVED) maps.deleted(map);
        return result;
    }

    /** Ends every open stroke on the artwork (easel pens and screen editors) so a step is never shared. */
    void endPens(Artwork artwork) {
        for (Painter painter : painters.values()) if (painter.pen.target() == artwork) painter.pen.end();
        if (screen != null) screen.endStrokes(artwork.id);
    }

    void endStrokesOn(Artwork artwork) {
        endPens(artwork);
        for (Painter painter : painters.values()) {
            if (painter.pen.target() == artwork) painter.pen.end();
            if (painter.current == artwork) painter.current = null;

        }
    }

    /** Applies undo or redo to the selected artwork after rechecking access. */
    void undo(Player player, Artwork artwork, boolean undo) {
        Painter painter = painter(player);
        Artwork target = artwork;
        String refused = refusal(player, target);
        if (refused != null) { lang.send(player, refused, "reason", "-"); return; }
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, player.getLocation())) return;
        editHistory(player, target, undo);
    }

    void editHistory(Player player, Artwork target, boolean undo) {
        Painter painter = painter(player);
        endPens(target);
        store.pixels(target);
        boolean done = undo ? target.history().undo(target.canvas()) : target.history().redo(target.canvas());
        if (!done) { actionBar(player, lang.component(player, undo ? "paint.undo-empty" : "paint.redo-empty")); return; }
        target.changed();
        painting(painter, target);
        activate(painter);
        flush(player, painter, true);
        actionBar(player, lang.component(player, undo ? "paint.undone" : "paint.redone",
                "steps", undo ? target.history().undoSteps() : target.history().redoSteps()));
    }

    /** Clears the artwork selected in Tools as one undoable step. */
    void clear(Player player, Artwork target) {
        Painter painter = painter(player);
        String refused = refusal(player, target);
        if (refused != null) { lang.send(player, refused, "reason", "-"); return; }
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, player.getLocation())) return;
        endPens(target);
        painting(painter, target);
        PaintCanvas canvas = store.pixels(target);
        canvas.begin();
        canvas.clear();
        int[] step = canvas.end();
        if (step.length > 0) { target.history().push(step); target.changed(); }
        activate(painter);
        flush(player, painter, true);
        lang.send(player, "paint.cleared", "name", target.name);
    }

    void tool(Player player, PaintTool tool) { Painter painter = painter(player); painter.pen.end(); painter.brush.tool(tool); items.gesture(player, player.getInventory().getItemInMainHand(), tool); status(player, painter, false); }
    void colour(Player player, byte colour) { Painter painter = painter(player); painter.brush.colour(colour); status(player, painter, false); }
    void mirror(Player player, boolean on) { Painter painter = painter(player); painter.pen.end(); painter.brush.mirror(on); status(player, painter, false); }

    ArtworkStore.Result submit(Player player, Artwork artwork) {
        if (artwork == null || refusal(player, artwork) != null || !approval()) return ArtworkStore.Result.UNAVAILABLE;
        endPens(artwork);
        if (!store.persistCurrent(artwork)) return ArtworkStore.Result.UNAVAILABLE;
        artwork.submitted = true;
        return store.flags(artwork);
    }

    // ---- reports and moderation (the work is in PaintModeration) ----

    public Artwork reportable(Player p) { return moderation.reportable(p); }
    public void askReport(Player p, Artwork target) { moderation.askReport(p, target); }
    public void report(Player player, String reason) { moderation.report(player, reason); }
    void report(Player player, Artwork artwork, String reason) { moderation.report(player, artwork, reason); }
    void confirmDeletion(Player p, Artwork artwork) { moderation.confirmDeletion(p, artwork); }

    enum Moderation { HIDE, SHOW, LOCK, UNLOCK, APPROVE, DISMISS, DELETE }

    ArtworkStore.Result moderate(CommandSender actor, Artwork artwork, Moderation action) { return moderation.moderate(actor, artwork, action); }
    ArtworkStore.Result ban(CommandSender actor, UUID player, String name, String reason) { return moderation.ban(actor, player, name, reason); }
    ArtworkStore.Result unban(CommandSender actor, UUID player, String name) { return moderation.unban(actor, player, name); }
    /** Gives a moderator the preview map showing the chosen artwork (also hidden or pending ones), only to them. */
    void preview(Player moderatorPlayer, Artwork artwork) { preview(moderatorPlayer, artwork, null); }
    void preview(Player moderatorPlayer, Artwork artwork, UUID reporter) { moderation.preview(moderatorPlayer, artwork, reporter); }
    Map.Entry<UUID, String> player(String name) { return moderation.player(name); }

    /** Opens the screen editor where Core can draw it, else nothing (the caller explains the easel). */
    boolean openScreen(Player player, Artwork artwork) {
        if (screen == null || !screenEditor()) return false;
        try { return screen.open(player, artwork); }
        catch (RuntimeException | LinkageError failure) { plugin.owner.getLogger().log(Level.FINE, "Screen editor unavailable", failure); return false; }
    }

    Painter existing(UUID id) { return painters.get(id); }
    long previewTicks() { return previewTicks; }

    /** After the screen editor changed pixels: the same push and save path as the easel. */
    void screenChanged(Player player, Artwork artwork) {
        Painter painter = painter(player);
        painting(painter, artwork);
        int[] rect = artwork.canvas().takeDirty();
        if (rect != null) { changed(artwork, player); maps.push(artwork, rect); }
        activate(painter);
    }
}
