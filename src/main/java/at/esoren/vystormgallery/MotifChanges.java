package at.esoren.vystormgallery;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Art;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Changing a painting's motif: the click and scroll session, the brush, a freshly hung painting, the menu and command
 * choices, random, undo and the slideshow step. The settings and the sessions live in {@link GalleryPlugin}, which
 * keeps the entry points other classes call. Server thread only (on Folia the thread of the player or painting).
 */
final class MotifChanges {
    private final GalleryPlugin plugin;

    MotifChanges(GalleryPlugin plugin) { this.plugin = plugin; }

    /** Stage ACT, registered in {@link GalleryPlugin#handleSharedEvents}. */
    void onClick(PlayerInteractEntityEvent event) {
        if (plugin.probing || event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Painting painting)) return;
        if (!GalleryPlugin.enabled(plugin, Feature.GALLERY)) return; // gallery.enabled off: paintings behave as in vanilla
        Player player = event.getPlayer();
        if (!(player.isSneaking() && plugin.sneakFlip) && !GalleryPlugin.enabled(plugin, Feature.SCROLL)) return; // scroll-mode.enabled off: no scroll session
        GalleryPlugin.Session selecting = plugin.sessions.get(player.getUniqueId());
        var held = player.getInventory().getItemInMainHand().getType();
        if (!held.isAir() && !(held == Material.PAINTING && selecting != null && selecting.painting().equals(painting.getUniqueId())) || player.getGameMode() == GameMode.SPECTATOR) return;
        if (!player.hasPermission("vystormgallery.use")) return;
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        event.setCancelled(true);
        if (!plugin.lock.check(player, painting)) return;
        GalleryPlugin.Session current = plugin.sessions.get(player.getUniqueId());
        if (player.isSneaking() && plugin.sneakFlip) {
            flip(player, painting, 1, false);
            return;
        }
        if (current != null && current.painting().equals(painting.getUniqueId())) {
            plugin.sessions.remove(player.getUniqueId());
            plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "kept", "art", GalleryPlugin.title(painting.getArt())));
            if (plugin.sound) painting.getWorld().playSound(painting.getLocation(), Sound.ENTITY_PAINTING_PLACE, 0.7f, 1f);
            return;
        }
        if (!plugin.mayInteract(player, painting)) return; // region protection: no scroll session on foreign paintings
        int options = Cycle.candidates(GalleryPlugin.all(), GalleryPlugin.variant(painting.getArt()), plugin.mode, plugin.excluded).size();
        if (options <= 1) {
            plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "no-options"));
            return;
        }
        plugin.sessions.put(player.getUniqueId(), new GalleryPlugin.Session(painting.getUniqueId(), System.currentTimeMillis(), painting.getArt(), painting.getArt()));
        plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "scroll-hint", "count", Integer.toString(options)));
    }

    /** The mouse wheel during a scroll session (Bukkit listener in {@link GalleryPlugin#onScroll}). */
    void onScroll(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        GalleryPlugin.Session session = plugin.sessions.get(player.getUniqueId());
        if (session == null) return;
        if (!GalleryPlugin.enabled(plugin, Feature.SCROLL)) { plugin.sessions.remove(player.getUniqueId()); return; }
        int direction = Cycle.scroll(event.getPreviousSlot(), event.getNewSlot());
        if (direction == 0) { plugin.sessions.remove(player.getUniqueId()); return; }
        Entity entity = plugin.core.compat().platform().getEntity(player.getWorld(), session.painting());
        boolean expired = System.currentTimeMillis() - session.lastActive() > plugin.timeoutMillis;
        if (!(entity instanceof Painting painting) || expired || !GalleryPlugin.eligible(player, painting) || !plugin.lock.canEdit(player, painting)
                || !java.util.Objects.equals(painting.getLocation().getWorld(), player.getWorld())
                || painting.getLocation().distanceSquared(player.getLocation()) > plugin.maxDistance * plugin.maxDistance
                || !PaintingSight.hits(player, painting, plugin.maxDistance)
                || !plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) { plugin.sessions.remove(player.getUniqueId()); return; }
        event.setCancelled(true);
        if (!GalleryPlugin.sameArt(painting.getArt(), session.last())) { plugin.sessions.remove(player.getUniqueId()); return; }
        flip(player, painting, direction, true);
        plugin.sessions.put(player.getUniqueId(), new GalleryPlugin.Session(session.painting(), System.currentTimeMillis(), session.original(), painting.getArt()));
    }

    /**
     * A freshly hung painting goes straight into scroll mode, so players pick the motif right away.
     * Stage OBSERVE, registered in {@link GalleryPlugin#handleSharedEvents}.
     */
    void onPlace(HangingPlaceEvent event) {
        if (!(event.getEntity() instanceof Painting painting) || event.getPlayer() == null) return;
        if (GalleryPlugin.enabled(plugin, Feature.GALLERY)) plugin.lock.placed(event.getPlayer(), painting);
        if (!plugin.selectOnPlace && !plugin.albumEnabled()) return;
        Player player = event.getPlayer();
        if (!player.hasPermission("vystormgallery.use")) return;
        plugin.tasks.entityLater(player, 1L, () -> { // on the player's thread (Folia)
            if (!painting.isValid() || !player.isOnline()) return;
            plugin.discover(player, painting.getArt());
            if (!plugin.selectOnPlace || player.getPersistentDataContainer().has(new org.bukkit.NamespacedKey(plugin.owner, "skip-auto-select"))) return;
            if (!plugin.flags.allowed(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
            int options = Cycle.candidates(GalleryPlugin.all(), GalleryPlugin.variant(painting.getArt()), plugin.mode, plugin.excluded).size();
            if (options <= 1) return;
            plugin.sessions.put(player.getUniqueId(), new GalleryPlugin.Session(painting.getUniqueId(), System.currentTimeMillis(), painting.getArt(), painting.getArt()));
            plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "scroll-hint", "count", Integer.toString(options)));
        });
    }

    /**
     * Painting brush: sneak + right-click a painting with a brush copies its motif onto the brush, right-click
     * another painting applies it (when it fits there). Stage ACT, registered in {@link GalleryPlugin#handleSharedEvents}.
     */
    void onBrush(PlayerInteractEntityEvent event) {
        if (plugin.probing || !plugin.brush || event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Painting painting)) return;
        Player player = event.getPlayer();
        org.bukkit.inventory.ItemStack tool = player.getInventory().getItemInMainHand();
        if (tool.getType() != org.bukkit.Material.BRUSH || !player.hasPermission("vystormgallery.use")) return;
        if (player.getGameMode() == GameMode.SPECTATOR) return;
        if (!player.isSneaking() && !plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        event.setCancelled(true);
        var lang = plugin.lang;
        var brushKey = plugin.brushKey;
        if (player.isSneaking()) {
            // Copying reads a painting the player may not be allowed to touch: same lock and region rules as changing it.
            if (!GalleryPlugin.eligible(player, painting) || !plugin.lock.check(player, painting) || !plugin.mayInteract(player, painting)) return;
            String key = ((org.bukkit.Keyed) painting.getArt()).getKey().toString();
            plugin.core.compat().platform().editMeta(tool, meta -> {
                var platform = plugin.core.compat().platform();
                var existing = platform.lore(meta);
                List<Component> lore = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
                var data = meta.getPersistentDataContainer();
                var marker = new org.bukkit.NamespacedKey(plugin.owner, "motif-lore");
                String previous = data.get(marker, org.bukkit.persistence.PersistentDataType.STRING);
                var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
                if (previous != null) {
                    for (int i = 0; i < lore.size(); i++) if (plain.serialize(lore.get(i)).equals(previous)) { lore.remove(i); break; }
                } else if (data.has(brushKey) && lore.size() == 1) {
                    String old = data.get(brushKey, org.bukkit.persistence.PersistentDataType.STRING);
                    var oldKey = old == null ? null : org.bukkit.NamespacedKey.fromString(old);
                    Art prior = oldKey == null ? null : GalleryPlugin.arts().get(oldKey);
                    if (prior != null && plain.serialize(lore.getFirst()).equals(plain.serialize(lang.component(player, "brush-lore", "art", GalleryPlugin.title(prior))))) lore.clear();
                }
                Component line = lang.component(player, "brush-lore", "art", GalleryPlugin.title(painting.getArt())).decorationIfAbsent(net.kyori.adventure.text.format.TextDecoration.ITALIC, net.kyori.adventure.text.format.TextDecoration.State.FALSE);
                lore.add(line);
                platform.lore(meta, lore);
                data.set(brushKey, org.bukkit.persistence.PersistentDataType.STRING, key);
                data.set(marker, org.bukkit.persistence.PersistentDataType.STRING, plain.serialize(line));
            });
            plugin.core.compat().platform().sendActionBar(player, lang.component(player, "brush-copied", "art", GalleryPlugin.title(painting.getArt())));
            return;
        }
        String stored = tool.hasItemMeta() ? tool.getItemMeta().getPersistentDataContainer().get(brushKey, org.bukkit.persistence.PersistentDataType.STRING) : null;
        org.bukkit.NamespacedKey storedKey = stored == null ? null : org.bukkit.NamespacedKey.fromString(stored);
        Art art = storedKey == null ? null : GalleryPlugin.arts().get(storedKey); // a malformed stored key counts as an empty brush
        if (art == null) { plugin.core.compat().platform().sendActionBar(player, lang.component(player, "brush-empty")); return; }
        if (GalleryPlugin.sameArt(art, painting.getArt()) || !plugin.lock.check(player, painting)) return;
        if (!plugin.apply(player, painting, art)) plugin.core.compat().platform().sendActionBar(player, lang.component(player, "does-not-fit", "art", GalleryPlugin.title(art)));
    }

    /** {@code /vgallery random} on this painting; the motif menu's Random button runs it too (1.21.0). */
    void random(Player player, Painting painting) {
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        if (!plugin.lock.check(player, painting)) return;
        List<Cycle.Variant> list = new ArrayList<>(Cycle.candidates(GalleryPlugin.all(), GalleryPlugin.variant(painting.getArt()), plugin.mode, plugin.excluded));
        java.util.Collections.shuffle(list);
        Registry<Art> registry = GalleryPlugin.arts();
        for (Cycle.Variant next : list) {
            Art art = registry.get(org.bukkit.NamespacedKey.fromString(next.key()));
            if (art != null && !GalleryPlugin.sameArt(art, painting.getArt()) && plugin.apply(player, painting, art)) return;
        }
        plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "no-options"));
    }

    List<Cycle.Variant> slideshowCandidates(Painting painting, Cycle.Mode slideMode) {
        var list = Cycle.candidates(GalleryPlugin.all(), GalleryPlugin.variant(painting.getArt()), slideMode == null ? plugin.mode : slideMode, plugin.excluded);
        return new ArrayList<>(GalleryPlugin.enabled(plugin, Feature.PLAYLISTS) ? SlideshowPlaylist.candidates(list, plugin.playlist.read(painting), plugin.excluded) : list);
    }

    /** Slideshow step: the next fitting motif (or a random one), quietly, without an action bar. */
    void advance(Painting painting, Cycle.Mode slideMode, boolean shuffle, boolean playSound) {
        Art currentArt = painting.getArt();
        List<Cycle.Variant> list = plugin.slideshowCandidates(painting, slideMode);
        int index = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(GalleryPlugin.variant(currentArt).key())) index = i;
        if (shuffle) { if (index >= 0) list.remove(index); java.util.Collections.shuffle(list); index = -1; }
        Registry<Art> registry = GalleryPlugin.arts();
        for (int tries = 1; tries <= list.size(); tries++) {
            Cycle.Variant next = list.get(Cycle.step(index, list.size(), tries));
            Art art = registry.get(org.bukkit.NamespacedKey.fromString(next.key()));
            if (art == null || GalleryPlugin.sameArt(art, currentArt) || !painting.setArt(art, false)) continue;
            plugin.undo.invalidate(painting);
            if (playSound) painting.getWorld().playSound(painting.getLocation(), Sound.ENTITY_PAINTING_PLACE, 0.4f, Cycle.pitch(PaintingCompat.access().width(art) * PaintingCompat.access().height(art)));
            return;
        }
    }

    /** {@code /vgallery undo} on this painting; the motif menu's Undo button runs it too (1.21.0). */
    void undo(Player player, Painting painting) {
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        if (plugin.undo.restore(plugin, player, painting)) plugin.sessions.remove(player.getUniqueId());
    }

    /** {@code /vgallery <motif>}: hangs a motif by name (namespace optional) on the painting the player looks at. */
    void pick(Player player, String name) {
        Painting painting = plugin.lookedAt(player);
        if (painting == null) { plugin.lang.send(player, "look-at-painting"); return; }
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        String key = Cycle.key(name);
        boolean offered = Cycle.candidates(GalleryPlugin.all(), GalleryPlugin.variant(painting.getArt()), plugin.mode, plugin.excluded).stream().anyMatch(v -> v.key().equals(key));
        Art art = offered ? GalleryPlugin.arts().get(org.bukkit.NamespacedKey.fromString(key)) : null;
        if (art == null) { plugin.lang.send(player, "unknown-motif", "name", name); return; }
        if (!plugin.lock.check(player, painting)) return;
        if (GalleryPlugin.sameArt(art, painting.getArt())) { plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "kept", "art", GalleryPlugin.title(art))); return; }
        if (!plugin.apply(player, painting, art)) plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "does-not-fit", "art", GalleryPlugin.title(art)));
    }

    /** Called by the motif menu. */
    void choose(Player player, UUID paintingId, String key) {
        if (GalleryPlugin.off(plugin, player, Feature.MOTIF_MENU)) return;
        Entity entity = plugin.core.compat().platform().getEntity(player.getWorld(), paintingId);
        Art art = GalleryPlugin.arts().get(org.bukkit.NamespacedKey.fromString(key));
        if (!(entity instanceof Painting painting) || !painting.isValid() || art == null) { player.closeInventory(); return; }
        if (painting.getLocation().distanceSquared(player.getLocation()) > plugin.maxDistance * plugin.maxDistance) { player.closeInventory(); plugin.lang.send(player, "ended"); return; }
        if (!plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())) return;
        if (!GalleryPlugin.sameArt(art, painting.getArt()) && !plugin.lock.check(player, painting)) return;
        if (GalleryPlugin.sameArt(art, painting.getArt()) || plugin.apply(player, painting, art)) player.closeInventory();
        else plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "does-not-fit", "art", GalleryPlugin.title(art)));
    }

    /** {@code /vgallery cancel}: puts back the motif the scroll session started with. */
    void cancel(Player p) {
        GalleryPlugin.Session session = plugin.sessions.remove(p.getUniqueId());
        Painting painting = session == null ? null : plugin.panelPainting(p, session.painting());
        if (painting == null || !GalleryPlugin.enabled(plugin, Feature.SCROLL) || !PaintingSight.hits(p, painting, plugin.maxDistance)
                || System.currentTimeMillis() - session.lastActive() > plugin.timeoutMillis
                || !GalleryPlugin.sameArt(painting.getArt(), session.last()) || !plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, p, painting.getLocation())
                || !plugin.lock.check(p, painting) || !plugin.mayInteract(p, painting) || !plugin.offered(painting, session.original()) || !painting.setArt(session.original(), false)) {
            plugin.lang.send(p, "ended"); return;
        }
        plugin.undo.invalidate(painting);
        plugin.lang.send(p, "kept", "art", GalleryPlugin.title(session.original()));
    }

    /** Moves the painting {@code direction} motifs on, skipping motifs that do not fit the wall. */
    private void flip(Player player, Painting painting, int direction, boolean preview) {
        Art currentArt = painting.getArt();
        Cycle.Variant current = GalleryPlugin.variant(currentArt);
        List<Cycle.Variant> list = Cycle.candidates(GalleryPlugin.all(), current, plugin.mode, plugin.excluded);
        int index = 0;
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(current.key())) index = i;
        Registry<Art> registry = GalleryPlugin.arts();
        for (int tries = 1; tries < list.size(); tries++) {
            Cycle.Variant next = list.get(Cycle.step(index, list.size(), direction * tries));
            Art art = registry.get(org.bukkit.NamespacedKey.fromString(next.key()));
            if (art == null || GalleryPlugin.sameArt(art, currentArt)) continue;
            if (apply(player, painting, art, preview)) return;
        }
        plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "no-options"));
    }

    boolean apply(Player player, Painting painting, Art art, boolean preview) {
        // Recheck at the moment of the change: rights, game mode, lock and region may have changed since the click,
        // and the motif must still be offered under the current config (excluded list, size mode).
        if (!GalleryPlugin.eligible(player, painting) || !plugin.lock.check(player, painting) || !plugin.mayInteract(player, painting) || !plugin.offered(painting, art)) return false;
        Art before = painting.getArt();
        if (!painting.setArt(art, false)) return false;
        plugin.undo.remember(player, painting, before, art);
        plugin.discover(player, art);
        if (plugin.sound) {
            float pitch = Cycle.pitch(PaintingCompat.access().width(art) * PaintingCompat.access().height(art));
            if (preview) player.playSound(painting.getLocation(), Sound.ENTITY_PAINTING_PLACE, 0.7f, pitch);
            else painting.getWorld().playSound(painting.getLocation(), Sound.ENTITY_PAINTING_PLACE, 0.7f, pitch);
        }
        List<Cycle.Variant> list = Cycle.candidates(GalleryPlugin.all(), GalleryPlugin.variant(art), plugin.mode, plugin.excluded);
        int position = 1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(GalleryPlugin.variant(art).key())) position = i + 1;
        if (GalleryPlugin.enabled(plugin, Feature.ACTION_BAR)) plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "changed", "art", GalleryPlugin.title(art), "pos", Integer.toString(position), "total", Integer.toString(list.size()),
                "size", PaintingCompat.access().width(art) + "×" + PaintingCompat.access().height(art)));
        return true;
    }

    /** Release the wheel on the first tick the player loses sight of the selected painting. */
    void tick() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, GalleryPlugin.Session> entry : List.copyOf(plugin.sessions.entrySet())) {
            Player player = plugin.owner.getServer().getPlayer(entry.getKey());
            if (player == null) { plugin.sessions.remove(entry.getKey(), entry.getValue()); continue; }
            // the painting is near the player: checked on his thread (Folia)
            GalleryPlugin.onThread(plugin, player, () -> {
                GalleryPlugin.Session session = entry.getValue();
                Entity entity = plugin.core.compat().platform().getEntity(player.getWorld(), session.painting());
                boolean ended = !(entity instanceof Painting painting) || !entity.isValid() || now - session.lastActive() > plugin.timeoutMillis
                        || entity.getLocation().distanceSquared(player.getLocation()) > plugin.maxDistance * plugin.maxDistance
                        || !PaintingSight.hits(player, painting, plugin.maxDistance);
                if (ended && plugin.sessions.remove(entry.getKey(), session)) plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "ended"));
            });
        }
    }
}
