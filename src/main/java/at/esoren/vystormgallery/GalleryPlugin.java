package at.esoren.vystormgallery;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Art;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Vystorm Gallery: right-click a painting with an empty hand, then scroll the mouse wheel to flip through every motif
 * that fits the wall; right-click again to keep it. Sneak + right-click flips one motif without entering scroll mode.
 * Protection plugins are respected because the click runs after them and is ignored when they cancel it.
 */
public final class GalleryPlugin implements Listener {
    final JavaPlugin owner;

    GalleryPlugin(JavaPlugin owner) { this.owner = owner; }

    private record Session(UUID painting, long lastActive, Art original, Art last) {}

    private final Map<UUID, Session> sessions = new java.util.concurrent.ConcurrentHashMap<>();
    private final PaintingUndo undo = new PaintingUndo();
    /** The Core hub; set first thing in onEnable. */
    GalleryFlags flags = GalleryFlags.NONE;
    private API core;
    private Lang lang;
    private TaskGroup tasks;
    private Cycle.Mode mode = Cycle.Mode.FIT;
    private Set<String> excluded = Set.of();
    private long timeoutMillis = 20_000;
    private double maxDistance = 8;
    private boolean sneakFlip = true;
    private boolean sound = true;
    private boolean selectOnPlace = true, brush = true, favouritesOn = true;
    static final int MAX_FAVOURITES = 54;
    private org.bukkit.NamespacedKey favouritesKey;
    private org.bukkit.NamespacedKey albumKey;
    private org.bukkit.NamespacedKey brushKey;
    private PaintingLock lock;
    private Slideshow slideshow;
    private SlideshowPlaylist playlist;
    private Exhibitions exhibitions;
    private GuidedTours tours;
    private GalleryPanels galleryPanels;
    /** True while {@link #mayInteract} asks the protection plugins, so our own click handlers stay out of it. */
    private boolean probing;
    final BrowserFilter motifFilter = new BrowserFilter();
    private ExhibitionStore exhibitionStore;
    /** Every feature switch as read in load(); null (= all on) until then and in tests that build the plugin by hand. */
    private Feature.Switches switches;

    /** Minimum Vystorm Core: placeholders through api.placeholders(). */
    static final String MIN_CORE = GalleryBootstrap.MIN_CORE;

    /** Whether a feature (and gallery.enabled) is on; static so menus and mocked plugins in tests read the real field. */
    static boolean enabled(GalleryPlugin plugin, Feature feature) {
        Feature.Switches current = plugin == null ? null : plugin.switches;
        return current == null ? feature.defaultOn : current.on(feature);
    }

    private boolean on(Feature feature) { return enabled(this, feature); }

    /** True (and the shared off message sent) when one of the features is switched off. */
    private boolean off(CommandSender sender, Feature... features) {
        for (Feature feature : features) {
            if (on(feature)) continue;
            lang.send(sender, "feature-off");
            return true;
        }
        return false;
    }

    /** True (and the switch named) when a feature this one depends on is switched off. */
    private boolean needs(CommandSender sender, Feature needed) {
        if (on(needed)) return false;
        lang.send(sender, "feature-needs", "switch", needed.path, "name", lang.plain(sender, needed.label()));
        return true;
    }

    public void onEnable() {
        core = CoreApi.api().orElseThrow();

        core.admin().updates().spigot(owner, 140049);
        if (!PaintingCompat.access().previews()) owner.getLogger().info("Painting previews unavailable: using ordinary painting icons and readable motif names on this server.");
        owner.saveDefaultConfig();
        lang = core.lang().register(owner);
        flags = GalleryFlags.create(CoreApi.has("area-flags"), core, owner, lang);

        exhibitionStore = new ExhibitionStore(owner.getDataFolder().toPath().resolve("exhibitions.yml"), owner.getLogger(), core.data().files());
        tours = new GuidedTours(this, core.data().files(), exhibitionStore, owner.getDataFolder().toPath().resolve("tours.yml"));
        exhibitions = new Exhibitions(this, core, exhibitionStore);
        brushKey = new org.bukkit.NamespacedKey(owner, "motif");
        favouritesKey = new org.bukkit.NamespacedKey(owner, "favourites");
        albumKey = new org.bukkit.NamespacedKey(owner, "album");
        lock = new PaintingLock(this, core.compat().platform());
        slideshow = new Slideshow(this, core.compat().platform());
        playlist = new SlideshowPlaylist(this);
        paint = new PaintFeature(this, core, lang);
        load();
        MotifScreen.register(core, owner, arts());
        owner.getServer().getPluginManager().registerEvents(this, owner);
        owner.getServer().getPluginManager().registerEvents(new MotifMenu.Clicks(this, core.compat()), owner);
        owner.getServer().getPluginManager().registerEvents(new PlaylistMenu.Clicks(this, core.compat()), owner);
        owner.getServer().getPluginManager().registerEvents(exhibitions, owner);
        owner.getServer().getPluginManager().registerEvents(tours, owner);
        try {
            galleryPanels = GalleryPanels.register(this, core, exhibitions, exhibitionStore);
        } catch (RuntimeException failure) { owner.getLogger().fine("Panels unavailable; using chest menus: " + failure); }
        if (galleryPanels == null) core.gui().registerMenu(owner, "exhibitions", lang.ref("exhibitions.title"), Material.PAINTING,
                p -> on(Feature.EXHIBITIONS) && p.hasPermission("vystormgallery.use"), p -> exhibitions.list(p, 0),
                Vystorm.vystorm_core._uiMethods.menu.MenuCategory.COMMUNITY.group(), lang.ref("exhibitions.description"));
        owner.getServer().getPluginManager().registerEvents(slideshow, owner);
        handleSharedEvents(core.priority().stages());
        enablePainting();
        tasks = core.tasks().of(owner, "gallery-sessions");
        tasks.timer(1L, 1L, this::tick);
        slideshow.scan();
        tasks.timer(20L, 20L, slideshow::tick);
        tasks.timer(10L, 10L, tours::tick);
        core.settings().config().register(owner, "config.yml", this::load);
        declareSwitches(core.settings().config(), owner, lang);
        try { registerPlaceholders(core.placeholders()); }
        catch (RuntimeException failure) { owner.getLogger().log(java.util.logging.Level.WARNING, "Placeholders not registered", failure); }
        // names of the exhibition owners for the rankings, looked up once here so the rankings never read a player file
        for (ExhibitionStore.Exhibition exhibition : exhibitionStore.all()) ownerNames.computeIfAbsent(exhibition.owner(), GalleryPlugin::lookUpName);
        rankingsReady = true;
        applyRankings();
        registerCommands();
    }

    // ---- painting in game (1.22.0) ----

    private PaintFeature paint;

    PaintFeature paint() { return paint; }

    /** Artwork store, easel, menus (panels where Core offers them, else chests and a /vmenu entry) and the screen editor. */
    private void enablePainting() {
        paint.enable(core.priority().stages());
        try { paint.panels = PaintPanels.register(this, core, paint); }
        catch (RuntimeException failure) { owner.getLogger().fine("Paint panels unavailable; using chest menus: " + failure); }
        if (paint.panels == null) core.gui().registerMenu(owner, "artworks", lang.ref("paint.menu-mine"), Material.FILLED_MAP,
                p -> on(Feature.PAINTING) && p.hasPermission(PaintFeature.PAINT), p -> paint.menus.mine(p, 0),
                Vystorm.vystorm_core._uiMethods.menu.MenuCategory.COMMUNITY.group(), lang.ref("paint.menu-description"));
        try { paint.screen = new PaintScreen(this, core, paint); }
        catch (RuntimeException | LinkageError failure) { owner.getLogger().fine("Screen editor unavailable: " + failure); }
    }

    // ---- rankings gallery:votes and gallery:paintings (1.20.0, Core 0.67.0) ----

    /** Last known names of exhibition owners: filled once at the start, then from online players and when they leave. */
    private final Map<UUID, String> ownerNames = new java.util.concurrent.ConcurrentHashMap<>();
    /** Set once the placeholders are registered at start; reloads before that do not offer rankings yet. */
    private boolean rankingsReady, rankingsRefused;

    private static String lookUpName(UUID id) {
        String name = org.bukkit.Bukkit.getOfflinePlayer(id).getName();
        return name == null ? id.toString().substring(0, 8) : name;
    }

    /** The name shown in the rankings: an online player's current name, else the remembered one; never reads a player file. */
    String rankingName(UUID id) {
        Player online = org.bukkit.Bukkit.getPlayer(id);
        if (online != null) { ownerNames.put(id, online.getName()); return online.getName(); }
        return ownerNames.getOrDefault(id, id.toString().substring(0, 8));
    }

