package at.esoren.vystormgallery;

import Vystorm.vystorm_core.compat.CompatInterface;
import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Art;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * Chest form of the motif menu's Playlist tab (1.21.0), opened by the playlist button of the motif chest: one item per
 * entry in playlist order (left-click: move first, right-click: move last, shift-click: remove), and in the bottom row
 * back, "Add this motif" and "Clear list", which asks once more before it clears. Every click runs the playlist code
 * of {@code /vgallery playlist}.
 */
final class PlaylistMenu implements InventoryHolder {
    static final int PER_PAGE = 45;
    /** Offsets in the bottom row. */
    static final int PREVIOUS = 0, BACK = 1, ADD = 3, CLEAR = 5, CANCEL = 6, NEXT = 8;

    private final UUID painting;
    private final int page, pages, bottom;
    private final boolean confirming;
    private final List<String> keys = new ArrayList<>();
    private final Map<Integer, String> buttons = new HashMap<>();
    private Inventory inventory;

    private PlaylistMenu(UUID painting, int page, int pages, int bottom, boolean confirming) {
        this.painting = painting; this.page = page; this.pages = pages; this.bottom = bottom; this.confirming = confirming;
    }

    @Override
    public Inventory getInventory() { return inventory; }

    static int pages(int entries) { return Math.max(1, (entries + PER_PAGE - 1) / PER_PAGE); }

    /** Chest size: the entry rows of this page plus the bottom row. */
    static int size(int entriesOnPage) { return Math.clamp((entriesOnPage + 8) / 9 * 9 + 9, 18, 54); }

    static Inventory build(PlatformCompatInterface platform, Lang lang, Player player, UUID painting, List<String> entries, String current,
                           Registry<Art> registry, int requestedPage, boolean confirmClear) {
        int pages = pages(entries.size()), page = Math.clamp(requestedPage, 0, pages - 1);
        int from = page * PER_PAGE, to = Math.min(entries.size(), from + PER_PAGE);
        int size = size(to - from), bottom = size - 9;
        PlaylistMenu holder = new PlaylistMenu(painting, page, pages, bottom, confirmClear && !entries.isEmpty());
        Inventory inventory = platform.createInventory(holder, size, lang.component(player, "menu-playlist-title",
                "count", Integer.toString(entries.size()), "max", Integer.toString(SlideshowPlaylist.MAX)));
        holder.inventory = inventory;
        for (int i = from; i < to; i++) {
            String key = entries.get(i);
            NamespacedKey parsed = NamespacedKey.fromString(key);
            Art art = parsed == null ? null : registry.get(parsed);
            ItemStack item = new ItemStack(Material.PAINTING);
            if (art != null) try { PaintingCompat.access().preview(item, art); } catch (RuntimeException | LinkageError older) { }
            boolean isCurrent = key.equals(current);
            Component name = art == null ? Component.text(Cycle.pretty(key)) : GalleryPlugin.title(art);
            int position = i + 1;
            platform.editMeta(item, meta -> {
                platform.displayName(meta, lang.component(player, "menu-playlist-entry", "number", Integer.toString(position), "art", name).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
                List<Component> lore = new ArrayList<>();
                if (isCurrent) lore.add(plain(lang.component(player, "menu-playlist-current")));
                lore.add(plain(lang.component(player, "menu-playlist-entry-lore")));
                platform.lore(meta, lore);
                if (isCurrent) meta.setEnchantmentGlintOverride(true);
            });
            inventory.setItem(holder.keys.size(), item);
            holder.keys.add(key);
        }
        if (page > 0) holder.put(bottom + PREVIOUS, "previous", arrow(platform, lang, player, "menu-previous", page, pages));
        if (page < pages - 1) holder.put(bottom + NEXT, "next", arrow(platform, lang, player, "menu-next", page + 2, pages));
        holder.put(bottom + BACK, "back", MotifMenu.button(platform, lang, player, Material.BOOK, "menu-playlist-back", "menu-playlist-back-lore"));
        boolean listed = entries.contains(current);
        holder.put(bottom + ADD, "add", MotifMenu.button(platform, lang, player, listed ? Material.GRAY_DYE : Material.LIME_DYE, "menu-playlist-add",
                listed ? "playlist-duplicate" : "menu-playlist-add-lore"));
        if (!entries.isEmpty()) {
            if (holder.confirming) {
                holder.put(bottom + CLEAR, "clear", MotifMenu.button(platform, lang, player, Material.TNT, "menu-playlist-clear-confirm", "menu-playlist-clear-confirm-lore"));
                holder.put(bottom + CANCEL, "cancel", MotifMenu.button(platform, lang, player, Material.LIME_DYE, "menu-playlist-keep", "menu-playlist-keep-lore"));
            } else holder.put(bottom + CLEAR, "ask-clear", MotifMenu.button(platform, lang, player, Material.BARRIER, "menu-playlist-clear", "menu-playlist-clear-lore"));
        }
        return inventory;
    }

    private void put(int slot, String id, ItemStack item) { inventory.setItem(slot, item); buttons.put(slot, id); }

    private static Component plain(Component line) { return line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE); }

    private static ItemStack arrow(PlatformCompatInterface platform, Lang lang, Player player, String key, int target, int pages) {
        ItemStack item = new ItemStack(Material.ARROW);
        platform.editMeta(item, meta -> platform.displayName(meta, plain(lang.component(player, key, "page", Integer.toString(target), "pages", Integer.toString(pages)))));
        return item;
    }

    /** The button or entry action for a click: {@code {action, motif}}, or null for an empty slot. */
    String[] action(int slot, boolean shift, boolean right) {
        String button = buttons.get(slot);
        if (button != null) return new String[] {button, null};
        if (slot < 0 || slot >= keys.size()) return null;
        return new String[] {shift ? "remove" : right ? "last" : "first", keys.get(slot)};
    }

    UUID painting() { return painting; }
    int page() { return page; }
    int pageCount() { return pages; }

    static final class Clicks implements Listener {
        private final GalleryPlugin plugin;
        private final CompatInterface compat;

        Clicks(GalleryPlugin plugin, CompatInterface compat) { this.plugin = plugin; this.compat = compat; }

        @EventHandler
        public void onClick(InventoryClickEvent event) {
            if (!(compat.inventory().top(event.getView()).getHolder() instanceof PlaylistMenu menu)) return;
            event.setCancelled(true);
            if (event.getClickedInventory() != compat.inventory().top(event.getView()) || !(event.getWhoClicked() instanceof Player player)) return;
            String[] action = menu.action(event.getSlot(), event.isShiftClick(), event.isRightClick());
            if (action == null) return;
            Inventory clicked = event.getClickedInventory();
            // Never change inventories inside the click event: act one tick later, and only if the menu is still open.
            plugin.tasks().later(1L, () -> {
                if (!player.isOnline() || compat.inventory().top(player.getOpenInventory()) != clicked) return;
                plugin.playlistClick(player, menu.painting(), action[0], action[1], menu.page());
            });
        }

        @EventHandler
        public void onDrag(InventoryDragEvent event) {
            if (compat.inventory().top(event.getView()).getHolder() instanceof PlaylistMenu) event.setCancelled(true);
        }
    }
}
