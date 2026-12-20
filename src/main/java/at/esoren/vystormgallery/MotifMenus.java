package at.esoren.vystormgallery;

import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import at.esoren.vystormgallery.paint.Artwork;
import at.esoren.vystormgallery.paint.PaintFeature;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Art;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;

/**
 * The menus around one painting: the hub dialog, the motif menu (panel or chest) with its filter, favourites and
 * buttons, the playlist chest and the motif picker of {@code /vgallery change}. {@link GalleryPlugin} keeps the entry
 * points other classes call. Server thread only (on Folia the player's thread).
 */
final class MotifMenus {
    private final GalleryPlugin plugin;

    MotifMenus(GalleryPlugin plugin) { this.plugin = plugin; }

    /** The hub dialog: album, exhibitions, own artworks, a report button and /vmenu. */
    void hub(Player player) {
        if (!GalleryPlugin.enabled(plugin, Feature.GALLERY) || !player.hasPermission("vystormgallery.use")) return;
        var lang = plugin.lang;
        var paint = plugin.paint;
        var buttons = new ArrayList<DialogButton>();
        if (plugin.albumEnabled()) buttons.add(new DialogButton(lang.component(player, "album.title"), (p, r) -> plugin.openAlbum(p)));
        if (GalleryPlugin.enabled(plugin, Feature.EXHIBITIONS)) buttons.add(new DialogButton(lang.component(player, "exhibitions.title"), (p, r) -> plugin.exhibitions.list(p, 0)));
        if (paint.on() && player.hasPermission(PaintFeature.PAINT)) buttons.add(new DialogButton(lang.component(player, "paint.menu-mine"), (p, r) -> paint.openMine(p)));
        Artwork target = paint.reportable(player);
        if (target != null) buttons.add(new DialogButton(lang.component(player, "qol.report", "name", target.name, "artist", target.artistName),
                (p, r) -> paint.askReport(p, target)));
        buttons.add(new DialogButton(lang.component(player, "qol.all-menus"), (p, r) -> { if (plugin.tasks != null) plugin.tasks.command(p, "vmenu"); else p.performCommand("vmenu"); }));
        plugin.core.dialogs().open(plugin.owner, player, new DialogRequest(lang.component(player, "qol.hub"),
                List.of(), List.of(), buttons, p -> p.isOnline() && GalleryPlugin.enabled(plugin, Feature.GALLERY) && p.hasPermission("vystormgallery.use"), () -> {}, lang.plain(player, "album.close"), 1));
    }

    /** Opens the motif menu on {@code page} (-1: the page with the current motif) with the lock and slideshow buttons. */
    void openMenu(Player player, Painting painting, int page) {
        if (plugin.galleryPanels != null && plugin.galleryPanels.openMotifs(player, painting, page)) return;
        plugin.openChestMenu(player, painting, page);
    }

    void openChestMenu(Player player, Painting painting, int page) {
        Set<String> favourites = plugin.favouritesOn ? plugin.favourites(player) : Set.of();
        List<Cycle.Variant> list = plugin.filteredMotifs(player, painting);
        player.openInventory(MotifMenu.build(plugin.core.compat().platform(), plugin.lang, player, painting.getUniqueId(), list, GalleryPlugin.variant(painting.getArt()).key(), GalleryPlugin.arts(), controls(player, painting), page,
                favourites, plugin.favouritesOn, plugin.albumEnabled() ? plugin.album(player) : null));
    }

    List<Cycle.Variant> motifCandidates(Player player, Painting painting) {
        return Cycle.favouritesFirst(Cycle.candidates(GalleryPlugin.all(), GalleryPlugin.variant(painting.getArt()), plugin.mode, plugin.excluded), plugin.favouritesOn ? plugin.favourites(player) : Set.of());
    }