    /** Offers or removes the rankings after the switches were read; nothing at all on a Core older than 0.67.0. */
    void applyRankings() {
        if (core == null) return;
        Throwable refused = rankings(CoreApi.has("placeholder-rankings"), owner, core::placeholders,
                on(Feature.RANKINGS) && on(Feature.EXHIBITIONS), () -> exhibitionStore == null ? List.of() : exhibitionStore.all(),
                this::rankingName, key -> lang == null ? key : lang.ref(key));
        if (refused != null && !rankingsRefused) {
            rankingsRefused = true;
            java.util.logging.Logger log = owner.getLogger();
            if (log != null) log.warning("Rankings not offered: " + refused);
        }
    }

    /**
     * Declares (or removes) the rankings when Core has rankings. The class naming Core's ranking types is only loaded
     * inside this check. Returns the refusal (logged once by the caller), null when it worked or there was nothing to do.
     */
    static Throwable rankings(boolean coreHasRankings, org.bukkit.plugin.Plugin plugin,
                              java.util.function.Supplier<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> registry,
                              boolean on, java.util.function.Supplier<java.util.Collection<ExhibitionStore.Exhibition>> exhibitions,
                              java.util.function.Function<UUID, String> names, java.util.function.UnaryOperator<String> ref) {
        if (!coreHasRankings) return null;
        try {
            GalleryRankings.apply(plugin, registry.get(), on, exhibitions, names, ref);
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }

    /** Applies the tutorial switch to the registered Core menu. */
    void registerTutorial() {
        if (!owner.getConfig().getBoolean(Feature.TUTORIAL.path, true)) {
            core.gui().unregisterMenu(owner, "tutorial");
            return;
        }
        try { core.registerTutorial(owner); } catch (RuntimeException noTutorial) { owner.getLogger().fine("Tutorial not registered: " + noTutorial); }
    }

    /** Every switch in /vadmin features with its one-line description in the admin's language. */
    static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Lang lang) {
        for (Feature feature : Feature.values()) {
            config.feature(plugin, feature.path, lang.ref(feature.label()), lang.ref(feature.description()));
        }
    }

    /** Registers /vgallery once; the subcommands of switched-off features stay out of help and tab completion (asked live). */
    private void registerCommands() {
        core.command().register(owner, lang, commandSpec(this));
    }

    /** The namespace {@code gallery}: album, exhibitions and tours (server thread; empty while switched off). */
    void registerPlaceholders(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface registry) {
        GalleryPlaceholders.register(registry, owner, new GalleryPlaceholders.Source() {
            @Override public boolean on(Feature feature) { return GalleryPlugin.this.on(feature); }
            @Override public MotifAlbum album(Player player) { return GalleryPlugin.this.album(player); }
            @Override public List<Cycle.Variant> motifs() { return collectible(); }
            @Override public java.util.Collection<ExhibitionStore.Exhibition> exhibitions() { return exhibitionStore == null ? List.of() : exhibitionStore.all(); }
            @Override public boolean touring(Player player) { return tours != null && tours.touring(player); }
        }, key -> lang == null ? key : lang.ref(key));
    }

    public void onDisable() {
        if (paint != null) {
            if (paint.screen != null) paint.screen.closeAll();
            if (paint.panels != null) paint.panels.close();
            paint.disable();
        }
        if (galleryPanels != null) { galleryPanels.close(); galleryPanels = null; }
        if (tours != null) tours.close();
        sessions.clear();
        undo.clear();
        if (slideshow != null) slideshow.clear();
        if (core != null) core.settings().config().unregister(owner);
    }

    /** The YAML error of config.yml found by the last load ("line L, column C: ..."), null when it parsed. */
    private String configProblem;
    private boolean configLoaded;

    /**
     * Reads config.yml for start and reload. A file with a YAML error is left byte-identical and the error logged once;
     * false is returned so that a reload keeps the last good settings (Bukkit would hand back the jar defaults).
     */
    boolean readConfig() {
        configProblem = YamlCheck.problem(new java.io.File(owner.getDataFolder(), "config.yml"));
        if (configProblem != null) {
            owner.getLogger().severe("config.yml has a YAML error at " + configProblem + ". The file was left unchanged; "
                    + (configLoaded ? "the last working settings stay in use." : "the default settings are used.") + " Fix it and run /vgallery reload.");
            return false;
        }
        owner.reloadConfig();
        return true;
    }

    private void load() {
        if (!readConfig() && configLoaded) return;
        configLoaded = true;
        Feature.Switches before = switches;
        switches = Feature.Switches.read(owner.getConfig());
        if (lang != null) lang.reload();
        if (before == null || before.on(Feature.TUTORIAL) != switches.on(Feature.TUTORIAL)) registerTutorial();
        mode = mode(owner.getConfig().getString("mode", "fit"), switches);
        excluded = excluded(owner.getConfig().getStringList("excluded"), switches);
        timeoutMillis = Math.max(3, owner.getConfig().getInt("scroll-timeout-seconds", 20)) * 1000L;
        double distance = owner.getConfig().getDouble("max-distance", 8);
        maxDistance = Double.isFinite(distance) ? Math.max(2, distance) : 8; // NaN/Infinity would disable every distance check
        sneakFlip = on(Feature.SNEAK_FLIP);
        sound = on(Feature.SOUND);
        selectOnPlace = on(Feature.SELECT_ON_PLACE) && on(Feature.SCROLL);
        brush = on(Feature.BRUSH);
        favouritesOn = on(Feature.FAVOURITES);
        lock.load(owner.getConfig().getConfigurationSection("lock"));
        lock.switches(on(Feature.LOCK), on(Feature.LOCK_BREAK), on(Feature.LOCK_EXPLOSIONS));
        slideshow.load(owner.getConfig().getConfigurationSection("slideshow"));
        slideshow.enabled(on(Feature.SLIDESHOW));
        if (paint != null) paint.load(owner.getConfig());
        if (exhibitionStore != null) exhibitionStore.limits(owner.getConfig().getInt("exhibitions.max-per-owner", ExhibitionStore.DEFAULT_PER_OWNER),
                owner.getConfig().getInt("exhibitions.max-paintings", ExhibitionStore.DEFAULT_PAINTINGS));
        if (!on(Feature.SCROLL)) sessions.clear();
        if (tours != null && !tours.enabled()) tours.endAll();
        if (rankingsReady) applyRankings();   // rankings.enabled, exhibitions.enabled and gallery.enabled apply without a restart
        // help and tab completion ask the switches live; only send online players their command list again
        if (before != null && !before.equals(switches)) {
            try { core.command().refresh(); }
            catch (RuntimeException failure) { owner.getLogger().log(java.util.logging.Level.WARNING, "Command list not sent again", failure); }
        }
    }

    /** The configured size mode; resize.enabled off means same-size, whatever mode says. */
    static Cycle.Mode mode(String configured, Feature.Switches switches) {
        return !switches.on(Feature.RESIZE) || "same-size".equalsIgnoreCase(configured) ? Cycle.Mode.SAME_SIZE : Cycle.Mode.FIT;
    }

    /** The excluded motif keys; excluded-motifs.enabled off means none. */
    static Set<String> excluded(List<String> configured, Feature.Switches switches) {
        if (!switches.on(Feature.EXCLUDED)) return Set.of();
        Set<String> keys = new HashSet<>();
        for (String key : configured) keys.add(Cycle.key(key));
        return Set.copyOf(keys);
    }

    /** Art is an enum on 1.20.6 and an interface later; a direct equals call is compiled for one of the two and fails on the other. */
    static boolean sameArt(Art a, Art b) { return java.util.Objects.equals(a, b); }

    static Registry<Art> arts() { return PaintingCompat.access().arts(); }

    static Cycle.Variant variant(Art art) { return new Cycle.Variant(((org.bukkit.Keyed) art).getKey().toString(), PaintingCompat.access().width(art), PaintingCompat.access().height(art)); }

    /**
     * The events shared with other Vystorm plugins go through Core's stages, so Core decides when they run: the
     * painting lock denies first (PROTECT); the click on a painting and the brush are the plugin's own features (ACT,
     * so every protection of a Vystorm plugin has spoken before); a hung painting starts its scroll session only once
     * the placement is final (OBSERVE). All of them are skipped while the event is cancelled.
     * {@link ProtectionProbe.Sealer} stays a Bukkit listener: it must be the last HIGHEST listener of all plugins.
     */
    void handleSharedEvents(EventStages stages) {
        stages.handle(owner, HangingBreakEvent.class, EventStage.PROTECT, lock::onBreak);
        stages.handle(owner, PlayerInteractEntityEvent.class, EventStage.ACT, this::onClick);
        stages.handle(owner, PlayerInteractEntityEvent.class, EventStage.ACT, this::onBrush);
        stages.handle(owner, HangingPlaceEvent.class, EventStage.OBSERVE, this::onPlace);
    }

