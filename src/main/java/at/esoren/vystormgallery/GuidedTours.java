package at.esoren.vystormgallery;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Guided tours: a published exhibition can be walked as a tour. The visitor goes to each painting in the exhibition's
 * order; on arrival they read the stop's caption (set by the owner per painting), and after the last stop they get
 * the finish reward once per exhibition. Captions and finished tours are kept in {@code tours.yml}; running tours live
 * in memory. Server thread.
 */
final class GuidedTours implements Listener {
    static final int MAX_CAPTION = 160;
    private static final long TIMEOUT = 30 * 60_000L;

    record Tour(UUID exhibition, int stop, long started, boolean skipped) {}
    private final Map<UUID, Location> lastGuidance = java.util.Collections.synchronizedMap(new HashMap<>());
    private final org.bukkit.NamespacedKey checkpoint, quiet;

    /** Index of the stop the visitor reaches at {@code distanceSquared}, or the same stop when still on the way. */
    static int advance(int stop, double distanceSquared, double radius) { return distanceSquared <= radius * radius ? stop + 1 : stop; }

    private final GalleryPlugin plugin;
    private final AtomicFilesInterface files;
    private final ExhibitionStore data;
    private final Path file;
    private final Map<UUID, Tour> tours = java.util.Collections.synchronizedMap(new HashMap<>());
    private record Stop(UUID show, UUID painting) {}
    private final Map<Stop, String> captions = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Set<UUID>> finished = java.util.Collections.synchronizedMap(new HashMap<>());

    /** @param files Core's file part, {@code api.data().files()} */
    GuidedTours(GalleryPlugin plugin, AtomicFilesInterface files, ExhibitionStore data, Path file) {
        this.plugin = plugin; this.files = files; this.data = data; this.file = file;
        checkpoint = new org.bukkit.NamespacedKey(plugin.owner, "tour-checkpoint");
        quiet = new org.bukkit.NamespacedKey(plugin.owner, "tour-quiet");
        if (!Files.exists(file)) return;
        // a corrupt tours.yml is set aside by Core instead of being overwritten by the next save
        YamlConfiguration y = files.readYaml(file, plugin.owner.getLogger());
        if (y == null) return;
        var c = y.getConfigurationSection("captions");
        if (c != null) for (String key : c.getKeys(false)) try {
            String text = c.getString(key, "");
            if (ExhibitionStore.text(text, MAX_CAPTION, false)) {
                UUID painting = UUID.fromString(key);
                for (var show : data.all()) if (show.paintings().stream().anyMatch(ref -> ref.entity().equals(painting)))
                    captions.put(new Stop(show.id(), painting), text);
            }
        } catch (IllegalArgumentException ignored) { /* damaged row */ }
        var shows = y.getConfigurationSection("show-captions");
        if (shows != null) for (String id : shows.getKeys(false)) {
            var stops = shows.getConfigurationSection(id);
            if (stops == null) continue;
            for (String key : stops.getKeys(false)) try {
                String text = stops.getString(key, "");
                if (ExhibitionStore.text(text, MAX_CAPTION, false)) captions.put(new Stop(UUID.fromString(id), UUID.fromString(key)), text);
            } catch (IllegalArgumentException invalid) { /* ignore malformed key */ }
        }
        var f = y.getConfigurationSection("finished");
        if (f != null) for (String key : f.getKeys(false)) try {
            Set<UUID> players = java.util.concurrent.ConcurrentHashMap.newKeySet();
            for (String id : f.getStringList(key)) players.add(UUID.fromString(id));
            finished.put(UUID.fromString(key), players);
        } catch (IllegalArgumentException ignored) { /* damaged row */ }
    }

    /** tours.enabled; tours need exhibitions.enabled (and gallery.enabled) as well. */
    boolean enabled() {
        return plugin.owner.getConfig().getBoolean("tours.enabled", true) && GalleryPlugin.enabled(plugin, Feature.EXHIBITIONS);
    }

    /** Ends every running tour (switched off). */
    void endAll() { tours.clear(); lastGuidance.clear(); }
    String caption(UUID show, UUID painting) { return captions.get(new Stop(show, painting)); }
    boolean touring(Player player) { return tours.containsKey(player.getUniqueId()); }

    /** Owner sets (or with empty text clears) the caption of one painting of their exhibition. */
    boolean caption(UUID show, UUID painting, String text) {
        Stop key = new Stop(show, painting);
        String prior = captions.get(key);
        String clean = text == null ? "" : text.strip();
        if (clean.isEmpty()) captions.remove(key);
        else if (!ExhibitionStore.text(clean, MAX_CAPTION, false)) return false;
        else captions.put(key, clean);
        if (save()) return true;
        if (prior == null) captions.remove(key); else captions.put(key, prior);
        return false;
    }

