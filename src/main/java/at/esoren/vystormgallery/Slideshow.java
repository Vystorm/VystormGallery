package at.esoren.vystormgallery;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.persistence.PersistentDataType;

/**
 * Slideshow paintings: a painting that shows the next fitting motif every few seconds. The interval is stored on the
 * painting itself (persistent data), so slideshows keep running after restarts and chunk reloads without a data file.
 * Only paintings in loaded chunks are tracked, and they only change while a player is within {@code player-range}.
 * At most {@code max-changes-per-second} paintings change per second (0 = no limit): the rest wait for the next second,
 * oldest first, so a big gallery of slideshows never makes one tick heavy.
 */
final class Slideshow implements Listener {
    private final GalleryPlugin plugin;
    private final Vystorm.vystorm_core.compat.PlatformCompatInterface platform;
    private final NamespacedKey key, intervalKey;
    /** Loaded slideshow paintings → time of their next change. */
    private final Map<UUID, Long> due = java.util.Collections.synchronizedMap(new HashMap<>());
    private boolean enabled = true, sameSize = true, shuffle, sound;
    private int defaultSeconds = 30, minSeconds = 5, maxSeconds = 3600;
    private List<Integer> intervals = List.of(10, 30, 60, 300);
    private double range = 32;
    private int budget = 20;

    Slideshow(GalleryPlugin plugin, Vystorm.vystorm_core.compat.PlatformCompatInterface platform) {
        this.plugin = plugin;
        this.platform = platform;
        key = new NamespacedKey(plugin.owner, "slideshow");
        intervalKey = new NamespacedKey(plugin.owner, "slideshow-interval");
    }

    void load(ConfigurationSection config) {
        if (config == null) config = new org.bukkit.configuration.MemoryConfiguration();
        enabled = config.getBoolean("enabled", true);
        minSeconds = Math.max(1, config.getInt("min-seconds", 5));
        maxSeconds = Math.max(minSeconds, config.getInt("max-seconds", 3600));
        defaultSeconds = Math.clamp(config.getInt("default-seconds", 30), minSeconds, maxSeconds);
        List<Integer> steps = new ArrayList<>();
        for (int step : config.getIntegerList("intervals")) steps.add(Math.clamp(step, minSeconds, maxSeconds));
        intervals = steps.isEmpty() ? List.of(defaultSeconds) : List.copyOf(steps);
        sameSize = config.getBoolean("same-size", true);
        shuffle = config.getBoolean("shuffle", false);
        sound = config.getBoolean("sound", false);
        double playerRange = config.getDouble("player-range", 32);
        range = Double.isFinite(playerRange) ? Math.max(1, playerRange) : 32;
        budget = Math.max(0, config.getInt("max-changes-per-second", 20));
        // A lower max-seconds after a reload applies to slideshows that are already waiting, not only to new ones.
        long now = System.currentTimeMillis();
        for (var entry : due.entrySet()) {
            if (!(plugin.owner.getServer().getEntity(entry.getKey()) instanceof Painting painting)) continue;
            int seconds = seconds(painting);
            if (seconds > 0) entry.setValue(Math.min(entry.getValue(), now + seconds * 1000L));
        }
    }

    boolean enabled() { return enabled; }

    /** slideshow.enabled together with gallery.enabled. Off: no painting changes; the slideshows stay stored on the paintings. */
    void enabled(boolean on) { enabled = enabled && on; }

    int defaultSeconds() { return defaultSeconds; }
    int interval(Painting painting) {
        Integer last = painting.getPersistentDataContainer().get(intervalKey, PersistentDataType.INTEGER);
        return last == null ? defaultSeconds : Math.clamp(last, minSeconds, maxSeconds);
    }
    int minSeconds() { return minSeconds; }
    int maxSeconds() { return maxSeconds; }

    /** Seconds between motifs, 0 when the painting runs no slideshow. */
    int seconds(Painting painting) {
        Integer seconds = painting.getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
        return seconds == null ? 0 : Math.clamp(seconds, minSeconds, maxSeconds);
    }

    /** The interval a right-click on the menu button switches to. */
    int nextInterval(int current) { return Cycle.nextInterval(intervals, current); }

