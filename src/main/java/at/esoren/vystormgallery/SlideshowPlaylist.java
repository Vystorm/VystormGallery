package at.esoren.vystormgallery;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** An ordered selection stored on each painting; an empty list uses the usual slideshow candidates. */
final class SlideshowPlaylist {
    static final int MAX = 54;
    private final GalleryPlugin plugin;
    private final NamespacedKey key;

    SlideshowPlaylist(GalleryPlugin plugin) {
        this.plugin = plugin;
        key = new NamespacedKey(plugin.owner, "slideshow-playlist");
    }

    List<String> read(Painting painting) {
        return new ArrayList<>(Cycle.parseFavourites(painting.getPersistentDataContainer().get(key, PersistentDataType.STRING), MAX));
    }

    /**
     * What a playlist action said: a language key with its placeholders, {@code changed} when the stored list changed.
     * A null key means the player was already told (the lock check sends its own message).
     */
    record Outcome(boolean changed, String key, Object... placeholders) {}

    /** {@code /vgallery playlist <action>}: acts on the painting's current motif and answers in chat. */
    void command(Player player, Painting painting, String action) {
        command(player, painting, action, null);
    }

    void command(Player player, Painting painting, String action, String argument) {
        if ("add".equals(action) && argument != null) {
            for (String entry : argument.strip().split("[,\\s]+")) {
                String key = Cycle.key(entry);
                NamespacedKey id = key == null ? null : NamespacedKey.fromString(key);
                var art = id == null ? null : GalleryPlugin.arts().get(id);
                if (art == null || !plugin.offered(painting, art)) { plugin.lang().send(player, "unknown-motif", "name", entry); continue; }
                Outcome added = change(player, painting, action, key);
                if (added.key() != null) plugin.lang().send(player, added.key(), added.placeholders());
                if ("playlist-full".equals(added.key())) break;
            }
            return;
        }
        Outcome outcome = change(player, painting, action, argument);
        if (outcome.key() != null) plugin.lang().send(player, outcome.key(), outcome.placeholders());
    }

    /**
     * The playlist logic of the command and of the motif menu (1.21.0). {@code motif} names the entry for remove,
     * first and last (null: the painting's current motif, as the command does); add always takes the current motif.
     */
    Outcome change(Player player, Painting painting, String action, String motif) {
        if (!plugin.slideshowEnabled()) return new Outcome(false, "feature-needs", "switch", Feature.SLIDESHOW.path, "name", plugin.lang().plain(player, Feature.SLIDESHOW.label()));
        if (!player.hasPermission("vystormgallery.use") || !player.hasPermission("vystormgallery.slideshow")
                || player.getGameMode() == GameMode.SPECTATOR) return new Outcome(false, "denied");
        if (!painting.isValid() || !plugin.lock().check(player, painting)) return new Outcome(false, null);
        if (!plugin.mayInteract(player, painting)) return new Outcome(false, "denied");
        List<String> motifs = read(painting);
        if (action.equals("list")) {
            if (motifs.isEmpty()) return new Outcome(false, "playlist-empty");
            int pages = (motifs.size() + 8) / 9;
            int page;
            try { page = motif == null ? 1 : Math.clamp(Integer.parseInt(motif), 1, pages); }
            catch (NumberFormatException invalid) { return new Outcome(false, "paint.result-invalid"); }
            var lines = net.kyori.adventure.text.Component.text();
            for (int i = (page - 1) * 9; i < Math.min(page * 9, motifs.size()); i++) {
                String key = motifs.get(i);
                var art = GalleryPlugin.arts().get(NamespacedKey.fromString(key));
                lines.append(net.kyori.adventure.text.Component.text("\n" + (i + 1) + ". ")).append(art == null
                        ? net.kyori.adventure.text.Component.text(Cycle.pretty(key)) : GalleryPlugin.title(art));
            }
            if (page < pages) lines.append(net.kyori.adventure.text.Component.text("\n/vgallery playlist list " + (page + 1)));
            return new Outcome(false, "playlist-list", "count", Integer.toString(motifs.size()), "motifs", lines.build());
        }
        String message;
        Object[] placeholders = {};
        if (action.equals("clear")) { motifs.clear(); message = "playlist-cleared"; }
        else {
            String current = ((org.bukkit.Keyed) painting.getArt()).getKey().toString();
            boolean entry = motif != null && !motif.equals(current); // a menu entry other than the current motif
            String target = entry ? motif : current;
            if (entry) placeholders = new Object[] {"art", Cycle.pretty(target)};
            if (action.equals("add")) {
                if (motifs.contains(target)) return new Outcome(false, "playlist-duplicate");
                if (motifs.size() >= MAX) return new Outcome(false, "playlist-full", "max", Integer.toString(MAX));
                motifs.add(target);
                message = "playlist-added";
                placeholders = new Object[] {};
            } else if (action.equals("first") || action.equals("last")) {
                if (!motifs.remove(target)) return new Outcome(false, entry ? "playlist-entry-missing" : "playlist-missing");
                motifs.add(action.equals("first") ? 0 : motifs.size(), target);
                message = (entry ? "playlist-entry-" : "playlist-") + action;
            } else if (action.equals("remove")) {
                if (!motifs.remove(target)) return new Outcome(false, entry ? "playlist-entry-missing" : "playlist-missing");
                message = entry ? "playlist-entry-removed" : "playlist-removed";
            } else return new Outcome(false, null);
        }
        if (motifs.isEmpty()) painting.getPersistentDataContainer().remove(key);
        else painting.getPersistentDataContainer().set(key, PersistentDataType.STRING, String.join(",", motifs));
        return new Outcome(true, message, placeholders);
    }

    /** Missing, excluded and wrong-sized motifs are skipped without falling back to unrelated motifs. */
    static List<Cycle.Variant> candidates(List<Cycle.Variant> offered, List<String> playlist, Set<String> excluded) {
        if (playlist.isEmpty()) return offered;
        List<Cycle.Variant> result = new ArrayList<>();
        for (String key : playlist) {
            if (excluded.contains(key)) continue;
            offered.stream().filter(v -> v.key().equals(key)).findFirst().ifPresent(result::add);
        }
        return result;
    }
}