    List<Cycle.Variant> filteredMotifs(Player p, Painting painting) {
        var candidates = plugin.motifCandidates(p, painting);
        var motifFilter = plugin.motifFilter;
        if (!motifFilter.active(p)) return candidates;
        return candidates.stream().filter(v -> {
            if (motifFilter.matches(p, v.key()) || motifFilter.matches(p, Cycle.pretty(v.key()))) return true;
            Art art = GalleryPlugin.arts().get(org.bukkit.NamespacedKey.fromString(v.key()));
            return art != null && motifFilter.matches(p, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                    .plainText().serialize(net.kyori.adventure.translation.GlobalTranslator.render(GalleryPlugin.title(art), plugin.core.compat().platform().locale(p))));
        }).toList();
    }

    void filterMotifs(Player p, UUID id) {
        plugin.motifFilter.change(plugin, plugin.core, p, who -> GalleryPlugin.enabled(plugin, Feature.MOTIF_MENU) && plugin.panelPainting(who, id) != null, () -> {
            Painting painting = plugin.panelPainting(p, id);
            if (painting == null) return;
            if (plugin.galleryPanels != null) plugin.galleryPanels.resetMotifs(p);
            plugin.openMenu(p, painting, 0);
        });
    }

    Painting panelPainting(Player player, UUID id) {
        if (id == null || !plugin.owner.isEnabled() || !player.isOnline()) return null;
        Entity entity = plugin.core.compat().platform().getEntity(player.getWorld(), id);
        if (!(entity instanceof Painting painting) || !GalleryPlugin.eligible(player, painting)
                || !player.getWorld().equals(painting.getWorld())
                || painting.getLocation().distanceSquared(player.getLocation()) > plugin.maxDistance * plugin.maxDistance) return null;
        return painting;
    }

    /** The player's favourite motif keys, stored on the player (shown first in the motif menu). */
    Set<String> favourites(Player player) {
        return Cycle.parseFavourites(player.getPersistentDataContainer().get(plugin.favouritesKey, org.bukkit.persistence.PersistentDataType.STRING), GalleryPlugin.MAX_FAVOURITES);
    }