    void start(Player player, UUID exhibition) {
        var e = data.get(exhibition);
        if (!enabled()) { plugin.lang().send(player, "feature-off"); return; }
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.GUIDED_TOURS, player, player.getLocation())) return;
        if (e == null || !e.visible(player.getUniqueId())) { plugin.lang().send(player, "exhibitions.result-denied"); return; }
        if (e.paintings().size() < 2) { plugin.lang().send(player, "exhibitions.tour-too-short"); return; }
        remember(player, new Tour(exhibition, 0, System.currentTimeMillis(), false), e);
        player.closeInventory();
        plugin.lang().send(player, "paint.tour-advance");
        plugin.lang().send(player, "paint.tour-resume");
        plugin.lang().send(player, "exhibitions.tour-started", "title", e.title(), "count", e.paintings().size());
    }

    private void remember(Player player, Tour tour, ExhibitionStore.Exhibition show) {
        tours.put(player.getUniqueId(), tour);
        lastGuidance.remove(player.getUniqueId());
        String value = show.id() + "/" + show.paintings().get(tour.stop()).entity() + "/" + System.currentTimeMillis() + "/" + tour.skipped();
        player.getPersistentDataContainer().set(checkpoint, org.bukkit.persistence.PersistentDataType.STRING, value);
    }

    void resume(Player player) {
        String saved = player.getPersistentDataContainer().get(checkpoint, org.bukkit.persistence.PersistentDataType.STRING);
        if (enabled() && saved != null && plugin.flags.allowedOrTell(GalleryFlags.Key.GUIDED_TOURS, player, player.getLocation())) try {
            String[] parts = saved.split("/");
            var e = data.get(UUID.fromString(parts[0]));
            if (parts.length == 4 && e != null && e.visible(player.getUniqueId()) && e.paintings().size() >= 2
                    && System.currentTimeMillis() - Long.parseLong(parts[2]) <= 86_400_000L) {
                for (int i = 0; i < e.paintings().size(); i++) if (e.paintings().get(i).entity().toString().equals(parts[1])) {
                    remember(player, new Tour(e.id(), i, System.currentTimeMillis(), Boolean.parseBoolean(parts[3])), e);
                    plugin.lang().send(player, "paint.tour-advance"); return;
                }
            }
        } catch (IllegalArgumentException invalid) { /* invalid checkpoint */ }
        plugin.lang().send(player, "exhibitions.tour-none");
    }

    void quiet(Player player) {
        var settings = player.getPersistentDataContainer();
        if (settings.has(quiet)) settings.remove(quiet); else settings.set(quiet, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        lastGuidance.remove(player.getUniqueId());
        player.sendMessage(plugin.lang().plain(player, "qol.quiet-status", "state", settings.has(quiet) ? "✓" : "✗"));
    }

    private Tour stopTracking(Player player) {
        lastGuidance.remove(player.getUniqueId());
        return tours.remove(player.getUniqueId());
    }

    boolean stop(Player player) {
        if (stopTracking(player) == null) return false;
        player.getPersistentDataContainer().remove(checkpoint);
        plugin.lang().send(player, "exhibitions.tour-stopped");
        return true;
    }

    @EventHandler public void quit(PlayerQuitEvent event) { stopTracking(event.getPlayer()); }

    @EventHandler public void joined(org.bukkit.event.player.PlayerJoinEvent event) {
        if (enabled() && event.getPlayer().getPersistentDataContainer().has(checkpoint)) plugin.lang().send(event.getPlayer(), "paint.tour-resume");
    }

    void next(Player player, boolean skip) { visit(player, true, skip); }

    void tick() {
        if (!enabled()) { endAll(); return; }
        for (UUID id : List.copyOf(tours.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) GalleryPlugin.onThread(plugin, player, () -> visit(player, false, false)); // his thread (Folia)
        }
    }

    private void visit(Player player, boolean explicit, boolean skip) {
        UUID id = player.getUniqueId();
        Tour tour = tours.get(id);
        if (tour == null) { if (explicit) plugin.lang().send(player, "exhibitions.tour-none"); return; }
        var e = data.get(tour.exhibition());
        if (!enabled() || e == null || !e.visible(id) || e.paintings().size() < 2 || tour.stop() >= e.paintings().size()) { stop(player); return; }
        if (System.currentTimeMillis() - tour.started() > TIMEOUT) {
            stopTracking(player);
            plugin.lang().send(player, "exhibitions.tour-stopped");
            plugin.lang().send(player, "paint.tour-resume");
            return;
        }
        var ref = e.paintings().get(tour.stop());
        World world = Bukkit.getWorld(ref.world());
        Location here = player.getLocation();
        Location previous = lastGuidance.put(id, here);
        boolean guide = explicit || (!player.getPersistentDataContainer().has(quiet) && !here.equals(previous));
        boolean loaded = world != null && world.isChunkLoaded(ref.x() >> 4, ref.z() >> 4);
        var entity = loaded ? plugin.stopEntity(world, ref.entity()) : null;
        Object title = plugin.stopTitle(entity, ref, player);
        boolean unavailable = world == null || loaded && title == null;
        if (unavailable) {
            if (!skip) { if (guide) plugin.lang().send(player, "paint.tour-unavailable"); return; }
        } else {
            if (world != player.getWorld()) {
                if (guide) plugin.lang().actionBar(player, "exhibitions.tour-world", "number", tour.stop() + 1, "total", e.paintings().size(), "world", world.getName());
                return;
            }
            Location at = new Location(world, ref.x() + 0.5, ref.y() + 0.5, ref.z() + 0.5);
            double distance = here.distanceSquared(at);
            double radius = Math.clamp(plugin.owner.getConfig().getDouble("tours.arrival-radius", 4), 1.5, 16);
            if (!loaded || advance(tour.stop(), distance, radius) == tour.stop()) {
                if (guide) {
                    plugin.lang().actionBar(player, "exhibitions.tour-next", "number", tour.stop() + 1, "total", e.paintings().size(),
                            "distance", (int) Math.sqrt(distance), "x", ref.x(), "y", ref.y(), "z", ref.z());
                    if (distance <= 48 * 48 && !player.getPersistentDataContainer().has(quiet)) player.spawnParticle(Particle.END_ROD, at, 4, 0.4, 0.4, 0.4, 0.01);
                }
                return;
            }
            if (!explicit || skip || !plugin.facingStop(player, ref.entity())) {
                if (guide) plugin.lang().actionBar(player, "paint.tour-advance");
                return;
            }
            String caption = captions.getOrDefault(new Stop(e.id(), ref.entity()), "");
            plugin.lang().send(player, caption.isEmpty() ? "exhibitions.tour-stop-plain" : "exhibitions.tour-stop", "number", tour.stop() + 1,
                    "total", e.paintings().size(), "motif", title, "caption", caption);
            if (!player.getPersistentDataContainer().has(quiet)) player.playSound(here, "minecraft:block.note_block.chime", 0.6f, 1.2f);
        }
        int next = tour.stop() + 1;
        if (next >= e.paintings().size()) finish(player, e, tour.skipped() || skip);
        else remember(player, new Tour(e.id(), next, tour.started(), tour.skipped() || skip), e);
    }

    private void finish(Player player, ExhibitionStore.Exhibition e, boolean skipped) {
        stopTracking(player);
        player.getPersistentDataContainer().remove(checkpoint);
        plugin.lang().send(player, "exhibitions.tour-done", "title", e.title());
        int xp = Math.clamp(plugin.owner.getConfig().getInt("tours.reward-xp", 50), 0, 10_000);
        if (skipped || xp <= 0 || e.owner().equals(player.getUniqueId())) return;
        Set<UUID> done = finished.computeIfAbsent(e.id(), k -> java.util.concurrent.ConcurrentHashMap.newKeySet());
        if (!done.add(player.getUniqueId())) return;
        if (!save()) { done.remove(player.getUniqueId()); return; }
        player.giveExp(xp);
        plugin.lang().send(player, "exhibitions.tour-reward", "xp", xp);
    }

    private boolean save() {
        YamlConfiguration y = new YamlConfiguration();
        y.createSection("captions");
        captions.forEach((stop, text) -> y.set("show-captions." + stop.show() + "." + stop.painting(), text));
        y.createSection("finished");
        finished.forEach((exhibition, players) -> { if (data.get(exhibition) != null)
            y.set("finished." + exhibition, players.stream().map(UUID::toString).sorted().toList()); });
        try { files.write(file, y); return true; }
        catch (java.io.IOException failure) { plugin.owner.getLogger().warning("tours.yml not saved: " + failure.getMessage()); return false; }
    }

    void close() { endAll(); }
}
