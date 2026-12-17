package at.esoren.vystormgallery;

import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import at.esoren.vystormgallery.album.internal.RewardCommand;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Art;
import org.bukkit.entity.Player;

/**
 * The motif album: which motifs a player has hung (stored on the player), the album dialog and the rewards per
 * completed size group. {@link GalleryPlugin} keeps the entry points other classes call. Server thread only (on Folia
 * the player's thread).
 */
final class MotifAlbums {
    private final GalleryPlugin plugin;

    MotifAlbums(GalleryPlugin plugin) { this.plugin = plugin; }

    boolean albumEnabled() { return GalleryPlugin.enabled(plugin, Feature.GALLERY) && plugin.owner.getConfig().getBoolean(Feature.ALBUM.path, true); }

    List<Cycle.Variant> collectible() { return GalleryPlugin.all().stream().filter(v -> !plugin.excluded.contains(v.key())).toList(); }

    boolean albumRewards() {
        if (!GalleryPlugin.enabled(plugin, Feature.ALBUM_REWARDS)) return false;
        return plugin.owner.getConfig().getInt("album.reward-xp", 50) > 0
                || plugin.owner.getConfig().getStringList("album.reward-commands").stream().anyMatch(s -> !s.isBlank());
    }

    MotifAlbum album(Player player) {
        return MotifAlbum.decode(player.getPersistentDataContainer().get(plugin.albumKey, org.bukkit.persistence.PersistentDataType.STRING));
    }

    private void saveAlbum(Player player, MotifAlbum album) {
        player.getPersistentDataContainer().set(plugin.albumKey, org.bukkit.persistence.PersistentDataType.STRING, album.encode());
    }

    /** Records a motif the player hung; tells them about a new discovery and a completed size group. */
    void discover(Player player, Art art) {
        if (!plugin.albumEnabled() || art == null) return;
        MotifAlbum album = plugin.album(player);
        Cycle.Variant v = GalleryPlugin.variant(art);
        if (plugin.excluded.contains(v.key()) || !album.discover(v.key())) return;
        saveAlbum(player, album);
        if (!plugin.albumRewards()) return;
        for (MotifAlbum.Group g : album.groups(plugin.collectible()))
            if (g.size().equals(MotifAlbum.size(v)) && g.complete() && !g.rewarded()) plugin.lang.send(player, "album.group-complete", "size", g.size());
    }

    /** {@code /vgallery album}: progress per size group and a button to collect rewards. */
    void openAlbum(Player player) {
        var lang = plugin.lang;
        if (!plugin.albumEnabled()) { lang.send(player, "feature-off"); return; }
        MotifAlbum album = plugin.album(player);
        List<Cycle.Variant> all = plugin.collectible();
        List<Vystorm.vystorm_core.compat.dialog.DialogBody> body = new ArrayList<>();
        body.add(Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(lang.component(player, "album.intro", "found", album.count(all), "total", all.size())));
        Component lines = Component.empty();
        boolean first = true, claimable = false;
        for (MotifAlbum.Group g : album.groups(all)) {
            if (!first) lines = lines.append(Component.newline());
            String key = g.rewarded() ? "album.row-done" : plugin.albumRewards() && g.complete() ? "album.row-ready" : "album.row";
            lines = lines.append(lang.component(player, key, "size", g.size(), "found", g.found(), "total", g.total()));
            for (Cycle.Variant motif : all) if (g.size().equals(MotifAlbum.size(motif)) && !album.has(motif.key())) {
                Art missing = GalleryPlugin.arts().get(org.bukkit.NamespacedKey.fromString(motif.key()));
                if (missing != null) lines = lines.append(Component.text(" · ")).append(GalleryPlugin.title(missing));
            }
            claimable |= g.complete() && !g.rewarded();
            first = false;
        }
        body.add(Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(lines, 300));
        List<DialogButton> buttons = new ArrayList<>();
        if (plugin.albumRewards() && claimable) buttons.add(new DialogButton(lang.component(player, "album.claim"), (p, r) -> { plugin.claimAlbum(p); plugin.openAlbum(p); }));
        plugin.core.dialogs().open(plugin.owner, player, new DialogRequest(lang.component(player, "album.title"),
                body, List.of(), buttons, p -> p.isOnline() && plugin.owner.isEnabled(), () -> {}, lang.plain(player, "album.close"), 1));
    }

    /** Pays the reward of every completed, unrewarded size group: XP and optional console commands. */
    void claimAlbum(Player player) {
        MotifAlbum album = plugin.album(player);
        if (!plugin.albumEnabled() || !plugin.albumRewards()) return;
        List<String> done = album.claim(plugin.collectible());
        if (done.isEmpty()) return;
        saveAlbum(player, album);
        int xp = Math.clamp(plugin.owner.getConfig().getInt("album.reward-xp", 50), 0, 100_000);
        for (String size : done) {
            if (xp > 0) player.giveExp(xp);
            for (String command : plugin.owner.getConfig().getStringList("album.reward-commands")) {
                String line = RewardCommand.line(command, player.getName(), size);
                if (line == null) continue;
                if (plugin.tasks != null) plugin.tasks.console(line); // through Core: the global thread on Folia
                else plugin.owner.getServer().dispatchCommand(plugin.owner.getServer().getConsoleSender(), line);
            }
            plugin.lang.send(player, "album.rewarded", "size", size, "xp", xp);
        }
    }
}
