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
import Vystorm.vystorm_core.schedule.TaskGroupInterface;
import at.esoren.vystormgallery.paint.Artwork;
import at.esoren.vystormgallery.paint.PaintFeature;
import at.esoren.vystormgallery.motif.internal.ScrollLimits;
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
    public final JavaPlugin owner;

    GalleryPlugin(JavaPlugin owner) { this.owner = owner; }

    /** The parts of the gallery; each reads the settings and sessions below. */
    final MotifChanges changes = new MotifChanges(this);
    final MotifMenus menus = new MotifMenus(this);
    final MotifAlbums albums = new MotifAlbums(this);
    final GalleryCommands commands = new GalleryCommands(this);

    record Session(UUID painting, long lastActive, Art original, Art last) {}

    final Map<UUID, Session> sessions = new java.util.concurrent.ConcurrentHashMap<>();
    final PaintingUndo undo = new PaintingUndo();
    public GalleryFlags flags = GalleryFlags.NONE;
    /** The Core hub; set first thing in onEnable. */
    API core;
    Lang lang;
    TaskGroup tasks;
    Cycle.Mode mode = Cycle.Mode.FIT;
    Set<String> excluded = Set.of();
    long timeoutMillis = 20_000;
    double maxDistance = 8;
    boolean sneakFlip = true;
    boolean sound = true;
    boolean selectOnPlace = true, brush = true, favouritesOn = true;
    static final int MAX_FAVOURITES = 54;
    org.bukkit.NamespacedKey favouritesKey;
    org.bukkit.NamespacedKey albumKey;
    org.bukkit.NamespacedKey brushKey;
    PaintingLock lock;
    Slideshow slideshow;
    SlideshowPlaylist playlist;
    Exhibitions exhibitions;
    GuidedTours tours;
    GalleryPanels galleryPanels;
    /** True while {@link #mayInteract} asks the protection plugins, so our own click handlers stay out of it. */
    boolean probing;
    final BrowserFilter motifFilter = new BrowserFilter();
    ExhibitionStore exhibitionStore;
    /** Every feature switch as read in load(); null (= all on) until then and in tests that build the plugin by hand. */
    private Feature.Switches switches;

    /** Minimum Vystorm Core: placeholders through api.placeholders(). */
    static final String MIN_CORE = GalleryBootstrap.MIN_CORE;

    /** Whether a feature (and gallery.enabled) is on; static so menus and mocked plugins in tests read the real field. */
    public static boolean enabled(GalleryPlugin plugin, Feature feature) {
        Feature.Switches current = plugin == null ? null : plugin.switches;
        return current == null ? feature.defaultOn : current.on(feature);
    }

    private boolean on(Feature feature) { return enabled(this, feature); }

    /** True (and the shared off message sent) when one of the features is switched off. */
    static boolean off(GalleryPlugin plugin, CommandSender sender, Feature... features) {
        for (Feature feature : features) {
            if (enabled(plugin, feature)) continue;
            plugin.lang.send(sender, "feature-off");
            return true;
        }
        return false;
    }

    /** True (and the switch named) when a feature this one depends on is switched off. */
    static boolean needs(GalleryPlugin plugin, CommandSender sender, Feature needed) {
        if (enabled(plugin, needed)) return false;
        plugin.lang.send(sender, "feature-needs", "switch", needed.path, "name", plugin.lang.plain(sender, needed.label()));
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

    PaintFeature paint;

    PaintFeature paint() { return paint; }

    /** Artwork store, easel, menus (panels where Core offers them, else chests and a /vmenu entry) and the screen editor. */
    private void enablePainting() {
        paint.start(core.priority().stages());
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

    /**
     * Whether an open inventory is one of this plugin's chest menus (motifs, playlists, paint menus, exhibitions or any
     * later one): its holder is a class of this plugin.
     */
    static boolean ownMenu(Object holder) {
        return holder != null && holder.getClass().getName().startsWith("at.esoren.vystormgallery.");
    }

    /** Closes this plugin's chest menus, so no icon can be taken out of a menu whose clicks nobody handles any more. */
    void closeMenus() {
        var inventory = core == null ? null : core.compat().inventory();
        if (inventory == null) return;
        for (Player player : List.copyOf(owner.getServer().getOnlinePlayers())) {
            if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded() && !Vystorm.vystorm_core.schedule.TaskGroup.owns(player)) continue;   // Folia: players are kicked before plugins stop
            try { if (ownMenu(inventory.top(player.getOpenInventory()).getHolder())) player.closeInventory(); }
            catch (RuntimeException failure) { owner.getLogger().fine("Menu of " + player.getName() + " could not close: " + failure); }
        }
    }

    public void onDisable() {
        closeMenus();
        if (paint != null) paint.stop();
        if (galleryPanels != null) { galleryPanels.close(); galleryPanels = null; }
        if (tours != null) tours.close();
        sessions.clear();
        undo.clear();
        if (slideshow != null) slideshow.clear();
        if (core != null) core.settings().config().unregister(owner);
    }

    /** The YAML error of config.yml found by the last load ("line L, column C: ..."), null when it parsed. */
    String configProblem;
    private boolean configLoaded;

    /**
     * Reads config.yml for start and reload. A file with a YAML error is left byte-identical and the error logged once;
     * false is returned so that a reload keeps the last good settings (Bukkit would hand back the jar defaults).
     */
    boolean readConfig() {
        configProblem = core.data().yaml().problem(new java.io.File(owner.getDataFolder(), "config.yml"));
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
        timeoutMillis = ScrollLimits.timeoutMillis(owner.getConfig().getInt("scroll-timeout-seconds", 20));
        maxDistance = ScrollLimits.maxDistance(owner.getConfig().getDouble("max-distance", 8)); // NaN/Infinity would disable every distance check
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
     * The protection probe ({@link #mayInteract}) reaches only the PROTECT handlers; Core seals it after HIGHEST.
     */
    void handleSharedEvents(EventStages stages) {
        stages.handle(owner, HangingBreakEvent.class, EventStage.PROTECT, lock::onBreak);
        stages.handle(owner, PlayerInteractEntityEvent.class, EventStage.ACT, this::onClick);
        stages.handle(owner, PlayerInteractEntityEvent.class, EventStage.ACT, this::onBrush);
        stages.handle(owner, HangingPlaceEvent.class, EventStage.OBSERVE, this::onPlace);
    }


    // ---- entry points of the parts: menus, panels, commands, listeners and tests call these ----

    /** Stage ACT, registered in {@link #handleSharedEvents}. */
    public void onClick(PlayerInteractEntityEvent event) { changes.onClick(event); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onScroll(PlayerItemHeldEvent event) { changes.onScroll(event); }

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

    /** Stage OBSERVE, registered in {@link #handleSharedEvents}. */
    public void onPlace(HangingPlaceEvent event) { changes.onPlace(event); }

    /** Stage ACT, registered in {@link #handleSharedEvents}. */
    public void onBrush(PlayerInteractEntityEvent event) { changes.onBrush(event); }

    void random(Player player, Painting painting) { changes.random(player, painting); }
    void undo(Player player, Painting painting) { changes.undo(player, painting); }
    void choose(Player player, UUID paintingId, String key) { changes.choose(player, paintingId, key); }
    List<Cycle.Variant> slideshowCandidates(Painting painting, Cycle.Mode slideMode) { return changes.slideshowCandidates(painting, slideMode); }
    void advance(Painting painting, Cycle.Mode slideMode, boolean shuffle, boolean playSound) { changes.advance(painting, slideMode, shuffle, playSound); }
    /** Sets the motif if it fits, plays the sound (higher for small motifs) and shows name, size and position. */
    boolean apply(Player player, Painting painting, Art art) { return changes.apply(player, painting, art, false); }
    void tick() { changes.tick(); }

    public void hub(Player player) { menus.hub(player); }
    void openMenu(Player player, Painting painting, int page) { menus.openMenu(player, painting, page); }
    void openChestMenu(Player player, Painting painting, int page) { menus.openChestMenu(player, painting, page); }
    List<Cycle.Variant> motifCandidates(Player player, Painting painting) { return menus.motifCandidates(player, painting); }
    List<Cycle.Variant> filteredMotifs(Player p, Painting painting) { return menus.filteredMotifs(p, painting); }
    void filterMotifs(Player p, UUID id) { menus.filterMotifs(p, id); }
    Painting panelPainting(Player player, UUID id) { return menus.panelPainting(player, id); }
    Set<String> favourites(Player player) { return menus.favourites(player); }
    void toggleFavourite(Player player, String key) { menus.toggleFavourite(player, key); }
    void control(Player player, UUID paintingId, String id, boolean right, int page) { menus.control(player, paintingId, id, right, page); }
    void confirmPlaylistClear(Player p, Painting painting, int page) { menus.confirmPlaylistClear(p, painting, page); }
    void openPlaylistChest(Player player, Painting painting, int page) { menus.openPlaylistChest(player, painting, page); }
    void playlistClick(Player player, UUID paintingId, String action, String motif, int page) { menus.playlistClick(player, paintingId, action, motif, page); }
    List<Cycle.Variant> fittingMotifs(Player player, Painting painting) { return menus.fittingMotifs(player, painting); }
    List<String> changeNames(Player player) { return menus.changeNames(player); }
    void changeChest(Player player, Painting painting, List<Cycle.Variant> motifs, int page) { menus.changeChest(player, painting, motifs, page); }
    List<String> motifs(Player player) { return menus.motifs(player); }

    boolean albumEnabled() { return albums.albumEnabled(); }
    List<Cycle.Variant> collectible() { return albums.collectible(); }
    boolean albumRewards() { return albums.albumRewards(); }
    MotifAlbum album(Player player) { return albums.album(player); }
    void discover(Player player, Art art) { albums.discover(player, art); }
    void openAlbum(Player player) { albums.openAlbum(player); }
    void claimAlbum(Player player) { albums.claimAlbum(player); }

    void handle(CommandSender sender, String label, String... args) { commands.handle(sender, label, args); }
    static CommandSpec commandSpec(GalleryPlugin p) { return GalleryCommands.spec(p); }

    /** {@code /vgallery reload}: config.yml, exhibitions and a repaired artwork file; the answer goes to the sender. */
    static void reload(GalleryPlugin plugin, CommandSender sender) {
        plugin.load();
        if (plugin.exhibitionStore != null) plugin.exhibitionStore.reload();
        if (plugin.paint != null) plugin.paint.reloadIfReadOnly();
        if (plugin.configProblem != null) plugin.lang.send(sender, "config-broken", "file", "config.yml", "problem", plugin.configProblem);
        else plugin.lang.send(sender, "reloaded", "count", Integer.toString(all().size()));
    }

    // ---- shared state and checks ----

    Painting lookedAt(Player player) {
        return PaintingSight.target(player, player.getEyeLocation(), 6);
    }

    void resetExhibitionBrowser(Player p) { if (galleryPanels != null) galleryPanels.resetBrowser(p); }
    boolean openExhibitionPanel(Player player, UUID exhibition, int page) {
        return galleryPanels != null && galleryPanels.openExhibitions(player, exhibition, page);
    }

    Slideshow slideshow() { return slideshow; }

    boolean favouritesEnabled() { return favouritesOn; }

    /** Basic eligibility before anything touches a painting: online, allowed, not a spectator, painting still there. */
    static boolean eligible(Player player, Painting painting) {
        return player != null && painting != null && player.isOnline() && player.hasPermission("vystormgallery.use")
                && player.getGameMode() != GameMode.SPECTATOR && painting.isValid();
    }

    /**
     * Asks the protection plugins whether the player may use this painting, through Core's protection probe
     * ({@code core.priority().probe()}): a main-hand right-click on the painting that WorldGuard, GriefPrevention, Towny,
     * Lands and every other listener see, but that is not a real click. Used before locking, changing the motif or
     * starting a slideshow by command or menu. Core seals the probe after the last {@code HIGHEST} listener (answer
     * recorded, event cancelled), so {@code MONITOR} listeners that ignore cancelled events (loggers such as
     * CoreProtect) never see it, a cancel after the seal still counts as a denial, and Core's stages after
     * {@code PROTECT} (Gallery's own click and brush handlers) never run for it.
     */
    boolean mayInteract(Player player, Painting painting) {
        if (!eligible(player, painting)) return false; // never fire a probe event for an ineligible actor
        return protectionAllows(player, painting);
    }

    /** The same question for an item frame (before a canvas is placed in it). */
    public boolean mayInteract(Player player, org.bukkit.entity.ItemFrame frame) {
        return protectionAllows(player, frame);
    }

    private boolean protectionAllows(Player player, Entity entity) {
        if (!on(Feature.PROTECTION_CHECK)) return true; // protection-check.enabled off: protection plugins are not asked
        probing = true; // Gallery's own click handlers ignore it as well
        try { return core.priority().probe().mayInteract(player, entity); }
        finally { probing = false; }
    }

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

    public TaskGroup tasks() { return tasks; }

    // ---- threads (Folia: one thread per region; on Paper everything stays on the main thread) ----

    /** Work about a player or entity on its thread: right away on Paper or without tasks; false when it is gone. */
    public static boolean onThread(GalleryPlugin plugin, Entity entity, Runnable work) {
        TaskGroup group = plugin == null ? null : plugin.tasks();
        if (group == null || !regionThreaded(plugin)) { work.run(); return true; }
        return group.runFor(entity, work);
    }

    /** Folia check through the hub's task part; the default part (the same static check) while the hub or its part is not set, as in unit tests. Any thread. */
    static boolean regionThreaded(GalleryPlugin plugin) {
        TaskGroupInterface tasks = plugin == null || plugin.core == null ? null : plugin.core.tasks();
        return (tasks == null ? TaskGroupInterface.DEFAULT : tasks).regionThreaded();
    }

    /** Every online player, on Folia each on his own thread. */
    public static void eachPlayer(GalleryPlugin plugin, java.util.function.Consumer<Player> work) {
        TaskGroup group = plugin == null ? null : plugin.tasks();
        if (group != null && regionThreaded(plugin)) { if (plugin.owner.isEnabled()) group.eachPlayer(work); return; }
        for (Player player : List.copyOf(org.bukkit.Bukkit.getOnlinePlayers())) work.accept(player);
    }

    /** Every motif of the server as a variant. */
    static List<Cycle.Variant> all() {
        List<Cycle.Variant> list = new ArrayList<>();
        for (Art art : arts()) list.add(variant(art));
        return list;
    }

    static Component title(Art art) {
        try {
            Component title = PaintingCompat.access().title(art);
            if (title != null) return title;
        } catch (RuntimeException | LinkageError ignored) { }
        return Component.text(Cycle.pretty(((org.bukkit.Keyed) art).getKey().toString()));
    }
}
