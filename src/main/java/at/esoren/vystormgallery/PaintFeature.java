package at.esoren.vystormgallery;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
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
 */
final class PaintFeature implements Listener {
    static final String PAINT = "vystormgallery.paint", UNLIMITED = "vystormgallery.paint.unlimited", MODERATE = "vystormgallery.paint.moderate";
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

    private final GalleryPlugin plugin;
    private final API core;
    private final Lang lang;
    final ArtworkStore store;
    final ArtworkMaps maps;
    final PaintItems items;
    final PaintMenus menus;
    private final ExecutorService writer;
    private final org.bukkit.NamespacedKey brushPreferences;
    private final Map<UUID, Painter> painters = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> blockedRecipes = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<UUID> active = java.util.Collections.synchronizedSet(new LinkedHashSet<>());
    private TaskGroup tasks;
    /** Online players by id (a seam for server checks with stand-in players). */
    java.util.function.Function<UUID, Player> online = Bukkit::getPlayer;
    private org.bukkit.scheduler.BukkitTask ticker;
    private long lastAutosave = now();
    PaintPanels panels;
    PaintScreen screen;

    private double reach = 5;
    private int holdTicks = 6, previewTicks = 2, autosaveTicks = 600;

    PaintFeature(GalleryPlugin plugin, API core, Lang lang) {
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

    boolean on() { return GalleryPlugin.enabled(plugin, Feature.PAINTING); }
    boolean approval() { return plugin.owner.getConfig().getBoolean(Feature.PAINT_APPROVAL.path, false); }
    boolean reports() { return GalleryPlugin.enabled(plugin, Feature.PAINT_REPORTS); }
    boolean protectFrames() { return GalleryPlugin.enabled(plugin, Feature.PAINT_PROTECT); }
    boolean screenEditor() { return GalleryPlugin.enabled(plugin, Feature.PAINT_SCREEN); }
    boolean moderator(Player player) { return player != null && player.hasPermission(MODERATE); }
    boolean moderator(CommandSender sender) { return !(sender instanceof Player) || sender.hasPermission(MODERATE); }
    Lang lang() { return lang; }
    GalleryPlugin plugin() { return plugin; }

    /** Reads {@code painting.*} on start and reload. */
    void load(ConfigurationSection config) {
        ConfigurationSection p = config == null ? null : config.getConfigurationSection("painting");
        store.limits(p == null ? ArtworkStore.DEFAULT_PER_PLAYER : p.getInt("max-per-player", ArtworkStore.DEFAULT_PER_PLAYER),
                p == null ? ArtworkStore.DEFAULT_TOTAL : p.getInt("max-total", ArtworkStore.DEFAULT_TOTAL));
        double r = p == null ? 5 : p.getDouble("easel.reach", 5);
        reach = Double.isFinite(r) ? Math.clamp(r, 2, 8) : 5;
        holdTicks = p == null ? 6 : Math.clamp(p.getInt("easel.hold-ticks", 6), 5, 20);
        previewTicks = p == null ? 2 : Math.clamp(p.getInt("easel.preview-ticks", 2), 1, 20);
        autosaveTicks = (p == null ? 30 : Math.clamp(p.getInt("autosave-seconds", 30), 5, 600)) * 20;
        for (Painter painter : painters.values()) { painter.pen.end(); painter.pen = new EaselPen(painter.brush, 4, holdTicks); }
        if (!on()) endAll();
        // approval switched on or off: pending artworks change what others see
        for (Artwork artwork : store.all()) if (!artwork.approved) maps.reattach(artwork);
    }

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
        ModernHooks.crafter(plugin.owner, this);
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

    private synchronized void activate(Painter painter) {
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
    private void changed(Artwork artwork, Player painterPlayer) {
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
    private void painting(Painter painter, Artwork artwork) {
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

    Artwork artwork(ItemFrame frame) {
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

    private void refuse(Player player, Painter painter, String key) {
        long now = now();
        if (!elapsed(now, painter.refusedAt, 20)) return;
        painter.refusedAt = now;
        var ban = store.ban(player.getUniqueId());
        try { actionBar(player, lang.component(player, key, "reason", ban == null || ban.reason().isEmpty() ? "-" : ban.reason())); }
        catch (RuntimeException failure) { plugin.owner.getLogger().log(Level.FINE, "Refusal not shown", failure); }
    }

    /** The action bar line; a failure to send it (a stand-in player, an odd platform) never stops painting. */
    private void actionBar(Player player, Component line) {
        try { core.compat().platform().sendActionBar(player, line); }
        catch (RuntimeException failure) { plugin.owner.getLogger().log(Level.FINE, "Action bar not sent", failure); }
    }

    // ---- inputs ----

    /** Right click with the brush in the main hand (entity, block or air). Returns true when it was taken for painting. */
    boolean rightClick(Player player, Cancellable event) {
        Painter painter = painter(player);
        long nanos = System.nanoTime();
        if (player.isSneaking()) {
            if (event != null) event.setCancelled(true);
            if (elapsed(nanos, painter.lastInputNanos, 150_000_000L)) {
                painter.lastInputNanos = nanos;
                painter.pen.end();
                Hit hit = look(player, painter, null);
                menus.openTools(player, hit == null ? painter.current : hit.artwork());
            }
            return true;
        }
        Hit hit = look(player, painter, null);
        if (hit == null) {
            long tick = now();
            if (!painter.pen.down() && elapsed(tick, painter.lastMiss, 200)) status(player, painter, true);
            painter.lastMiss = tick;
            return false;
        }
        Location at = hit.frame().getLocation();
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, at)) { painter.pen.end(); return true; }
        painter.strokeLocation = at;
        if (event != null) event.setCancelled(true);
        painter.lastInputNanos = nanos;
        String refused = refusal(player, hit.artwork());
        if (refused != null) { refuse(player, painter, refused); return true; }
        store.pixels(hit.artwork());
        boolean starting = !painter.pen.down();
        boolean picking = painter.brush.tool() == PaintTool.PICKER;
        painter.pen.press(now(), hit.artwork(), hit.point());
        if (picking) items.gesture(player, player.getInventory().getItemInMainHand(), painter.brush.tool());
        painting(painter, hit.artwork());
        activate(painter);
        if (starting) status(player, painter, false);
        flush(player, painter, false);
        return true;
    }

    /** Left click (attack on the frame, swing or left-click on the wall behind). */
    boolean leftClick(Player player, Cancellable event) {
        Painter painter = painter(player);
        long nanos = System.nanoTime();
        if (!elapsed(nanos, painter.lastInputNanos, 30_000_000L)) { if (event != null) event.setCancelled(true); return true; } // the swing of the same click
        Hit hit = look(player, painter, null);
        if (hit == null) return false;
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, hit.frame().getLocation())) { painter.pen.end(); return true; }
        if (event != null) event.setCancelled(true);
        painter.lastInputNanos = nanos;
        String refused = refusal(player, hit.artwork());
        if (refused != null) { refuse(player, painter, refused); return true; }
        store.pixels(hit.artwork());
        if (player.isSneaking()) { editHistory(player, hit.artwork(), true); return true; }
        PaintTool before = painter.brush.tool();
        painter.pen.click(hit.artwork(), hit.point());
        painting(painter, hit.artwork());
        activate(painter);
        if (before.shape()) actionBar(player, lang.component(player, before.key() + "-desc"));
        if (before == PaintTool.PICKER) {
            items.gesture(player, player.getInventory().getItemInMainHand(), painter.brush.tool());
            status(player, painter, false);
        }
        flush(player, painter, false);
        return true;
    }

    /** A placement needs a live click. Brush clicks also handle events cancelled to protect an artwork from rotation. */
    void onFrameClick(PlayerInteractEntityEvent event) {
        if (event instanceof ProtectionProbe || !(event.getRightClicked() instanceof ItemFrame frame) || !on()) return;
        Player player = event.getPlayer();
        if (!event.isCancelled() && GalleryPlugin.enabled(plugin, Feature.PAINT_FRAME_MAP)) {
            EquipmentSlot hand = event.getHand();
            ItemStack held = player.getInventory().getItem(hand);
            if (held != null && held.getType() == Material.MAP && frame.getItem().getType() == Material.AIR) {
                placeCanvas(event, frame, held);
                return;
            }
        }
        if (!items.isBrush(player.getInventory().getItemInMainHand())) return;
        Artwork artwork = artwork(frame);
        if (artwork == null) return;
        if (!artwork.artist.equals(player.getUniqueId()) && !player.isSneaking()) return; // others: the frame behaves as usual
        if (event.getHand() != EquipmentSlot.HAND) {
            if (plugin.flags.allowed(GalleryFlags.Key.PAINT_ARTWORKS, player, frame.getLocation())) event.setCancelled(true);
            return;
        }
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, frame.getLocation())) { painter(player).pen.end(); return; }
        if (!rightClick(player, event)) event.setCancelled(true);
    }

    private void placeCanvas(PlayerInteractEntityEvent event, ItemFrame frame, ItemStack held) {
        Player player = event.getPlayer();
        if (frame.isFixed() || player.getGameMode() == GameMode.SPECTATOR) return;
        event.setCancelled(true);
        EquipmentSlot hand = event.getHand();
        if (!mayCreate(player) || !plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, frame.getLocation())
                || !plugin.mayInteract(player, frame, hand)) return;
        CreatedCanvas canvas = createCanvas(player, null);
        if (canvas == null) return;
        frame.setItem(canvas.item());
        if (player.getGameMode() != GameMode.CREATIVE) {
            if (held.getAmount() == 1) player.getInventory().setItem(hand, null);
            else {
                held.setAmount(held.getAmount() - 1);
                player.getInventory().setItem(hand, held);
            }
        }
        lang.send(player, "paint.created", "name", canvas.artwork().name);
        lang.send(player, "paint.framed-hint");
    }

    /** Stage ACT, cancelled events too (air clicks arrive cancelled): brush clicks that aim at the player's artwork. */
    void onInteract(PlayerInteractEvent event) {
        if (!on() || event.useItemInHand() == Event.Result.DENY && event.getAction() != Action.LEFT_CLICK_BLOCK && event.getAction() != Action.LEFT_CLICK_AIR) return;
        Player player = event.getPlayer();
        if (!items.isBrush(player.getInventory().getItemInMainHand())) return;
        Action action = event.getAction();
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            // the off hand acts after the brush found nothing to do: never let it place or use something on a canvas
            Painter painter = painters.get(player.getUniqueId());
            Hit hit = painter == null ? null : look(player, painter, null);
            if (hit != null && plugin.flags.allowed(GalleryFlags.Key.PAINT_ARTWORKS, player, hit.frame().getLocation())) event.setCancelled(true);
            return;
        }
        if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) rightClick(player, event);
        else if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) leftClick(player, event);
    }

    /** Stage ACT: the artist hits an artwork frame with the brush (one dot, the map stays in the frame). */
    void onFrameHit(EntityDamageEvent damage) {
        if (!(damage instanceof EntityDamageByEntityEvent event) || !(event.getEntity() instanceof ItemFrame frame) || !(event.getDamager() instanceof Player player) || !on()) return;
        if (!items.isBrush(player.getInventory().getItemInMainHand())) return;
        Artwork artwork = artwork(frame);
        if (artwork == null || !artwork.artist.equals(player.getUniqueId())) return;
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, frame.getLocation())) { painter(player).pen.end(); return; }
        event.setCancelled(true);
        leftClick(player, null);
    }

    /** Swings: left clicks on fixed frames raise no damage event (LESSONS 2026-11-17). */
    @EventHandler(priority = EventPriority.NORMAL)
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING || !on()) return;
        Player player = event.getPlayer();
        if (!painters.containsKey(player.getUniqueId()) || !items.isBrush(player.getInventory().getItemInMainHand())) return;
        leftClick(player, null);
    }

    /** Sneak + mouse wheel with the brush: next or previous tool. Switching to the brush shows how to paint. */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent event) {
        if (!on()) return;
        Player player = event.getPlayer();
        ItemStack before = player.getInventory().getItem(event.getPreviousSlot());
        if (player.isSneaking() && items.isBrush(before)) {
            int direction = Cycle.scroll(event.getPreviousSlot(), event.getNewSlot());
            if (direction == 0) return;
            event.setCancelled(true);
            Painter painter = painter(player);
            painter.pen.end();
            painter.brush.tool(painter.brush.tool().step(direction));
            items.gesture(player, before, painter.brush.tool());
            status(player, painter, false);
            return;
        }
        if (items.isBrush(player.getInventory().getItem(event.getNewSlot()))) {
            Painter painter = painter(player);
            items.gesture(player, player.getInventory().getItem(event.getNewSlot()), painter.brush.tool());
            painter.statusAt = Long.MIN_VALUE;
            status(player, painter, true);
        }
    }

    private void saveBrush(Player player, Painter painter) {
        player.getPersistentDataContainer().set(brushPreferences, org.bukkit.persistence.PersistentDataType.STRING, painter.brush.encode());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (screen != null) screen.forget(id);
        Painter painter = painters.remove(id);
        active.remove(id);
        blockedRecipes.remove(id);
        if (painter != null) {
            saveBrush(event.getPlayer(), painter);
            painter.pen.end();

        }
        for (Artwork artwork : store.byArtist(id)) store.savePixels(artwork);
        maps.forget(id);
        if (panels != null) panels.forget(id);
        menus.forget(id);
    }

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

    // ---- frame protection and copies ----

    private boolean mayRemove(Entity actor, Artwork artwork) {
        if (actor instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) actor = shooter;
        return actor instanceof Player player && (artwork.artist.equals(player.getUniqueId()) || moderator(player));
    }

    /** Stage PROTECT: only the artist and staff take an artwork out of its frame; explosions and mobs never do. */
    void protectFrame(EntityDamageEvent event) {
        if (!protectFrames() || !(event.getEntity() instanceof ItemFrame frame)) return;
        Artwork artwork = artwork(frame);
        if (artwork == null) return;
        Entity actor = event instanceof EntityDamageByEntityEvent byEntity ? byEntity.getDamager() : null;
        if (actor != null && mayRemove(actor, artwork)) return;
        event.setCancelled(true);
        if (actor instanceof Player player) actionBar(player, lang.component(player, "paint.frame-protected", "artist", artwork.artistName));
    }

    /** Stage PROTECT: only the artist and staff turn an artwork in its frame (the artist's brush is handled at ACT). */
    void protectRotation(PlayerInteractEntityEvent event) {
        if (event instanceof ProtectionProbe || !protectFrames() || !(event.getRightClicked() instanceof ItemFrame frame)) return;
        Artwork artwork = artwork(frame);
        if (artwork == null || artwork.artist.equals(event.getPlayer().getUniqueId()) || moderator(event.getPlayer())) return;
        if (items.isBrush(event.getPlayer().getInventory().getItemInMainHand()) && event.getPlayer().isSneaking()) return; // opens the own tools at ACT
        event.setCancelled(true);
        actionBar(event.getPlayer(), lang.component(event.getPlayer(), "paint.frame-protected", "artist", artwork.artistName));
    }

    /** Stage PROTECT: the frame of an artwork does not break by explosions or other players; a missing wall still drops it. */
    void protectBreak(HangingBreakEvent event) {
        if (!protectFrames() || !(event.getEntity() instanceof ItemFrame frame)) return;
        Artwork artwork = artwork(frame);
        if (artwork == null) return;
        if (event.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION) { event.setCancelled(true); return; }
        if (!(event instanceof HangingBreakByEntityEvent byEntity) || byEntity.getRemover() == null) {
            // Let the server drop the original frame contents when its support is removed.
            return;
        }
        if (mayRemove(byEntity.getRemover(), artwork)) return;
        event.setCancelled(true);
        Entity remover = byEntity.getRemover();
        if (remover instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) remover = shooter;
        if (remover instanceof Player player) actionBar(player, lang.component(player, "paint.frame-protected", "artist", artwork.artistName));
    }

    /**
     * Whether a crafting grid may turn an artwork map into something: only plain copies (filled map + empty maps),
     * and only by the artist or when the artist allows copies. Zooming (paper) would make a new map without the picture.
     */
    boolean mayCraft(ItemStack[] matrix, Player crafter) {
        Artwork artwork = null;
        boolean emptyMap = false, other = false;
        for (ItemStack item : matrix) {
            if (item == null || item.getType() == Material.AIR) continue;
            Artwork found = artwork(item);
            if (found != null) artwork = found;
            else if (item.getType() == Material.MAP) emptyMap = true;
            else other = true;
        }
        if (artwork == null) return true;
        if (other || !emptyMap) return false;
        return artwork.copyAllowed || crafter != null && (artwork.artist.equals(crafter.getUniqueId()) || moderator(crafter));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (!on()) return;
        Player crafter = null; // not event.getView(): InventoryView changed from class to interface after 1.20.6
        for (org.bukkit.entity.HumanEntity viewer : event.getInventory().getViewers()) if (viewer instanceof Player p) { crafter = p; break; }
        if (event.getInventory().getResult() != null && !mayCraft(event.getInventory().getMatrix(), crafter)) {
            event.getInventory().setResult(null);
            if (crafter != null && blockedRecipes.add(crafter.getUniqueId())) actionBar(crafter, lang.component(crafter, "paint.copy-refused"));
        } else if (crafter != null) blockedRecipes.remove(crafter.getUniqueId());
    }

    /** Stage PROTECT: the same rule when the result is taken (another plugin may have put a result back). */
    void onCraft(CraftItemEvent event) {
        if (!on()) return;
        Player crafter = event.getWhoClicked() instanceof Player p ? p : null;
        if (!mayCraft(event.getInventory().getMatrix(), crafter)) event.setCancelled(true);
    }

    /**
     * Stage PROTECT: the cartography table. Taking its result with an artwork in the map slot is allowed only for a
     * copy (empty map in the second slot) by the artist or when copies are allowed; locking and zooming make new maps.
     * Spigot fires no prepare event for this table, so the click on the result slot is what is checked.
     */
    void onCartography(InventoryClickEvent event) {
        if (!on()) return;
        Inventory top = core.compat().inventory().top(event.getView());
        if (top == null || top.getType() != InventoryType.CARTOGRAPHY || event.getRawSlot() != 2) return;
        Player clicker = event.getWhoClicked() instanceof Player p ? p : null;
        String refused = cartography(top.getItem(0), top.getItem(1), clicker);
        if (refused == null) return;
        event.setCancelled(true);
        if (clicker != null) actionBar(clicker, lang.component(clicker, refused));
    }

    /** Null when the cartography table may hand out its result, else the language key of the refusal. */
    String cartography(ItemStack map, ItemStack second, Player clicker) {
        Artwork artwork = artwork(map);
        if (artwork == null) return null;
        boolean copy = second != null && second.getType() == Material.MAP;
        if (!copy) return "paint.cartography-refused";
        return artwork.copyAllowed || clicker != null && (artwork.artist.equals(clicker.getUniqueId()) || moderator(clicker)) ? null : "paint.copy-refused";
    }

    /** The crafter block (1.21+): automatic copies only when the artist allows copies. */
    boolean mayAutoCraft(ItemStack result) {
        Artwork artwork = artwork(result);
        return artwork == null || artwork.copyAllowed && result.getAmount() >= 2; // a copy gives two or more maps, zooming one
    }

    // ---- actions (menus, panels and commands) ----

    /** Sends the outcome of a store call. */
    void result(CommandSender sender, ArtworkStore.Result result) {
        if (result == ArtworkStore.Result.REVIEW_HOLD) return;
        lang.send(sender, "paint.result-" + result.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                "max", store.perPlayer(), "total", store.total());
    }

    private boolean roomFor(Player player, int items) {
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

    private boolean mayCreate(Player player) {
        if (!on()) { lang.send(player, "feature-off"); return false; }
        if (!player.hasPermission(PAINT)) { lang.send(player, "denied"); return false; }
        var ban = store.ban(player.getUniqueId());
        if (ban == null) return true;
        lang.send(player, "paint.banned", "reason", ban.reason().isEmpty() ? "-" : ban.reason());
        return false;
    }

    private record CreatedCanvas(Artwork artwork, ItemStack item) {}

    private CreatedCanvas createCanvas(Player player, String requestedName) {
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
    private void endPens(Artwork artwork) {
        for (Painter painter : painters.values()) if (painter.pen.target() == artwork) painter.pen.end();
        if (screen != null) screen.endStrokes(artwork.id);
    }

    private void endStrokesOn(Artwork artwork) {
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

    private void editHistory(Player player, Artwork target, boolean undo) {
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

    // ---- reports and moderation ----

    /** {@code /vgallery report [reason]} on the looked-at artwork. */
    Artwork reportable(Player p) {
        if (!on() || !reports() || !p.hasPermission(PAINT) || store.readOnly()) return null;
        Artwork target = targetArtwork(p);
        if (target == null || target.artist.equals(p.getUniqueId()) || target.reports.containsKey(p.getUniqueId())) return null;
        var shown = maps.shown(target.id, p);
        return shown == ArtworkMaps.Shown.PICTURE || shown == ArtworkMaps.Shown.PUBLISHED ? target : null;
    }
    private Artwork targetArtwork(Player p) {
        return core.compat().gameplay().getTargetEntity(p, 6) instanceof ItemFrame frame ? artwork(frame) : null;
    }
    void askReport(Player p, Artwork target) {
        core.dialogs().prompt(plugin.owner, p, lang.plain(p, "qol.report", "name", target.name, "artist", target.artistName),
                lang.ref("qol.reason"), "", reason -> {
                    if (reportable(p) == target) report(p, reason); else lang.send(p, "paint.look-at-artwork");
                }, () -> plugin.hub(p), who -> who.isOnline() && who.hasPermission(PAINT) && on() && reports());
    }
    void report(Player player, String reason) {
        if (!reports()) { lang.send(player, "feature-off"); return; }
        if (!player.hasPermission(PAINT)) { lang.send(player, "denied"); return; }
        Painter reporter = painter(player);
        long now = now();
        if (!elapsed(now, reporter.reportedAt, 200)) { lang.send(player, "paint.report-wait", "seconds", (219 - (now - reporter.reportedAt)) / 20); return; }
        Artwork artwork = targetArtwork(player);
        if (artwork == null || maps.shown(artwork.id, player) == ArtworkMaps.Shown.HIDDEN || maps.shown(artwork.id, player) == ArtworkMaps.Shown.PENDING) { lang.send(player, "paint.look-at-artwork"); return; }
        report(player, artwork, reason);
    }

    void report(Player player, Artwork artwork, String reason) {
        ArtworkStore.Result result = store.report(artwork, player.getUniqueId(), player.getName(), reason, System.currentTimeMillis(), maps.shown(artwork.id, player) == ArtworkMaps.Shown.PUBLISHED);
        if (result == ArtworkStore.Result.PENDING) {
            store.pendingActions.add("REPORT " + artwork.id + " · " + player.getName());
            painter(player).reportedAt = now();
        }
        if (result != ArtworkStore.Result.SAVED) { lang.send(player, result == ArtworkStore.Result.DUPLICATE ? "paint.report-duplicate" : "paint.result-" + result.name().toLowerCase(Locale.ROOT).replace('_', '-'), "max", store.perPlayer(), "total", store.total()); return; }
        painter(player).reportedAt = now();
        lang.send(player, "paint.reported", "name", artwork.name);
        if (artwork.reports.size() > 1) return;
        plugin.owner.getLogger().info("Artwork report: " + player.getName() + " reported " + artwork.shortId() + " \"" + artwork.name + "\" by "
                + artwork.artistName + (reason == null || reason.isBlank() ? "" : ": " + reason.strip()) + " (" + artwork.reports.size() + " reports)");
        int reports = artwork.reports.size();
        GalleryPlugin.eachPlayer(plugin, online -> { // each on his own thread (Folia)
            if (moderator(online)) lang.send(online, "paint.report-notice", "name", artwork.name, "artist", artwork.artistName,
                    "reporter", player.getName(), "count", reports, "id", artwork.shortId());
        });
    }

    void confirmDeletion(Player p, Artwork artwork) {
        core.dialogs().confirm(plugin.owner, p, lang.ref("paint.menu-delete"), lang.plain(p, "qol.delete", "name", artwork.name, "artist", artwork.artistName, "id", artwork.id),
                () -> { if (on() && moderator(p) && store.get(artwork.id) == artwork) PaintCommands.apply(this, p, artwork, Moderation.DELETE); },
                () -> {}, who -> who.isOnline() && on() && moderator(who) && who.hasPermission("vystormgallery.use"));
    }

    enum Moderation { HIDE, SHOW, LOCK, UNLOCK, APPROVE, DISMISS, DELETE }

    /** A staff action on an artwork; one audit line in the console for each. */
    ArtworkStore.Result moderate(CommandSender actor, Artwork artwork, Moderation action) {
        if (!moderator(actor)) return ArtworkStore.Result.BANNED;
        if (store.readOnly()) return ArtworkStore.Result.UNAVAILABLE;
        if (artwork == null || store.get(artwork.id) != artwork) return ArtworkStore.Result.MISSING;
        int map = artwork.mapId;
        ArtworkStore.Result result;
        switch (action) {
            case HIDE, SHOW -> { artwork.hidden = action == Moderation.HIDE; if (artwork.hidden) endStrokesOn(artwork); result = store.flags(artwork); maps.reattach(artwork); }
            case LOCK, UNLOCK -> { artwork.locked = action == Moderation.LOCK; if (artwork.locked) endStrokesOn(artwork); result = store.flags(artwork); }
            case APPROVE -> {
                if (!artwork.submitted) return ArtworkStore.Result.INVALID;
                endPens(artwork);
                if (!store.persistCurrent(artwork) || !store.publishPixels(artwork)) return ArtworkStore.Result.UNAVAILABLE;
                artwork.approved = true;
                result = store.flags(artwork);
                maps.reattach(artwork);
            }
            case DISMISS -> result = store.clearReports(artwork);
            default -> { endStrokesOn(artwork); result = store.delete(artwork); if (result == ArtworkStore.Result.SAVED) maps.deleted(map); }
        }
        if (result == ArtworkStore.Result.PENDING) store.pendingActions.add(action + " " + artwork.id);
        if (result == ArtworkStore.Result.SAVED) audit(actor, action.name().toLowerCase(Locale.ROOT), artwork, null);
        return result;
    }

    ArtworkStore.Result ban(CommandSender actor, UUID player, String name, String reason) {
        if (!moderator(actor)) return ArtworkStore.Result.BANNED;
        ArtworkStore.Result result = store.ban(player, name, reason, actor.getName(), System.currentTimeMillis());
        if (result == ArtworkStore.Result.PENDING) store.pendingActions.add("BAN " + player);
        if (result == ArtworkStore.Result.SAVED || result == ArtworkStore.Result.PENDING) {
            Painter painter = painters.get(player);
            if (painter != null) painter.pen.end();
            if (screen != null) screen.forget(player);
            plugin.owner.getLogger().info("Artwork moderation: " + actor.getName() + " banned " + name + " from painting" + (reason == null || reason.isBlank() ? "" : ": " + reason.strip()));
            Player online = Bukkit.getPlayer(player);
            if (online != null) lang.send(online, "paint.banned", "reason", reason == null || reason.isBlank() ? "-" : reason.strip());
        }
        return result;
    }

    ArtworkStore.Result unban(CommandSender actor, UUID player, String name) {
        if (!moderator(actor)) return ArtworkStore.Result.BANNED;
        ArtworkStore.Result result = store.unban(player);
        if (result == ArtworkStore.Result.PENDING) store.pendingActions.add("UNBAN " + player);
        if (result == ArtworkStore.Result.SAVED) plugin.owner.getLogger().info("Artwork moderation: " + actor.getName() + " lifted the painting ban of " + name);
        return result;
    }

    private void audit(CommandSender actor, String action, Artwork artwork, String detail) {
        plugin.owner.getLogger().info("Artwork moderation: " + actor.getName() + " " + action + " " + artwork.id + " \"" + artwork.name
                + "\" by " + artwork.artistName + (detail == null ? "" : " (" + detail + ")"));
    }

    /** Gives a moderator the preview map showing the chosen artwork (also hidden or pending ones), only to them. */
    void preview(Player moderatorPlayer, Artwork artwork) { preview(moderatorPlayer, artwork, null); }

    void preview(Player moderatorPlayer, Artwork artwork, UUID reporter) {
        if (!moderator(moderatorPlayer) || artwork == null) return;
        store.pixels(artwork);
        MapView view = maps.previewView(moderatorPlayer.getWorld());
        maps.preview(moderatorPlayer, artwork, reporter);
        boolean has = false;
        for (ItemStack item : moderatorPlayer.getInventory().getContents()) if (PaintItems.mapId(item) == view.getId()) has = true;
        if (!has) {
            if (!roomFor(moderatorPlayer, 1)) { menus.reviewDetail(moderatorPlayer, artwork.id, false); return; }
            moderatorPlayer.getInventory().addItem(items.preview(moderatorPlayer, view));
        }
        moderatorPlayer.sendMap(view);
        lang.send(moderatorPlayer, "paint.preview-shown", "name", artwork.name, "artist", artwork.artistName);
        core.compat().platform().sendMessage(moderatorPlayer, Component.text("/vgallery artworks review " + artwork.id).clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/vgallery artworks review " + artwork.id)));
    }

    /** A player for a ban: an online name, a known artist name or a UUID; never a lookup over the network. */
    Map.Entry<UUID, String> player(String name) {
        if (name == null || name.isBlank()) return null;
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return Map.entry(online.getUniqueId(), online.getName());
        for (Artwork artwork : store.all()) if (artwork.artistName.equalsIgnoreCase(name)) return Map.entry(artwork.artist, artwork.artistName);
        for (ArtworkStore.Ban ban : store.bans()) if (ban.name().equalsIgnoreCase(name)) return Map.entry(ban.player(), ban.name());
        try { UUID id = UUID.fromString(name); return Map.entry(id, name); } catch (IllegalArgumentException notAnId) { return null; }
    }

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
