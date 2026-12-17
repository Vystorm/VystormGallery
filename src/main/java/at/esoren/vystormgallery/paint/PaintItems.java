package at.esoren.vystormgallery.paint;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * The items of painting: the paintbrush (a marked feather, no use of its own, so a held right button keeps repeating)
 * and the canvas (a filled map bound to an artwork). An artwork map is recognised by its map id, the mark only labels it.
 * <p>
 * Server thread only.
 */
final class PaintItems {
    private final PlatformCompatInterface platform;
    private final Lang lang;
    private final NamespacedKey brushKey, artworkKey;

    PaintItems(Plugin plugin, PlatformCompatInterface platform, Lang lang) {
        this.platform = platform; this.lang = lang;
        brushKey = new NamespacedKey(plugin, "paintbrush");
        artworkKey = new NamespacedKey(plugin, "artwork");
    }

    ItemStack brush(Player player) {
        ItemStack item = new ItemStack(Material.FEATHER);
        platform.editMeta(item, meta -> {
            platform.displayName(meta, plain(lang.component(player, "paint.brush-name")));
            List<Component> lore = new ArrayList<>();
            for (String key : List.of("paint.brush-lore-hold", "paint.brush-lore-left", "paint.brush-lore-menu", "paint.brush-lore-scroll"))
                lore.add(plain(lang.component(player, key)));
            platform.lore(meta, lore);
            meta.getPersistentDataContainer().set(brushKey, PersistentDataType.BYTE, (byte) 1);
        });
        return item;
    }

    void gesture(Player player, ItemStack item, PaintTool tool) {
        if (!isBrush(item)) return;
        Component line = plain(lang.component(player, tool.key()).append(Component.text(" · ")).append(lang.component(player, tool.key() + "-desc")));
        platform.editMeta(item, meta -> {
            List<Component> old = platform.lore(meta);
            List<Component> lore = old == null ? new ArrayList<>() : new ArrayList<>(old);
            if (lore.isEmpty()) lore.add(line); else lore.set(0, line);
            platform.lore(meta, lore);
        });
    }

    boolean isBrush(ItemStack item) {
        return item != null && item.getType() == Material.FEATHER && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(brushKey, PersistentDataType.BYTE);
    }

    ItemStack canvas(Player player, Artwork artwork, MapView view) {
        ItemStack item = new ItemStack(Material.FILLED_MAP);
        platform.editMeta(item, meta -> {
            if (meta instanceof MapMeta map) map.setMapView(view);
            platform.displayName(meta, plain(lang.component(player, "paint.canvas-name", "name", artwork.name)));
            platform.lore(meta, List.of(plain(lang.component(player, "paint.canvas-lore", "artist", artwork.artistName)),
                    plain(lang.component(player, "paint.canvas-lore-hang"))));
            meta.getPersistentDataContainer().set(artworkKey, PersistentDataType.STRING, artwork.id.toString());
        });
        return item;
    }

    ItemStack preview(Player player, MapView view) {
        ItemStack item = new ItemStack(Material.FILLED_MAP);
        platform.editMeta(item, meta -> {
            if (meta instanceof MapMeta map) map.setMapView(view);
            platform.displayName(meta, plain(lang.component(player, "paint.preview-name")));
            platform.lore(meta, List.of(plain(lang.component(player, "paint.preview-lore"))));
        });
        return item;
    }

    /** The map id of a filled map item, -1 for anything else. */
    @SuppressWarnings("deprecation")
    static int mapId(ItemStack item) {
        if (item == null || item.getType() != Material.FILLED_MAP || !item.hasItemMeta() || !(item.getItemMeta() instanceof MapMeta meta)) return -1;
        return meta.hasMapId() ? meta.getMapId() : -1;
    }

    static Component plain(Component text) { return text.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE); }
}