    /** Stage ACT, registered in {@link #handleSharedEvents}. */
    public void onClick(PlayerInteractEntityEvent event) {
        if (probing || event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Painting painting)) return;
        if (!on(Feature.GALLERY)) return; // gallery.enabled off: paintings behave as in vanilla
        Player player = event.getPlayer();
        if (!(player.isSneaking() && sneakFlip) && !on(Feature.SCROLL)) return; // scroll-mode.enabled off: no scroll session
        Session selecting = sessions.get(player.getUniqueId());
        var held = player.getInventory().getItemInMainHand().getType();
        if (!held.isAir() && !(held == Material.PAINTING && selecting != null && selecting.painting().equals(painting.getUniqueId())) || player.getGameMode() == GameMode.SPECTATOR) return;
        if (!player.hasPermission("vystormgallery.use")) return;
        if (!flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        event.setCancelled(true);
        if (!lock.check(player, painting)) return;
        Session current = sessions.get(player.getUniqueId());
        if (player.isSneaking() && sneakFlip) {
            flip(player, painting, 1, false);
            return;
        }
        if (current != null && current.painting().equals(painting.getUniqueId())) {
            sessions.remove(player.getUniqueId());
            core.compat().platform().sendActionBar(player, lang.component(player, "kept", "art", title(painting.getArt())));
            if (sound) painting.getWorld().playSound(painting.getLocation(), Sound.ENTITY_PAINTING_PLACE, 0.7f, 1f);
            return;
        }
        if (!mayInteract(player, painting)) return; // region protection: no scroll session on foreign paintings
        int options = Cycle.candidates(all(), variant(painting.getArt()), mode, excluded).size();
        if (options <= 1) {
            core.compat().platform().sendActionBar(player, lang.component(player, "no-options"));
            return;
        }
        sessions.put(player.getUniqueId(), new Session(painting.getUniqueId(), System.currentTimeMillis(), painting.getArt(), painting.getArt()));
        core.compat().platform().sendActionBar(player, lang.component(player, "scroll-hint", "count", Integer.toString(options)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onScroll(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        Session session = sessions.get(player.getUniqueId());
        if (session == null) return;
        if (!on(Feature.SCROLL)) { sessions.remove(player.getUniqueId()); return; }
        int direction = Cycle.scroll(event.getPreviousSlot(), event.getNewSlot());
        if (direction == 0) { sessions.remove(player.getUniqueId()); return; }
        Entity entity = core.compat().platform().getEntity(player.getWorld(), session.painting());
        boolean expired = System.currentTimeMillis() - session.lastActive() > timeoutMillis;
        if (!(entity instanceof Painting painting) || expired || !eligible(player, painting) || !lock.canEdit(player, painting)
                || !java.util.Objects.equals(painting.getLocation().getWorld(), player.getWorld())
                || painting.getLocation().distanceSquared(player.getLocation()) > maxDistance * maxDistance
                || !PaintingSight.hits(player, painting, maxDistance)
                || !flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) { sessions.remove(player.getUniqueId()); return; }
        event.setCancelled(true);
        if (!sameArt(painting.getArt(), session.last())) { sessions.remove(player.getUniqueId()); return; }
        flip(player, painting, direction, true);
        sessions.put(player.getUniqueId(), new Session(session.painting(), System.currentTimeMillis(), session.original(), painting.getArt()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        motifFilter.forget(event.getPlayer().getUniqueId());
        exhibitions.filter.forget(event.getPlayer().getUniqueId());
        if (galleryPanels != null) galleryPanels.forget(event.getPlayer().getUniqueId());
        sessions.remove(event.getPlayer().getUniqueId());
        undo.forget(event.getPlayer().getUniqueId());
        // the rankings keep showing an exhibition owner who leaves under the name they had (memory only, nothing is saved)
        UUID id = event.getPlayer().getUniqueId();
        if (ownerNames != null && exhibitionStore != null && exhibitionStore.all().stream().anyMatch(e -> e.owner().equals(id)))
            ownerNames.put(id, event.getPlayer().getName());
    }

    /**
     * A freshly hung painting goes straight into scroll mode, so players pick the motif right away.
     * Stage OBSERVE, registered in {@link #handleSharedEvents}.
     */
    public void onPlace(HangingPlaceEvent event) {
        if (!(event.getEntity() instanceof Painting painting) || event.getPlayer() == null) return;
        if (on(Feature.GALLERY)) lock.placed(event.getPlayer(), painting);
        if (!selectOnPlace && !albumEnabled()) return;
        Player player = event.getPlayer();
        if (!player.hasPermission("vystormgallery.use")) return;
        tasks.entityLater(player, 1L, () -> { // on the player's thread (Folia)
            if (!painting.isValid() || !player.isOnline()) return;
            discover(player, painting.getArt());
            if (!selectOnPlace || player.getPersistentDataContainer().has(new org.bukkit.NamespacedKey(owner, "skip-auto-select"))) return;
            if (!flags.allowed(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
            int options = Cycle.candidates(all(), variant(painting.getArt()), mode, excluded).size();
            if (options <= 1) return;
            sessions.put(player.getUniqueId(), new Session(painting.getUniqueId(), System.currentTimeMillis(), painting.getArt(), painting.getArt()));
            core.compat().platform().sendActionBar(player, lang.component(player, "scroll-hint", "count", Integer.toString(options)));
        });
    }

    /**
     * Painting brush: sneak + right-click a painting with a brush copies its motif onto the brush, right-click
     * another painting applies it (when it fits there). Stage ACT, registered in {@link #handleSharedEvents}.
     */
    public void onBrush(PlayerInteractEntityEvent event) {
        if (probing || !brush || event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Painting painting)) return;
        Player player = event.getPlayer();
        org.bukkit.inventory.ItemStack tool = player.getInventory().getItemInMainHand();
        if (tool.getType() != org.bukkit.Material.BRUSH || !player.hasPermission("vystormgallery.use")) return;
        if (player.getGameMode() == GameMode.SPECTATOR) return;
        if (!player.isSneaking() && !flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        event.setCancelled(true);
        if (player.isSneaking()) {
            // Copying reads a painting the player may not be allowed to touch: same lock and region rules as changing it.
            if (!eligible(player, painting) || !lock.check(player, painting) || !mayInteract(player, painting)) return;
            String key = ((org.bukkit.Keyed) painting.getArt()).getKey().toString();
            core.compat().platform().editMeta(tool, meta -> {
                var platform = core.compat().platform();
                var existing = platform.lore(meta);
                List<Component> lore = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
                var data = meta.getPersistentDataContainer();
                var marker = new org.bukkit.NamespacedKey(owner, "motif-lore");
                String previous = data.get(marker, org.bukkit.persistence.PersistentDataType.STRING);
                var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
                if (previous != null) {
                    for (int i = 0; i < lore.size(); i++) if (plain.serialize(lore.get(i)).equals(previous)) { lore.remove(i); break; }
                } else if (data.has(brushKey) && lore.size() == 1) {
                    String old = data.get(brushKey, org.bukkit.persistence.PersistentDataType.STRING);
                    var oldKey = old == null ? null : org.bukkit.NamespacedKey.fromString(old);
                    Art prior = oldKey == null ? null : arts().get(oldKey);
                    if (prior != null && plain.serialize(lore.getFirst()).equals(plain.serialize(lang.component(player, "brush-lore", "art", title(prior))))) lore.clear();
                }
                Component line = lang.component(player, "brush-lore", "art", title(painting.getArt())).decorationIfAbsent(net.kyori.adventure.text.format.TextDecoration.ITALIC, net.kyori.adventure.text.format.TextDecoration.State.FALSE);
                lore.add(line);
                platform.lore(meta, lore);
                data.set(brushKey, org.bukkit.persistence.PersistentDataType.STRING, key);
                data.set(marker, org.bukkit.persistence.PersistentDataType.STRING, plain.serialize(line));
            });
            core.compat().platform().sendActionBar(player, lang.component(player, "brush-copied", "art", title(painting.getArt())));
            return;
        }
        String stored = tool.hasItemMeta() ? tool.getItemMeta().getPersistentDataContainer().get(brushKey, org.bukkit.persistence.PersistentDataType.STRING) : null;
        org.bukkit.NamespacedKey storedKey = stored == null ? null : org.bukkit.NamespacedKey.fromString(stored);
        Art art = storedKey == null ? null : arts().get(storedKey); // a malformed stored key counts as an empty brush
        if (art == null) { core.compat().platform().sendActionBar(player, lang.component(player, "brush-empty")); return; }
        if (sameArt(art, painting.getArt()) || !lock.check(player, painting)) return;
        if (!apply(player, painting, art)) core.compat().platform().sendActionBar(player, lang.component(player, "does-not-fit", "art", title(art)));
    }

    Painting lookedAt(Player player) {
        return PaintingSight.target(player, player.getEyeLocation(), 6);
    }

    private void random(Player player) {
        Painting painting = lookedAt(player);
        if (painting == null) { lang.send(player, "look-at-painting"); return; }
        random(player, painting);
    }

    /** {@code /vgallery random} on this painting; the motif menu's Random button runs it too (1.21.0). */
    void random(Player player, Painting painting) {
        if (!flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        if (!lock.check(player, painting)) return;
        List<Cycle.Variant> list = new ArrayList<>(Cycle.candidates(all(), variant(painting.getArt()), mode, excluded));
        java.util.Collections.shuffle(list);
        Registry<Art> registry = arts();
        for (Cycle.Variant next : list) {
            Art art = registry.get(org.bukkit.NamespacedKey.fromString(next.key()));
            if (art != null && !sameArt(art, painting.getArt()) && apply(player, painting, art)) return;
        }
        core.compat().platform().sendActionBar(player, lang.component(player, "no-options"));
    }

    /** Chest menu with every candidate motif as a painting item; clicking one hangs it (if it fits). */
    void hub(Player player) {
        if (!enabled(this, Feature.GALLERY) || !player.hasPermission("vystormgallery.use")) return;
        var buttons = new ArrayList<DialogButton>();
        if (albumEnabled()) buttons.add(new DialogButton(lang.component(player, "album.title"), (p, r) -> openAlbum(p)));
        if (on(Feature.EXHIBITIONS)) buttons.add(new DialogButton(lang.component(player, "exhibitions.title"), (p, r) -> exhibitions.list(p, 0)));
        if (paint.on() && player.hasPermission(PaintFeature.PAINT)) buttons.add(new DialogButton(lang.component(player, "paint.menu-mine"), (p, r) -> paint.menus.openMine(p)));
        Artwork target = paint.reportable(player);
        if (target != null) buttons.add(new DialogButton(lang.component(player, "qol.report", "name", target.name, "artist", target.artistName),
                (p, r) -> paint.askReport(p, target)));
        buttons.add(new DialogButton(Component.text("/vmenu"), (p, r) -> { if (tasks != null) tasks.command(p, "vmenu"); else p.performCommand("vmenu"); }));
        core.dialogs().open(owner, player, new DialogRequest(lang.component(player, "qol.hub"),
                List.of(), List.of(), buttons, p -> p.isOnline() && enabled(this, Feature.GALLERY) && p.hasPermission("vystormgallery.use"), () -> {}, lang.plain(player, "album.close"), 1));
    }

    private void menu(Player player) {
        Painting painting = lookedAt(player);
        if (painting == null) { lang.send(player, "look-at-painting"); return; }
        openMenu(player, painting, -1);
    }

    /** Opens the motif menu on {@code page} (-1: the page with the current motif) with the lock and slideshow buttons. */
    void openMenu(Player player, Painting painting, int page) {
        if (galleryPanels != null && galleryPanels.openMotifs(player, painting, page)) return;
        openChestMenu(player, painting, page);
    }

    void openChestMenu(Player player, Painting painting, int page) {
        Set<String> favourites = favouritesOn ? favourites(player) : Set.of();
        List<Cycle.Variant> list = filteredMotifs(player, painting);
        player.openInventory(MotifMenu.build(core.compat().platform(), lang, player, painting.getUniqueId(), list, variant(painting.getArt()).key(), arts(), controls(player, painting), page,
                favourites, favouritesOn, albumEnabled() ? album(player) : null));
    }

    void resetExhibitionBrowser(Player p) { if (galleryPanels != null) galleryPanels.resetBrowser(p); }
    boolean openExhibitionPanel(Player player, UUID exhibition, int page) {
        return galleryPanels != null && galleryPanels.openExhibitions(player, exhibition, page);
    }

    List<Cycle.Variant> motifCandidates(Player player, Painting painting) {
        return Cycle.favouritesFirst(Cycle.candidates(all(), variant(painting.getArt()), mode, excluded), favouritesOn ? favourites(player) : Set.of());
    }

    List<Cycle.Variant> filteredMotifs(Player p, Painting painting) {
        var candidates = motifCandidates(p, painting);
        if (!motifFilter.active(p)) return candidates;
        return candidates.stream().filter(v -> {
            if (motifFilter.matches(p, v.key()) || motifFilter.matches(p, Cycle.pretty(v.key()))) return true;
            Art art = arts().get(org.bukkit.NamespacedKey.fromString(v.key()));
            return art != null && motifFilter.matches(p, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                    .plainText().serialize(net.kyori.adventure.translation.GlobalTranslator.render(title(art), core.compat().platform().locale(p))));
        }).toList();
    }

    void filterMotifs(Player p, UUID id) {
        motifFilter.change(this, core, p, who -> on(Feature.MOTIF_MENU) && panelPainting(who, id) != null, () -> {
            Painting painting = panelPainting(p, id);
            if (painting == null) return;
            if (galleryPanels != null) galleryPanels.resetMotifs(p);
            openMenu(p, painting, 0);
        });
    }
    Painting panelPainting(Player player, UUID id) {
        if (id == null || !owner.isEnabled() || !player.isOnline()) return null;
        Entity entity = core.compat().platform().getEntity(player.getWorld(), id);
        if (!(entity instanceof Painting painting) || !eligible(player, painting)
                || !player.getWorld().equals(painting.getWorld())
                || painting.getLocation().distanceSquared(player.getLocation()) > maxDistance * maxDistance) return null;
        return painting;
    }

    Slideshow slideshow() { return slideshow; }

    boolean favouritesEnabled() { return favouritesOn; }

    /** The player's favourite motif keys, stored on the player (shown first in the motif menu). */
    Set<String> favourites(Player player) {
        return Cycle.parseFavourites(player.getPersistentDataContainer().get(favouritesKey, org.bukkit.persistence.PersistentDataType.STRING), MAX_FAVOURITES);
    }

    /** Shift-click in the motif menu: marks a motif as favourite or removes the mark. */
    void toggleFavourite(Player player, String key) {
        Set<String> favourites = favourites(player);
        boolean had = favourites.contains(key);
        if (!Cycle.toggleFavourite(favourites, key, MAX_FAVOURITES)) {
            core.compat().platform().sendActionBar(player, lang.component(player, "favourite-full", "max", Integer.toString(MAX_FAVOURITES)));
            return;
        }
        if (favourites.isEmpty()) player.getPersistentDataContainer().remove(favouritesKey);
        else player.getPersistentDataContainer().set(favouritesKey, org.bukkit.persistence.PersistentDataType.STRING, String.join(",", favourites));
        Art art = arts().get(org.bukkit.NamespacedKey.fromString(key));
        Component name = art == null ? Component.text(Cycle.pretty(key)) : title(art);
        core.compat().platform().sendActionBar(player, lang.component(player, had ? "favourite-removed" : "favourite-added", "art", name));
    }

    /** Menu buttons the player may use: padlock (lock) and clock (slideshow), each only when enabled. */
    private List<MotifMenu.Control> controls(Player player, Painting painting) {
        List<MotifMenu.Control> controls = new ArrayList<>();
        if (lock.enabled() && player.hasPermission("vystormgallery.lock")) {
            boolean locked = lock.owner(painting) != null;
            String lore = !locked ? "menu-lock-lore" : lock.canEdit(player, painting) ? "menu-unlock-lore" : "menu-locked-lore";
            controls.add(new MotifMenu.Control("lock", MotifMenu.button(core.compat().platform(), lang, player, locked ? Material.IRON_BARS : Material.TRIPWIRE_HOOK,
                    locked ? "menu-locked" : "menu-lock", lore, "owner", lock.ownerName(painting))));
        }
        if (slideshow.enabled() && player.hasPermission("vystormgallery.slideshow")) {
            int seconds = slideshow.seconds(painting);
            controls.add(new MotifMenu.Control("slideshow", MotifMenu.button(core.compat().platform(), lang, player, seconds > 0 ? Material.CLOCK : Material.ITEM_FRAME,
                    seconds > 0 ? "menu-slideshow-on" : "menu-slideshow-off", seconds > 0 ? "menu-slideshow-on-lore" : "menu-slideshow-off-lore",
                    "time", Cycle.duration(seconds > 0 ? seconds : slideshow.interval(painting)) + " · " + slideshow.status(player, painting), "next", Cycle.duration(slideshow.nextInterval(seconds > 0 ? seconds : slideshow.interval(painting))))));
        }
        // 1.21.0: the playlist, random and undo commands as buttons of the same menu
        if (playlistsAvailable(player)) controls.add(new MotifMenu.Control("playlist", MotifMenu.button(core.compat().platform(), lang, player, Material.WRITABLE_BOOK,
                "menu-playlist", "menu-playlist-lore", "count", Integer.toString(playlist.read(painting).size()))));
        controls.add(new MotifMenu.Control("random", MotifMenu.button(core.compat().platform(), lang, player, Material.ENDER_EYE, "menu-random", "menu-random-lore")));
        if (undoAvailable()) controls.add(new MotifMenu.Control("undo", MotifMenu.button(core.compat().platform(), lang, player, Material.RECOVERY_COMPASS, "menu-undo", "menu-undo-lore")));
        controls.add(new MotifMenu.Control("hub", MotifMenu.button(core.compat().platform(), lang, player, Material.BOOK, "qol.hub", "qol.hub-lore")));
        controls.add(new MotifMenu.Control("filter", MotifMenu.button(core.compat().platform(), lang, player, Material.SPYGLASS, motifFilter.label(player), "qol.filter-prompt")));
        return controls;
    }

    /** Called by the motif menu for a button click; the menu reopens with the new state. */
    void control(Player player, UUID paintingId, String id, boolean right, int page) {
        Entity entity = core.compat().platform().getEntity(player.getWorld(), paintingId);
        if (!(entity instanceof Painting painting) || !painting.isValid()) { player.closeInventory(); return; }
        if (painting.getLocation().distanceSquared(player.getLocation()) > maxDistance * maxDistance) { player.closeInventory(); lang.send(player, "ended"); return; }
        switch (id) {
            case "filter" -> { filterMotifs(player, paintingId); return; }
            case "hub" -> { hub(player); return; }
            case "random", "undo" -> {
                player.closeInventory();
                if (id.equals("random")) random(player, painting); else if (undoAvailable()) undo(player, painting);
                return;
            }
            case "playlist" -> {
                tasks.entityLater(player, 1L, () -> { if (player.isOnline() && painting.isValid()) openPlaylistChest(player, painting, 0); });
                return;
            }
            case "lock" -> lock.toggle(player, painting);
            default -> slideshow.click(player, painting, right);
        }
        tasks.entityLater(player, 1L, () -> { if (player.isOnline() && painting.isValid()) openMenu(player, painting, page); });
    }

    /** The playlist chest of the motif menu (1.21.0); without playlists it closes with the command's answer. */
    void confirmPlaylistClear(Player p, Painting painting, int page) {
        UUID id = painting.getUniqueId();
        if (!playlistsAvailable(p) || panelPainting(p, id) == null) { lang.send(p, "denied"); return; }
        int count = playlist.read(painting).size();
        if (count == 0) { lang.send(p, "playlist-empty"); return; }
        p.closeInventory();
        core.dialogs().confirm(owner, p, lang.ref("panel.playlist-clear"), lang.plain(p, "panel.playlist-clear-confirm", "count", count),
                () -> playlistClick(p, id, "clear", null, page), () -> playlistClick(p, id, "cancel", null, page),
                who -> playlistsAvailable(who) && panelPainting(who, id) != null);
    }

    void openPlaylistChest(Player player, Painting painting, int page) {
        if (!playlistsAvailable(player)) {
            player.closeInventory();
            if (!on(Feature.PLAYLISTS)) lang.send(player, "feature-off");
            else lang.send(player, slideshowEnabled() ? "denied" : "feature-needs", "switch", Feature.SLIDESHOW.path, "name", lang.plain(player, Feature.SLIDESHOW.label()));
            return;
        }
        player.openInventory(PlaylistMenu.build(core.compat().platform(), lang, player, painting.getUniqueId(), playlist.read(painting),
                variant(painting.getArt()).key(), arts(), page));
    }

    /** A click in the playlist chest: entry and button actions run the playlist code of the command, then it reopens. */
    void playlistClick(Player player, UUID paintingId, String action, String motif, int page) {
        Entity entity = core.compat().platform().getEntity(player.getWorld(), paintingId);
        if (!(entity instanceof Painting painting) || !painting.isValid()) { player.closeInventory(); return; }
        if (painting.getLocation().distanceSquared(player.getLocation()) > maxDistance * maxDistance) { player.closeInventory(); lang.send(player, "ended"); return; }
        switch (action) {
            case "back" -> { openMenu(player, painting, -1); return; }
            case "previous" -> page--;
            case "next" -> page++;
            case "ask-clear" -> { confirmPlaylistClear(player, painting, page); return; }
            case "cancel" -> { }
            default -> {
                if (!playlistsAvailable(player)) { openPlaylistChest(player, painting, page); return; }
                SlideshowPlaylist.Outcome outcome = playlist.change(player, painting, action, motif);
                if (outcome.key() != null) lang.send(player, outcome.key(), outcome.placeholders());
            }
        }
        if (player.isOnline() && painting.isValid()) openPlaylistChest(player, painting, page);
    }

    /**
     * Asks the protection plugins whether the player may use this painting, by firing a right-click event like a real
     * click would ({@link ProtectionProbe}). Used before locking or starting a slideshow by command or menu. The probe
     * is sealed (answer recorded, event cancelled) by {@link #sealer}, which is re-registered right before so it runs
     * after every other {@code HIGHEST} listener; {@code MONITOR} listeners that ignore cancelled events never see it.
     */
    /** Basic eligibility before anything touches a painting: online, allowed, not a spectator, painting still there. */
    static boolean eligible(Player player, Painting painting) {
        return player != null && painting != null && player.isOnline() && player.hasPermission("vystormgallery.use")
                && player.getGameMode() != GameMode.SPECTATOR && painting.isValid();
    }

    boolean mayInteract(Player player, Painting painting) {
        if (!eligible(player, painting)) return false; // never fire a probe event for an ineligible actor
        return protectionAllows(player, painting, EquipmentSlot.HAND);
    }

    boolean mayInteract(Player player, org.bukkit.entity.ItemFrame frame, EquipmentSlot hand) {
        return protectionAllows(player, frame, hand);
    }

    private boolean protectionAllows(Player player, Entity entity, EquipmentSlot hand) {
        if (!on(Feature.PROTECTION_CHECK)) return true; // protection-check.enabled off: protection plugins are not asked
        probing = true;
        try {
            HandlerList.unregisterAll(sealer);
            owner.getServer().getPluginManager().registerEvents(sealer, owner);
            ProtectionProbe probe = new ProtectionProbe(player, entity, hand);
            owner.getServer().getPluginManager().callEvent(probe);
            return probe.allowed();
        } finally { probing = false; }
    }

    private final ProtectionProbe.Sealer sealer = new ProtectionProbe.Sealer();

    Lang lang() { return lang; }
    GuidedTours tours() { return tours; }

    Entity stopEntity(org.bukkit.World world, UUID id) { return core.compat().platform().getEntity(world, id); }

    boolean facingStop(Player player, UUID id) {
        Entity target = core.compat().gameplay().getTargetEntity(player, 16);
        return target != null && id.equals(target.getUniqueId());
    }

    Object stopTitle(Entity entity, ExhibitionStore.PaintingRef ref, Player viewer) {
        if (entity == null || !entity.isValid()) return null;
        if (entity instanceof Painting painting) return title(painting.getArt());
        if (paint != null && entity instanceof org.bukkit.entity.ItemFrame frame) {
            Artwork a = paint.artwork(frame);
            if (a != null && ref.motif().equals("gallery:" + a.id) && a.publicFor(paint.approval())) return a.name;
        }
        return null;
    }

    PaintingLock lock() { return lock; }

    boolean slideshowEnabled() { return slideshow.enabled(); }

    List<Cycle.Variant> slideshowCandidates(Painting painting, Cycle.Mode slideMode) {
        var list = Cycle.candidates(all(), variant(painting.getArt()), slideMode == null ? mode : slideMode, excluded);
        return new ArrayList<>(on(Feature.PLAYLISTS) ? SlideshowPlaylist.candidates(list, playlist.read(painting), excluded) : list);
    }

    /** Slideshow step: the next fitting motif (or a random one), quietly, without an action bar. */
    void advance(Painting painting, Cycle.Mode slideMode, boolean shuffle, boolean playSound) {
        Art currentArt = painting.getArt();
        List<Cycle.Variant> list = slideshowCandidates(painting, slideMode);
        int index = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(variant(currentArt).key())) index = i;
        if (shuffle) { if (index >= 0) list.remove(index); java.util.Collections.shuffle(list); index = -1; }
        Registry<Art> registry = arts();
        for (int tries = 1; tries <= list.size(); tries++) {
            Cycle.Variant next = list.get(Cycle.step(index, list.size(), tries));
            Art art = registry.get(org.bukkit.NamespacedKey.fromString(next.key()));
            if (art == null || sameArt(art, currentArt) || !painting.setArt(art, false)) continue;
            undo.invalidate(painting);
            if (playSound) painting.getWorld().playSound(painting.getLocation(), Sound.ENTITY_PAINTING_PLACE, 0.4f, Cycle.pitch(PaintingCompat.access().width(art) * PaintingCompat.access().height(art)));
            return;
        }
    }

    private void undoCommand(Player player) {
        Painting painting = lookedAt(player);
        if (painting == null) { lang.send(player, "look-at-painting"); return; }
        undo(player, painting);
    }

    /** {@code /vgallery undo} on this painting; the motif menu's Undo button runs it too (1.21.0). */
    void undo(Player player, Painting painting) {
        if (!flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        if (undo.restore(this, player, painting)) sessions.remove(player.getUniqueId());
    }

    SlideshowPlaylist playlist() { return playlist; }

    /** Whether the playlist part of the motif menu is offered: the command's switches and permission. */
    boolean playlistsAvailable(Player player) {
        return on(Feature.PLAYLISTS) && slideshowEnabled() && player.hasPermission("vystormgallery.slideshow");
    }

    boolean undoAvailable() { return on(Feature.UNDO); }

    boolean offered(Painting painting, Art art) {
        org.bukkit.NamespacedKey key = ((org.bukkit.Keyed) art).getKey();
        return key != null && Cycle.candidates(all(), variant(painting.getArt()), mode, excluded).stream().anyMatch(v -> v.key().equals(key.toString()));
    }

    private void lockCommand(Player player) {
        Painting painting = lookedAt(player);
        if (painting == null) { lang.send(player, "look-at-painting"); return; }
        lock.toggle(player, painting);
    }

    private void slideshowCommand(Player player, String arg, String label) {
        Painting painting = lookedAt(player);
        if (painting == null) { lang.send(player, "look-at-painting"); return; }
        slideshow.command(player, painting, arg, label);
    }

    /** {@code /vgallery <motif>}: hangs a motif by name (namespace optional) on the painting the player looks at. */
    private void pick(Player player, String name) {
        Painting painting = lookedAt(player);
        if (painting == null) { lang.send(player, "look-at-painting"); return; }
        if (!flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        String key = Cycle.key(name);
        boolean offered = Cycle.candidates(all(), variant(painting.getArt()), mode, excluded).stream().anyMatch(v -> v.key().equals(key));
        Art art = offered ? arts().get(org.bukkit.NamespacedKey.fromString(key)) : null;
        if (art == null) { lang.send(player, "unknown-motif", "name", name); return; }
        if (!lock.check(player, painting)) return;
        if (sameArt(art, painting.getArt())) { core.compat().platform().sendActionBar(player, lang.component(player, "kept", "art", title(art))); return; }
        if (!apply(player, painting, art)) core.compat().platform().sendActionBar(player, lang.component(player, "does-not-fit", "art", title(art)));
    }

    TaskGroup tasks() { return tasks; }

    // ---- threads (Folia: one thread per region; on Paper everything stays on the main thread) ----

    /** Work about a player or entity on its thread: right away on Paper or without tasks; false when it is gone. */
    static boolean onThread(GalleryPlugin plugin, Entity entity, Runnable work) {
        TaskGroup group = plugin == null ? null : plugin.tasks();
        if (group == null || !TaskGroup.regionThreaded()) { work.run(); return true; }
        return group.runFor(entity, work);
    }

    /** Every online player, on Folia each on his own thread. */
    static void eachPlayer(GalleryPlugin plugin, java.util.function.Consumer<Player> work) {
        TaskGroup group = plugin == null ? null : plugin.tasks();
        if (group != null && TaskGroup.regionThreaded()) { if (plugin.owner.isEnabled()) group.eachPlayer(work); return; }
        for (Player player : List.copyOf(org.bukkit.Bukkit.getOnlinePlayers())) work.accept(player);
    }

    /** Called by the motif menu. */
    void choose(Player player, UUID paintingId, String key) {
        if (off(player, Feature.MOTIF_MENU)) return;
        Entity entity = core.compat().platform().getEntity(player.getWorld(), paintingId);
        Art art = arts().get(org.bukkit.NamespacedKey.fromString(key));
        if (!(entity instanceof Painting painting) || !painting.isValid() || art == null) { player.closeInventory(); return; }
        if (painting.getLocation().distanceSquared(player.getLocation()) > maxDistance * maxDistance) { player.closeInventory(); lang.send(player, "ended"); return; }
        if (!flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        if (!sameArt(art, painting.getArt()) && !lock.check(player, painting)) return;
        if (sameArt(art, painting.getArt()) || apply(player, painting, art)) player.closeInventory();
        else core.compat().platform().sendActionBar(player, lang.component(player, "does-not-fit", "art", title(art)));
    }

    private List<Cycle.Variant> all() {
        List<Cycle.Variant> list = new ArrayList<>();
        for (Art art : arts()) list.add(variant(art));
        return list;
    }

    /** Moves the painting {@code direction} motifs on, skipping motifs that do not fit the wall. */
    private void flip(Player player, Painting painting, int direction, boolean preview) {
        Art currentArt = painting.getArt();
        Cycle.Variant current = variant(currentArt);
        List<Cycle.Variant> list = Cycle.candidates(all(), current, mode, excluded);
        int index = 0;
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(current.key())) index = i;
        Registry<Art> registry = arts();
        for (int tries = 1; tries < list.size(); tries++) {
            Cycle.Variant next = list.get(Cycle.step(index, list.size(), direction * tries));
            Art art = registry.get(org.bukkit.NamespacedKey.fromString(next.key()));
            if (art == null || sameArt(art, currentArt)) continue;
            if (apply(player, painting, art, preview)) return;
        }
        core.compat().platform().sendActionBar(player, lang.component(player, "no-options"));
    }

    /** Sets the motif if it fits, plays the sound (higher for small motifs) and shows name, size and position. */
    boolean apply(Player player, Painting painting, Art art) { return apply(player, painting, art, false); }

    private boolean apply(Player player, Painting painting, Art art, boolean preview) {
        // Recheck at the moment of the change: rights, game mode, lock and region may have changed since the click,
        // and the motif must still be offered under the current config (excluded list, size mode).
        if (!eligible(player, painting) || !lock.check(player, painting) || !mayInteract(player, painting) || !offered(painting, art)) return false;
        Art before = painting.getArt();
        if (!painting.setArt(art, false)) return false;
        undo.remember(player, painting, before, art);
        discover(player, art);
        if (sound) {
            float pitch = Cycle.pitch(PaintingCompat.access().width(art) * PaintingCompat.access().height(art));
            if (preview) player.playSound(painting.getLocation(), Sound.ENTITY_PAINTING_PLACE, 0.7f, pitch);
            else painting.getWorld().playSound(painting.getLocation(), Sound.ENTITY_PAINTING_PLACE, 0.7f, pitch);
        }
        List<Cycle.Variant> list = Cycle.candidates(all(), variant(art), mode, excluded);
        int position = 1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(variant(art).key())) position = i + 1;
        if (on(Feature.ACTION_BAR)) core.compat().platform().sendActionBar(player, lang.component(player, "changed", "art", title(art), "pos", Integer.toString(position), "total", Integer.toString(list.size()),
                "size", PaintingCompat.access().width(art) + "×" + PaintingCompat.access().height(art)));
        return true;
    }

    // ---- motif album ----

    boolean albumEnabled() { return enabled(this, Feature.GALLERY) && owner.getConfig().getBoolean(Feature.ALBUM.path, true); }

    List<Cycle.Variant> collectible() { return all().stream().filter(v -> !excluded.contains(v.key())).toList(); }

    boolean albumRewards() {
        if (!on(Feature.ALBUM_REWARDS)) return false;
        return owner.getConfig().getInt("album.reward-xp", 50) > 0
                || owner.getConfig().getStringList("album.reward-commands").stream().anyMatch(s -> !s.isBlank());
    }

    MotifAlbum album(Player player) {
        return MotifAlbum.decode(player.getPersistentDataContainer().get(albumKey, org.bukkit.persistence.PersistentDataType.STRING));
    }

    private void saveAlbum(Player player, MotifAlbum album) {
        player.getPersistentDataContainer().set(albumKey, org.bukkit.persistence.PersistentDataType.STRING, album.encode());
    }

    /** Records a motif the player hung; tells them about a new discovery and a completed size group. */
    void discover(Player player, Art art) {
        if (!albumEnabled() || art == null) return;
        MotifAlbum album = album(player);
        Cycle.Variant v = variant(art);
        if (excluded.contains(v.key()) || !album.discover(v.key())) return;
        saveAlbum(player, album);
        if (!albumRewards()) return;
        for (MotifAlbum.Group g : album.groups(collectible()))
            if (g.size().equals(MotifAlbum.size(v)) && g.complete() && !g.rewarded()) lang.send(player, "album.group-complete", "size", g.size());
    }

    /** {@code /vgallery album}: progress per size group and a button to collect rewards. */
    void openAlbum(Player player) {
        if (!albumEnabled()) { lang.send(player, "feature-off"); return; }
        MotifAlbum album = album(player);
        List<Cycle.Variant> all = collectible();
        List<Vystorm.vystorm_core.compat.dialog.DialogBody> body = new ArrayList<>();
        body.add(Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(lang.component(player, "album.intro", "found", album.count(all), "total", all.size())));
        Component lines = Component.empty();
        boolean first = true, claimable = false;
        for (MotifAlbum.Group g : album.groups(all)) {
            if (!first) lines = lines.append(Component.newline());
            String key = g.rewarded() ? "album.row-done" : albumRewards() && g.complete() ? "album.row-ready" : "album.row";
            lines = lines.append(lang.component(player, key, "size", g.size(), "found", g.found(), "total", g.total()));
            for (Cycle.Variant motif : all) if (g.size().equals(MotifAlbum.size(motif)) && !album.has(motif.key())) {
                Art missing = arts().get(org.bukkit.NamespacedKey.fromString(motif.key()));
                if (missing != null) lines = lines.append(Component.text(" · ")).append(title(missing));
            }
            claimable |= g.complete() && !g.rewarded();
            first = false;
        }
        body.add(Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(lines, 300));
        List<DialogButton> buttons = new ArrayList<>();
        if (albumRewards() && claimable) buttons.add(new DialogButton(lang.component(player, "album.claim"), (p, r) -> { claimAlbum(p); openAlbum(p); }));
        core.dialogs().open(owner, player, new DialogRequest(lang.component(player, "album.title"),
                body, List.of(), buttons, p -> p.isOnline() && owner.isEnabled(), () -> {}, lang.plain(player, "album.close"), 1));
    }

    /** Pays the reward of every completed, unrewarded size group: XP and optional console commands. */
    void claimAlbum(Player player) {
        MotifAlbum album = album(player);
        if (!albumEnabled() || !albumRewards()) return;
        List<String> done = album.claim(collectible());
        if (done.isEmpty()) return;
        saveAlbum(player, album);
        int xp = Math.clamp(owner.getConfig().getInt("album.reward-xp", 50), 0, 100_000);
        for (String size : done) {
            if (xp > 0) player.giveExp(xp);
            for (String command : owner.getConfig().getStringList("album.reward-commands")) {
                String line = command.replace("{player}", player.getName()).replace("{size}", size).strip();
                if (line.startsWith("/")) line = line.substring(1);
                if (line.isEmpty()) continue;
                if (tasks != null) tasks.console(line); // through Core: the global thread on Folia
                else owner.getServer().dispatchCommand(owner.getServer().getConsoleSender(), line);
            }
            lang.send(player, "album.rewarded", "size", size, "xp", xp);
        }
    }

    static Component title(Art art) {
        try {
            Component title = PaintingCompat.access().title(art);
            if (title != null) return title;
        } catch (RuntimeException | LinkageError ignored) { }
        return Component.text(Cycle.pretty(((org.bukkit.Keyed) art).getKey().toString()));
    }

    /** Release the wheel on the first tick the player loses sight of the selected painting. */
    void tick() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Session> entry : List.copyOf(sessions.entrySet())) {
            Player player = owner.getServer().getPlayer(entry.getKey());
            if (player == null) { sessions.remove(entry.getKey(), entry.getValue()); continue; }
            // the painting is near the player: checked on his thread (Folia)
            onThread(this, player, () -> {
                Session session = entry.getValue();
                Entity entity = core.compat().platform().getEntity(player.getWorld(), session.painting());
                boolean ended = !(entity instanceof Painting painting) || !entity.isValid() || now - session.lastActive() > timeoutMillis
                        || entity.getLocation().distanceSquared(player.getLocation()) > maxDistance * maxDistance
                        || !PaintingSight.hits(player, painting, maxDistance);
                if (ended && sessions.remove(entry.getKey(), session)) core.compat().platform().sendActionBar(player, lang.component(player, "ended"));
            });
        }
    }

    /** The command logic with English ids ({@code "slideshow", "off"}); every node of the Core tree ends here. */
    void handle(CommandSender sender, String label, String... args) {
        String sub = args.length == 0 ? "menu" : args[0].toLowerCase(Locale.ROOT);
        if (sender instanceof Player p && sub.equals("cancel")) {
            Session session = sessions.remove(p.getUniqueId());
            Painting painting = session == null ? null : panelPainting(p, session.painting());
            if (painting == null || !on(Feature.SCROLL) || !PaintingSight.hits(p, painting, maxDistance)
                    || System.currentTimeMillis() - session.lastActive() > timeoutMillis
                    || !sameArt(painting.getArt(), session.last()) || !flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, p, painting.getLocation())
                    || !lock.check(p, painting) || !mayInteract(p, painting) || !offered(painting, session.original()) || !painting.setArt(session.original(), false)) {
                lang.send(p, "ended"); return;
            }
            undo.invalidate(painting);
            lang.send(p, "kept", "art", title(session.original()));
            return;
        }
        if (sub.equals("reload")) {
            if (!sender.hasPermission("vystormgallery.admin")) { lang.send(sender, "denied"); return; }
            load();
            if (exhibitionStore != null) exhibitionStore.reload();
            if (paint != null && paint.store.readOnly()) { paint.store.reloadRepaired(); paint.maps.attachAll(); }
            if (configProblem != null) lang.send(sender, "config-broken", "file", "config.yml", "problem", configProblem);
            else lang.send(sender, "reloaded", "count", Integer.toString(all().size()));
            return;
        }
        if (off(sender, Feature.GALLERY)) return;
        if (!(sender instanceof Player player)) { lang.send(sender, "usage", "label", label); return; }
        if (!player.hasPermission("vystormgallery.use")) { lang.send(player, "denied"); return; }
        Feature needed = switch (sub) {
            case "undo" -> Feature.UNDO;
            case "lock" -> Feature.LOCK;
            case "playlist" -> Feature.PLAYLISTS;
            case "slideshow" -> Feature.SLIDESHOW;
            default -> Feature.MOTIF_MENU; // menu, random and a motif name
        };
        if (args.length == 0) {
            Painting painting = on(Feature.MOTIF_MENU) ? lookedAt(player) : null;
            if (painting == null) hub(player); else openMenu(player, painting, -1);
            return;
        }
        if (off(player, needed) || sub.equals("playlist") && needs(player, Feature.SLIDESHOW)) return;
        switch (sub) {
            case "change" -> {
                if (args.length > 1) pick(player, args[1]);
                else {
                    Painting painting = lookedAt(player);
                    if (painting == null) { lang.send(player, "look-at-painting"); return; }
                    if (!flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())
                            || !lock.check(player, painting) || !mayInteract(player, painting)) return;
                    sessions.remove(player.getUniqueId());
                    var motifs = fittingMotifs(player, painting);
                    if (motifs.isEmpty()) lang.send(player, "no-options");
                    else MotifScreen.open(this, core, player, painting, motifs);
                }
            }
            case "menu" -> menu(player);
            case "random" -> random(player);
            case "undo" -> undoCommand(player);
            case "lock" -> lockCommand(player);
            case "playlist" -> {
                Painting painting = lookedAt(player);
                if (painting == null) lang.send(player, "look-at-painting");
                else if (args.length > 1 && args[1].equals("clear")) confirmPlaylistClear(player, painting, 0);
                else if (args.length > 2 && args[2] != null) playlist.command(player, painting, args[1], args[2]);
                else playlist.command(player, painting, args.length > 1 ? args[1] : "list");
            }
            case "slideshow" -> slideshowCommand(player, args.length > 1 ? args[1] : null, label);
            default -> pick(player, args[0]);
        }
        return;
    }

    List<Cycle.Variant> fittingMotifs(Player player, Painting painting) {
        return PaintingFit.fitting(painting, motifCandidates(player, painting)).stream()
                .filter(v -> !excluded.contains(v.key())).toList();
    }

    List<String> changeNames(Player player) {
        Painting painting = lookedAt(player);
        if (painting == null) return List.of();
        return fittingMotifs(player, painting).stream().map(Cycle.Variant::key)
                .map(key -> key.startsWith("minecraft:") ? key.substring(10) : key).toList();
    }

    void changeChest(Player player, Painting painting, List<Cycle.Variant> motifs, int page) {
        var inventory = MotifMenu.build(core.compat().platform(), lang, player, painting.getUniqueId(), motifs,
                variant(painting.getArt()).key(), arts(), List.of(), page, Set.of(), false, null);
        ((MotifMenu) inventory.getHolder()).changePicker = true;
        try { core.gui().screens().keepAsChest(inventory); } catch (LinkageError older) { }
        player.openInventory(inventory);
    }

    /** Motif names for completion (namespace {@code minecraft:} left out), without excluded motifs. */
    List<String> motifs(Player player) {
        if (!enabled(this, Feature.MOTIF_MENU) || player == null) return List.of();
        Painting painting = lookedAt(player);
        List<String> options = new ArrayList<>();
        for (Cycle.Variant variant : painting == null ? all() : motifCandidates(player, painting)) {
            if (excluded.contains(variant.key())) continue;
            options.add(variant.key().startsWith("minecraft:") ? variant.key().substring(10) : variant.key());
        }
        return options;
    }

    /**
     * {@code /vgallery} as a Vystorm Core command tree: names, aliases, usage and help come from
     * {@code commands.vgallery.*} in the language files ({@code /gemaelde zufall}, {@code /画廊 随机}); English always works.
     * A word that is no subcommand is a motif name, as before. Every node hands the English ids to {@link #handle}.
     */
    /**
     * Keeps a subcommand out of help and tab completion while its switch (or gallery.enabled) is off, asked at every
     * completion so a switch applies at once; it still answers the off message.
     */
    static CommandSpec.Builder gate(CommandSpec.Builder sub, GalleryPlugin p, Feature feature) {
        return p == null ? sub : sub.visibleWhen(() -> enabled(p, feature));
    }

    static CommandSpec commandSpec(GalleryPlugin p) {
        return CommandSpec.command("vgallery")
                .permission("vystormgallery.use")
                .aliases("gallery")
                .sub("exhibitions", s -> gate(s, p, Feature.EXHIBITIONS).playerOnly().arg(Arg.greedy("action").optional().suggests((ctx, prefix) -> p == null || p.exhibitions == null ? Exhibitions.suggestActions(prefix) : p.exhibitions.suggest(ctx.player(), ctx.rawArgs())))
                        .executes(ctx -> { if (!p.off(ctx.player(), Feature.EXHIBITIONS)) p.exhibitions.command(ctx.player(), ctx.get("action")); }))
                .sub("album", s -> gate(s, p, Feature.ALBUM).playerOnly().executes(ctx -> p.openAlbum(ctx.player())))
                .arg(Arg.word("motif").optional().suggests((ctx, prefix) -> p == null || !ctx.isPlayer() ? List.of() : p.motifs(ctx.player())))
                .executes(ctx -> {
                    String motif = ctx.get("motif");
                    if (motif == null) p.handle(ctx.sender(), ctx.label());
                    else p.handle(ctx.sender(), ctx.label(), motif);
                })
                .sub("menu", s -> gate(s, p, Feature.MOTIF_MENU).playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "menu")))
                .sub("random", s -> gate(s, p, Feature.MOTIF_MENU).playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "random")))
                .sub("undo", s -> gate(s, p, Feature.UNDO).playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "undo")))
                .sub("lock", s -> gate(s, p, Feature.LOCK).permission("vystormgallery.lock").playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "lock")))
                .sub("slideshow", s -> gate(s, p, Feature.SLIDESHOW).permission("vystormgallery.slideshow").playerOnly()
                        .arg(Arg.word("interval").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("off"), "10", "30", "60", "5m")))
                        .executes(ctx -> {
                            String interval = ctx.get("interval");
                            if (interval == null) p.handle(ctx.sender(), ctx.label(), "slideshow");
                            else p.handle(ctx.sender(), ctx.label(), "slideshow", ctx.keyword(interval, "off") != null ? "off" : interval);
                        }))
                // listed while playlists are on, so that with slideshows off it can say which switch it needs
                .sub("playlist", s -> gate(s, p, Feature.PLAYLISTS).permission("vystormgallery.slideshow").playerOnly()
                        .executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "list"))
                        .sub("add", a -> a.arg(Arg.greedy("motifs").optional()).executes(ctx -> { String argument = ctx.get("motifs"); if (argument == null) p.handle(ctx.sender(), ctx.label(), "playlist", "add"); else p.handle(ctx.sender(), ctx.label(), "playlist", "add", argument); }))
                        .sub("remove", a -> a.executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "remove")))
                        .sub("first", a -> a.executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "first")))
                        .sub("last", a -> a.executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "last")))
                        .sub("clear", a -> a.executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "clear")))
                        .sub("list", a -> a.arg(Arg.word("page").optional()).executes(ctx -> { String argument = ctx.get("page"); if (argument == null) p.handle(ctx.sender(), ctx.label(), "playlist", "list"); else p.handle(ctx.sender(), ctx.label(), "playlist", "list", argument); })))
                // 1.22.0: painting in game; without an action the My artworks menu, the actions also from the console
                .sub("artworks", s -> gate(s, p, Feature.PAINTING).arg(Arg.greedy("action").optional()
                                .suggests((ctx, prefix) -> PaintCommands.complete(p == null ? null : p.paint, ctx.sender(), ctx.rawArgs(), prefix)))
                        .executes(ctx -> { if (!p.off(ctx.sender(), Feature.GALLERY, Feature.PAINTING)) PaintCommands.run(p.paint, ctx.sender(), ctx.get("action")); }))
                .sub("report", s -> gate(s, p, Feature.PAINT_REPORTS).playerOnly().arg(Arg.greedy("reason").optional())
                        .executes(ctx -> { if (!p.off(ctx.player(), Feature.GALLERY, Feature.PAINTING, Feature.PAINT_REPORTS)) p.paint.report(ctx.player(), ctx.get("reason")); }))
                .sub("cancel", s -> gate(s, p, Feature.SCROLL).playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "cancel")))
                .sub("autoselect", s -> gate(s, p, Feature.SELECT_ON_PLACE).playerOnly().executes(ctx -> {
                    var data = ctx.player().getPersistentDataContainer();
                    var key = new org.bukkit.NamespacedKey(p.owner, "skip-auto-select");
                    if (data.has(key)) data.remove(key); else data.set(key, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
                    ctx.player().sendMessage("/vgallery autoselect · " + (data.has(key) ? "✗" : "✓"));
                }))
                .sub("transfer", s -> gate(s, p, Feature.LOCK).permission("vystormgallery.lock").playerOnly()
                        .arg(Arg.word("player")).executes(ctx -> {
                            Player recipient = org.bukkit.Bukkit.getPlayerExact(ctx.get("player"));
                            Painting painting = p.lookedAt(ctx.player());
                            p.lang.send(ctx.player(), painting != null && p.lock.transfer(ctx.player(), painting, recipient) ? "paint.result-saved" : "denied");
                        }))
                .sub("change", s -> gate(s, p, Feature.MOTIF_MENU).playerOnly()
                        .arg(Arg.word("motif").optional().suggests((ctx, prefix) -> p == null ? List.of() : p.changeNames(ctx.player())))
                        .executes(ctx -> {
                            String name = ctx.get("motif");
                            if (name == null) p.handle(ctx.sender(), ctx.label(), "change");
                            else p.handle(ctx.sender(), ctx.label(), "change", name);
                        }))
                .sub("reload", s -> s.permission("vystormgallery.admin").executes(ctx -> p.handle(ctx.sender(), ctx.label(), "reload")))
                .build();
    }
}
