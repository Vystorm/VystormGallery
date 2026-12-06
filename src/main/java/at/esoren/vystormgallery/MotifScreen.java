package at.esoren.vystormgallery;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.pack.AssetRequirement;
import Vystorm.vystorm_core.screen.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Art;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

final class MotifScreen {
    private static final String MODULE = "vystormgallery_motifs";
    private static final int PAGE_SIZE = 8;
    private static final String GLYPH = "\uE000";

    // A bitmap font can reference the player's existing painting texture, including pack overrides.
    static void register(API core, Plugin owner, Iterable<Art> registry) {
        Map<String, byte[]> fonts = new TreeMap<>();
        for (Art art : registry) {
            var key = ((org.bukkit.Keyed) art).getKey();
            String asset = PaintingCompat.access().asset(art).replace(":", ":painting/");
            String font = """
                    {"providers":[{"type":"bitmap","file":"%s.png","ascent":8,"height":8,"chars":["%s"]}]}
                    """.formatted(asset, GLYPH);
            fonts.put("assets/vystormgallery/font/" + key.getNamespace() + "/" + key.getKey() + ".json", font.getBytes(StandardCharsets.UTF_8));
        }
        try {
            core.ressource().packs().register(owner, MODULE, List.of("vystormgallery"), fonts, 0);
        } catch (LinkageError older) { /* Older Core versions use the chest picker. */ }
    }

    private final GalleryPlugin plugin;
    private final Player player;
    private final UUID painting;
    private final List<Cycle.Variant> motifs;
    private int page;

    private MotifScreen(GalleryPlugin plugin, Player player, UUID painting, List<Cycle.Variant> motifs) {
        this.plugin = plugin;
        this.player = player;
        this.painting = painting;
        this.motifs = List.copyOf(motifs);
    }

    static void open(GalleryPlugin plugin, API core, Player player, Painting painting, List<Cycle.Variant> motifs) {
        Runnable chest = () -> plugin.changeChest(player, painting, motifs, 0);
        try {
            if (core.ressource().packs().hasRequiredAssets(player, AssetRequirement.of("vystorm_screens", MODULE))) {
                var picker = new MotifScreen(plugin, player, painting.getUniqueId(), motifs);
                var screens = core.gui().screens().of(plugin.owner);
                var result = screens.open(player, ScreenSpec.builder("vystormgallery:change", picker.layout())
                        .mode(ScreenSpec.Mode.PINNED).backdrop(ScreenSpec.Backdrop.DIM)
                        .onInput(picker::input).fallback(p -> chest.run()).build());
                if (result.opened() && result.mode() != ScreenSpec.Mode.PINNED) {
                    screens.close(player);
                    chest.run();
                }
                return;
            }
        } catch (LinkageError older) { /* Fall back when running against an older Core. */ }
        chest.run();
    }

    private ScreenLayout layout() {
        var widgets = new ArrayList<ScreenWidget>();
        int pages = Math.max(1, Math.ceilDiv(motifs.size(), PAGE_SIZE));
        widgets.add(ScreenWidget.label("title", .02, .02, 1.4, .08,
                plugin.lang().component(player, "menu-title", "count", motifs.size())));
        for (int i = page * PAGE_SIZE; i < Math.min(motifs.size(), (page + 1) * PAGE_SIZE); i++) {
            var motif = motifs.get(i);
            int slot = i % PAGE_SIZE;
            double x = .02 + (slot % 4) * .36, y = .13 + (slot / 4) * .31;
            Component preview = Component.text(GLYPH).font(Key.key("vystormgallery", motif.key().replace(':', '/')));
            widgets.add(ScreenWidget.button("tile-" + i, x, y, .34, .21, preview)
                    .withTextHeight(Math.min(.16, .28 * motif.height() / motif.width())));
            Art art = GalleryPlugin.arts().get(org.bukkit.NamespacedKey.fromString(motif.key()));
            widgets.add(ScreenWidget.button("name-" + i, x, y + .21, .34, .08,
                    art == null ? Cycle.pretty(motif.key()) : GalleryPlugin.title(art)));
        }
        if (page > 0) widgets.add(ScreenWidget.button("previous", .02, .77, .35, .08,
                plugin.lang().component(player, "menu-previous", "page", page, "pages", pages)));
        if (page + 1 < pages) widgets.add(ScreenWidget.button("next", 1.09, .77, .35, .08,
                plugin.lang().component(player, "menu-next", "page", page + 2, "pages", pages)));
        return new ScreenLayout(1.46, .88, widgets);
    }

    private void input(ScreenSession session, ScreenInput input) {
        if (!(input instanceof ScreenInput.Click click) || click.widgetId() == null) return;
        String id = click.widgetId();
        if (id.equals("previous") && page > 0) page--;
        else if (id.equals("next") && (page + 1) * PAGE_SIZE < motifs.size()) page++;
        else {
            for (int i = page * PAGE_SIZE; i < Math.min(motifs.size(), (page + 1) * PAGE_SIZE); i++) {
                if (id.equals("tile-" + i) || id.equals("name-" + i)) {
                    session.close();
                    plugin.choose(player, painting, motifs.get(i).key());
                    return;
                }
            }
            return;
        }
        session.setLayout(layout());
    }
}