    /** Shift-click in the motif menu: marks a motif as favourite or removes the mark. */
    void toggleFavourite(Player player, String key) {
        Set<String> favourites = plugin.favourites(player);
        boolean had = favourites.contains(key);
        if (!Cycle.toggleFavourite(favourites, key, GalleryPlugin.MAX_FAVOURITES)) {
            plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, "favourite-full", "max", Integer.toString(GalleryPlugin.MAX_FAVOURITES)));
            return;
        }
        if (favourites.isEmpty()) player.getPersistentDataContainer().remove(plugin.favouritesKey);
        else player.getPersistentDataContainer().set(plugin.favouritesKey, org.bukkit.persistence.PersistentDataType.STRING, String.join(",", favourites));
        Art art = GalleryPlugin.arts().get(org.bukkit.NamespacedKey.fromString(key));
        Component name = art == null ? Component.text(Cycle.pretty(key)) : GalleryPlugin.title(art);
        plugin.core.compat().platform().sendActionBar(player, plugin.lang.component(player, had ? "favourite-removed" : "favourite-added", "art", name));
    }

    /** Menu buttons the player may use: padlock (lock) and clock (slideshow), each only when enabled. */
    private List<MotifMenu.Control> controls(Player player, Painting painting) {
        var lock = plugin.lock;
        var slideshow = plugin.slideshow;
        var platform = plugin.core.compat().platform();
        var lang = plugin.lang;
        List<MotifMenu.Control> controls = new ArrayList<>();
        if (lock.enabled() && player.hasPermission("vystormgallery.lock")) {
            boolean locked = lock.owner(painting) != null;
            String lore = !locked ? "menu-lock-lore" : lock.canEdit(player, painting) ? "menu-unlock-lore" : "menu-locked-lore";
            controls.add(new MotifMenu.Control("lock", MotifMenu.button(platform, lang, player, locked ? Material.IRON_BARS : Material.TRIPWIRE_HOOK,
                    locked ? "menu-locked" : "menu-lock", lore, "owner", lock.ownerName(painting))));
        }
        if (slideshow.enabled() && player.hasPermission("vystormgallery.slideshow")) {
            int seconds = slideshow.seconds(painting);
            controls.add(new MotifMenu.Control("slideshow", MotifMenu.button(platform, lang, player, seconds > 0 ? Material.CLOCK : Material.ITEM_FRAME,
                    seconds > 0 ? "menu-slideshow-on" : "menu-slideshow-off", seconds > 0 ? "menu-slideshow-on-lore" : "menu-slideshow-off-lore",
                    "time", Cycle.duration(seconds > 0 ? seconds : slideshow.interval(painting)) + " · " + slideshow.status(player, painting), "next", Cycle.duration(slideshow.nextInterval(seconds > 0 ? seconds : slideshow.interval(painting))))));
        }
        // 1.21.0: the playlist, random and undo commands as buttons of the same menu
        if (plugin.playlistsAvailable(player)) controls.add(new MotifMenu.Control("playlist", MotifMenu.button(platform, lang, player, Material.WRITABLE_BOOK,
                "menu-playlist", "menu-playlist-lore", "count", Integer.toString(plugin.playlist.read(painting).size()))));
        controls.add(new MotifMenu.Control("random", MotifMenu.button(platform, lang, player, Material.ENDER_EYE, "menu-random", "menu-random-lore")));
        if (plugin.undoAvailable()) controls.add(new MotifMenu.Control("undo", MotifMenu.button(platform, lang, player, Material.RECOVERY_COMPASS, "menu-undo", "menu-undo-lore")));
        controls.add(new MotifMenu.Control("hub", MotifMenu.button(platform, lang, player, Material.BOOK, "qol.hub", "qol.hub-lore")));
        controls.add(new MotifMenu.Control("filter", MotifMenu.button(platform, lang, player, Material.SPYGLASS, plugin.motifFilter.label(player), "qol.filter-prompt")));
        return controls;
    }

    /** Called by the motif menu for a button click; the menu reopens with the new state. */
    void control(Player player, UUID paintingId, String id, boolean right, int page) {
        Entity entity = plugin.core.compat().platform().getEntity(player.getWorld(), paintingId);
        if (!(entity instanceof Painting painting) || !painting.isValid()) { player.closeInventory(); return; }
        if (painting.getLocation().distanceSquared(player.getLocation()) > plugin.maxDistance * plugin.maxDistance) { player.closeInventory(); plugin.lang.send(player, "ended"); return; }
        switch (id) {
            case "filter" -> { plugin.filterMotifs(player, paintingId); return; }
            case "hub" -> { plugin.hub(player); return; }
            case "random", "undo" -> {
                player.closeInventory();
                if (id.equals("random")) plugin.random(player, painting); else if (plugin.undoAvailable()) plugin.undo(player, painting);
                return;
            }
            case "playlist" -> {
                plugin.tasks.entityLater(player, 1L, () -> { if (player.isOnline() && painting.isValid()) plugin.openPlaylistChest(player, painting, 0); });
                return;
            }
            case "lock" -> plugin.lock.toggle(player, painting);
            default -> plugin.slideshow.click(player, painting, right);
        }
        plugin.tasks.entityLater(player, 1L, () -> { if (player.isOnline() && painting.isValid()) plugin.openMenu(player, painting, page); });
    }

    /** The playlist chest of the motif menu (1.21.0); without playlists it closes with the command's answer. */
    void confirmPlaylistClear(Player p, Painting painting, int page) {
        UUID id = painting.getUniqueId();
        if (!plugin.playlistsAvailable(p) || plugin.panelPainting(p, id) == null) { plugin.lang.send(p, "denied"); return; }
        int count = plugin.playlist.read(painting).size();
        if (count == 0) { plugin.lang.send(p, "playlist-empty"); return; }
        p.closeInventory();
        plugin.core.dialogs().confirm(plugin.owner, p, plugin.lang.ref("panel.playlist-clear"), plugin.lang.plain(p, "panel.playlist-clear-confirm", "count", count),
                () -> plugin.playlistClick(p, id, "clear", null, page), () -> plugin.playlistClick(p, id, "cancel", null, page),
                who -> plugin.playlistsAvailable(who) && plugin.panelPainting(who, id) != null);
    }

    void openPlaylistChest(Player player, Painting painting, int page) {
        var lang = plugin.lang;
        if (!plugin.playlistsAvailable(player)) {
            player.closeInventory();
            if (!GalleryPlugin.enabled(plugin, Feature.PLAYLISTS)) lang.send(player, "feature-off");
            else lang.send(player, plugin.slideshowEnabled() ? "denied" : "feature-needs", "switch", Feature.SLIDESHOW.path, "name", lang.plain(player, Feature.SLIDESHOW.label()));
            return;
        }
        player.openInventory(PlaylistMenu.build(plugin.core.compat().platform(), lang, player, painting.getUniqueId(), plugin.playlist.read(painting),
                GalleryPlugin.variant(painting.getArt()).key(), GalleryPlugin.arts(), page));
    }

    /** A click in the playlist chest: entry and button actions run the playlist code of the command, then it reopens. */
    void playlistClick(Player player, UUID paintingId, String action, String motif, int page) {
        Entity entity = plugin.core.compat().platform().getEntity(player.getWorld(), paintingId);
        if (!(entity instanceof Painting painting) || !painting.isValid()) { player.closeInventory(); return; }
        if (painting.getLocation().distanceSquared(player.getLocation()) > plugin.maxDistance * plugin.maxDistance) { player.closeInventory(); plugin.lang.send(player, "ended"); return; }
        switch (action) {
            case "back" -> { plugin.openMenu(player, painting, -1); return; }
            case "previous" -> page--;
            case "next" -> page++;
            case "ask-clear" -> { plugin.confirmPlaylistClear(player, painting, page); return; }
            case "cancel" -> { }
            default -> {
                if (!plugin.playlistsAvailable(player)) { plugin.openPlaylistChest(player, painting, page); return; }
                SlideshowPlaylist.Outcome outcome = plugin.playlist.change(player, painting, action, motif);
                if (outcome.key() != null) plugin.lang.send(player, outcome.key(), outcome.placeholders());
            }
        }
        if (player.isOnline() && painting.isValid()) plugin.openPlaylistChest(player, painting, page);
    }

    List<Cycle.Variant> fittingMotifs(Player player, Painting painting) {
        return PaintingFit.fitting(painting, plugin.motifCandidates(player, painting)).stream()
                .filter(v -> !plugin.excluded.contains(v.key())).toList();
    }

    List<String> changeNames(Player player) {
        Painting painting = plugin.lookedAt(player);
        if (painting == null) return List.of();
        return plugin.fittingMotifs(player, painting).stream().map(Cycle.Variant::key)
                .map(key -> key.startsWith("minecraft:") ? key.substring(10) : key).toList();
    }

    void changeChest(Player player, Painting painting, List<Cycle.Variant> motifs, int page) {
        var inventory = MotifMenu.build(plugin.core.compat().platform(), plugin.lang, player, painting.getUniqueId(), motifs,
                GalleryPlugin.variant(painting.getArt()).key(), GalleryPlugin.arts(), List.of(), page, Set.of(), false, null);
        ((MotifMenu) inventory.getHolder()).changePicker = true;
        try { plugin.core.gui().screens().keepAsChest(inventory); } catch (LinkageError older) { }
        player.openInventory(inventory);
    }

    /** Motif names for completion (namespace {@code minecraft:} left out), without excluded motifs. */
    List<String> motifs(Player player) {
        if (!GalleryPlugin.enabled(plugin, Feature.MOTIF_MENU) || player == null) return List.of();
        Painting painting = plugin.lookedAt(player);
        List<String> options = new ArrayList<>();
        for (Cycle.Variant variant : painting == null ? GalleryPlugin.all() : plugin.motifCandidates(player, painting)) {
            if (plugin.excluded.contains(variant.key())) continue;
            options.add(variant.key().startsWith("minecraft:") ? variant.key().substring(10) : variant.key());
        }
        return options;
    }
}