    /** Picks up slideshow paintings that are already loaded (plugin start, {@code /reload}). */
    void scan() {
        // Folia: no scan of every world (not allowed there); paintings are picked up when their chunk loads
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) return;
        for (World world : plugin.owner.getServer().getWorlds()) for (Painting painting : world.getEntitiesByClass(Painting.class)) track(painting);
    }

    private void track(Painting painting) {
        int seconds = seconds(painting);
        if (seconds > 0) due.putIfAbsent(painting.getUniqueId(), System.currentTimeMillis() + seconds * 1000L);
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) if (entity instanceof Painting painting) track(painting);
    }

    @EventHandler
    public void onUnload(EntitiesUnloadEvent event) {
        for (Entity entity : event.getEntities()) if (entity instanceof Painting) due.remove(entity.getUniqueId());
    }

    /** {@code /vgallery slideshow [seconds|off]} on the painting the player looks at; without a value it toggles. */
    void command(Player player, Painting painting, String arg, String label) {
        if (arg == null) { set(player, painting, seconds(painting) > 0 ? 0 : interval(painting)); return; }
        if (arg.equalsIgnoreCase("off") || arg.equalsIgnoreCase("stop")) { set(player, painting, 0); return; }
        int seconds = Cycle.seconds(arg);
        if (seconds < 0) { plugin.lang().send(player, "slideshow-usage", "label", label); return; }
        set(player, painting, Math.clamp(seconds, minSeconds, maxSeconds));
    }

    /** Menu button: left-click starts or stops, right-click switches to the next interval (and starts). */
    void click(Player player, Painting painting, boolean right) {
        int current = seconds(painting);
        if (right) set(player, painting, nextInterval(current > 0 ? current : interval(painting)));
        else set(player, painting, current > 0 ? 0 : interval(painting));
    }

    /** Starts ({@code seconds > 0}) or stops the slideshow after the permission, lock and protection checks. */
    void set(Player player, Painting painting, int seconds) {
        if (!enabled) { plugin.lang().send(player, "feature-off"); return; }
        if (!player.hasPermission("vystormgallery.slideshow")) { plugin.lang().send(player, "denied"); return; }
        if (!plugin.lock().check(player, painting)) return;
        if (!plugin.mayInteract(player, painting)) { plugin.lang().send(player, "denied"); return; }
        if (seconds <= 0) {
            int running = seconds(painting);
            if (running > 0) painting.getPersistentDataContainer().set(intervalKey, PersistentDataType.INTEGER, running);
            painting.getPersistentDataContainer().remove(key);
            due.remove(painting.getUniqueId());
            plugin.lang().send(player, "slideshow-off");
            return;
        }
        painting.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, seconds);
        due.put(painting.getUniqueId(), System.currentTimeMillis() + seconds * 1000L);
        plugin.lang().send(player, "slideshow-on", "time", Cycle.duration(seconds));
        player.sendMessage(status(player, painting));
    }

    String status(Player player, Painting painting) {
        var candidates = plugin.slideshowCandidates(painting, sameSize ? Cycle.Mode.SAME_SIZE : null);
        String current = ((org.bukkit.Keyed) painting.getArt()).getKey().toString();
        long alternatives = candidates.stream().filter(v -> !current.equals(v.key())).count();
        return plugin.lang().plain(player, plugin.flags.allowed(GalleryFlags.Key.SLIDESHOWS, painting.getLocation())
                ? "paint.slide-candidates" : "paint.slide-paused", "count", alternatives);
    }

    /** Runs every second: shows the next motif on due slideshow paintings that a player can see, within the budget. */
    void tick() {
        if (!enabled || due.isEmpty()) return;
        long now = System.currentTimeMillis();
        int left = budget <= 0 ? Integer.MAX_VALUE : budget;
        boolean folia = Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded();
        for (Map.Entry<UUID, Long> entry : dueFirst(due, now)) {
            if (left <= 0) break; // the rest stay due and go first next second
            Entity entity = plugin.owner.getServer().getEntity(entry.getKey());
            if (!(entity instanceof Painting painting)) { due.remove(entry.getKey()); continue; }
            if (!folia) { if (advance(painting, entry.getKey(), now)) left--; continue; }
            // Folia: the painting changes on the thread of its region; every one handed out counts against the budget
            due.put(entry.getKey(), now + minSeconds * 1000L);
            GalleryPlugin.onThread(plugin, painting, () -> advance(painting, entry.getKey(), now));
            left--;
        }
    }

    /** The next motif of one due painting; false when it was not changed (no viewer near, protected, stopped). */
    private boolean advance(Painting painting, UUID id, long now) {
        int seconds = painting.isValid() ? seconds(painting) : 0;
        if (seconds <= 0) { due.remove(id); return false; }
        due.put(id, now + seconds * 1000L);
        if (platform.getNearbyPlayers(painting.getLocation(), range).isEmpty()) return false;
        if (!plugin.flags.allowed(GalleryFlags.Key.SLIDESHOWS, painting.getLocation())) return false;
        plugin.advance(painting, sameSize ? Cycle.Mode.SAME_SIZE : null, shuffle, sound);
        return true;
    }

    /** Due entries (time reached), the longest waiting first. */
    static List<Map.Entry<UUID, Long>> dueFirst(Map<UUID, Long> due, long now) {
        List<Map.Entry<UUID, Long>> ready = new ArrayList<>();
        synchronized (due) { for (Map.Entry<UUID, Long> entry : due.entrySet()) if (now >= entry.getValue()) ready.add(Map.entry(entry.getKey(), entry.getValue())); }
        ready.sort(Map.Entry.comparingByValue());
        return ready;
    }

    int budget() { return budget; }

    void clear() { due.clear(); }
}
