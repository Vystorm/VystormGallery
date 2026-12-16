package at.esoren.vystormgallery;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import Vystorm.vystorm_core.API;

/** Keeps each viewer's search across page turns and both renderers, until cleared or disconnected. */
final class BrowserFilter {
    private final Map<UUID, String> queries = java.util.Collections.synchronizedMap(new HashMap<>());

    void forget(UUID viewer) { queries.remove(viewer); }
    boolean active(Player p) { return queries.containsKey(p.getUniqueId()); }
    String label(Player p) { return active(p) ? "qol.clear-filter" : "qol.filter"; }
    boolean matches(Player p, String name) {
        return name.toLowerCase(Locale.ROOT).contains(queries.getOrDefault(p.getUniqueId(), ""));
    }

    void change(GalleryPlugin plugin, API core, Player p, Predicate<Player> allowed, Runnable reopen) {
        if (!allowed.test(p)) return;
        UUID viewer = p.getUniqueId();
        if (queries.remove(viewer) != null) { reopen.run(); return; }
        p.closeInventory();
        core.dialogs().prompt(plugin.owner, p, plugin.lang().ref("qol.filter"), plugin.lang().ref("qol.filter-prompt"), "", text -> {
            if (!allowed.test(p)) return;
            if (!text.isBlank()) queries.put(viewer, text.strip().toLowerCase(Locale.ROOT));
            reopen.run();
        }, () -> { if (allowed.test(p)) reopen.run(); }, allowed);
    }
}
