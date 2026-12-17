package at.esoren.vystormgallery.paint;

import Vystorm.vystorm_core.API;
import at.esoren.vystormgallery.GalleryPlugin;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;

/**
 * The chest menus of painting, complete on their own (Spigot, Paper 1.20.6, players without screens): My artworks,
 * one artwork's options, the paint tools with the 244 colours (dyed leather showing the exact colour, its code in
 * the name) and, for staff, the review list. Panels ({@link PaintPanels}) fall back to these.
 * <p>
 * Server thread only (on Folia the viewer's thread).
 */
final class PaintMenus implements Listener {
    static final int COLOURS_PER_PAGE = 35, ARTWORKS_PER_PAGE = 45;
    private static final Material[] TOOL_ICONS = {Material.FEATHER, Material.BRUSH, Material.BRUSH, Material.SPONGE,
            Material.WATER_BUCKET, Material.STRING, Material.ITEM_FRAME, Material.SPYGLASS};

    private final GalleryPlugin plugin;
    private final API core;
    private final PaintFeature paint;
    private final Map<UUID, Artwork> toolsTargets = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Boolean> queues = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Integer> colourPages = java.util.Collections.synchronizedMap(new HashMap<>());

    PaintMenus(GalleryPlugin plugin, API core, PaintFeature paint) { this.plugin = plugin; this.core = core; this.paint = paint; }

    void forget(UUID player) { colourPages.remove(player); queues.remove(player); toolsTargets.remove(player); }

    private boolean allowed(Player p) { return paint.on() && p.isOnline() && p.hasPermission(PaintFeature.PAINT); }

    // ---- openers: the panel where it opens, else the chest ----

    void openMine(Player p) {
        if (!allowed(p)) { paint.lang().send(p, paint.on() ? "denied" : "feature-off"); return; }
        if (paint.panels != null && paint.panels.openMine(p)) return;
        mine(p, 0);
    }

    void openTools(Player p) { openTools(p, paint.painter(p).current); }

    Artwork toolsTarget(Player p) { return toolsTargets.get(p.getUniqueId()); }

    void openTools(Player p, Artwork target) {
        toolsTargets.put(p.getUniqueId(), target);
        if (!allowed(p)) { paint.lang().send(p, paint.on() ? "denied" : "feature-off"); return; }
        if (paint.panels != null && paint.panels.openTools(p)) return;
        tools(p, colourPages.getOrDefault(p.getUniqueId(), -1), false);
    }

    void openReview(Player p) {
        if (!paint.moderator(p)) { paint.lang().send(p, "denied"); return; }
        if (paint.panels != null && paint.panels.openReview(p)) return;
        review(p, 0);
    }

    // ---- My artworks ----

    void mine(Player p, int page) {
        if (!allowed(p)) return;
        List<Artwork> own = paint.store.byArtist(p.getUniqueId());
        int pages = Math.max(1, (own.size() + ARTWORKS_PER_PAGE - 1) / ARTWORKS_PER_PAGE), at = Math.clamp(page, 0, pages - 1);
        boolean unlimited = p.hasPermission(PaintFeature.UNLIMITED);
        Holder h = holder(p, 54, text(p, "paint.menu-mine-title", "count", own.size(), "max", unlimited ? "∞" : Integer.toString(paint.store.perPlayer())));
        for (int i = at * ARTWORKS_PER_PAGE; i < Math.min(own.size(), (at + 1) * ARTWORKS_PER_PAGE); i++) {
            Artwork a = own.get(i);
            h.set(i % ARTWORKS_PER_PAGE, item(Material.FILLED_MAP, Component.text(a.name, TextColor.color(0xFFD700)), state(p, a),
                    text(p, a.copyAllowed ? "paint.menu-copies-on" : "paint.menu-copies-off"), text(p, "paint.menu-open-lore")), who -> detail(who, a.id, false));
        }
        if (own.isEmpty()) h.set(22, item(Material.PAPER, text(p, "paint.menu-none"), text(p, "paint.menu-none-lore")), null);
        if (at > 0) h.set(45, item(Material.ARROW, text(p, "paint.menu-previous")), who -> mine(who, at - 1));
        h.set(47, item(Material.MAP, text(p, "paint.menu-new"), text(p, "paint.menu-new-lore")), who -> { who.closeInventory(); paint.create(who, null); });
        h.set(48, item(Material.FEATHER, text(p, "paint.menu-brush"), text(p, "paint.menu-brush-lore")), who -> { who.closeInventory(); paint.giveBrush(who); });
        h.set(49, item(Material.BRUSH, text(p, "paint.menu-tools"), text(p, "paint.menu-tools-lore")), who -> tools(who, colourPages.getOrDefault(who.getUniqueId(), -1), false, viewer -> mine(viewer, at)));
        if (paint.moderator(p)) h.set(51, item(Material.SPYGLASS, text(p, "paint.menu-review"), text(p, "paint.menu-review-lore")), who -> review(who, 0));
        if (at + 1 < pages) h.set(53, item(Material.ARROW, text(p, "paint.menu-next")), who -> mine(who, at + 1));
        p.openInventory(h.inventory);
    }

    private Component state(Player p, Artwork a) {
        String key = a.hidden ? "paint.state-hidden" : a.locked ? "paint.state-locked" : paint.approval() && !a.approved ? "paint.state-pending" : "paint.state-visible";
        return text(p, key);
    }

    void detail(Player p, UUID id, boolean confirmDelete) {
        Artwork a = paint.store.get(id);
        if (!allowed(p) || a == null || !a.artist.equals(p.getUniqueId())) { mine(p, 0); return; }
        Holder h = holder(p, 27, Component.text(a.name));
        h.set(4, item(Material.FILLED_MAP, Component.text(a.name, TextColor.color(0xFFD700)), state(p, a),
                text(p, "paint.menu-id", "id", a.shortId())), null);
        h.set(10, item(Material.MAP, text(p, "paint.menu-copy"), text(p, "paint.menu-copy-lore")), who -> { who.closeInventory(); paint.copy(who, paint.store.get(id)); });
        h.set(11, item(Material.NAME_TAG, text(p, "paint.menu-rename")), who -> prompt(who, "paint.rename-prompt", a.name, name -> {
            paint.result(who, paint.rename(who, paint.store.get(id), name)); detail(who, id, false); }));
        h.set(12, item(a.copyAllowed ? Material.LIME_DYE : Material.GRAY_DYE, text(p, a.copyAllowed ? "paint.menu-copies-on" : "paint.menu-copies-off"),
                text(p, "paint.menu-copies-lore")), who -> { paint.result(who, paint.copies(who, paint.store.get(id), !a.copyAllowed)); detail(who, id, false); });
        if (paint.approval() && !a.approved && !a.submitted) h.set(15, item(Material.PAPER, text(p, "paint.submit")),
                who -> { paint.result(who, paint.submit(who, a)); detail(who, id, false); });
        h.set(13, item(Material.BRUSH, text(p, "paint.menu-tools"), text(p, "paint.menu-tools-lore")), who -> tools(who, colourPages.getOrDefault(who.getUniqueId(), -1), false, a, viewer -> detail(viewer, id, false)));
        if (paint.screen != null && paint.screenEditor() && PaintScreen.clientDrawsScreenMaps(p)) h.set(14, item(Material.ENDER_EYE, text(p, "paint.menu-screen"), text(p, "paint.menu-screen-lore")),
                who -> { who.closeInventory(); if (!paint.openScreen(who, paint.store.get(id))) paint.lang().send(who, "paint.screen-unavailable"); });
        else h.set(14, item(Material.ITEM_FRAME, text(p, "paint.screen-unavailable")), null);
        h.set(16, confirmDelete ? item(Material.TNT, text(p, "paint.menu-delete-confirm"), text(p, "paint.menu-delete-confirm-lore"))
                        : item(Material.BARRIER, text(p, "paint.menu-delete"), text(p, "paint.menu-delete-lore")),
                who -> {
                    if (!confirmDelete) { detail(who, id, true); return; }
                    paint.result(who, paint.deleteOwn(who, paint.store.get(id)));
                    mine(who, 0);
                });
        h.set(22, item(Material.ARROW, text(p, "paint.menu-back")), who -> mine(who, 0));
        p.openInventory(h.inventory);
    }

    // ---- tools and colours ----

    /** {@code page} -1: the page with the current colour. */
    void tools(Player p, int page, boolean confirmClear) {
        tools(p, page, confirmClear, toolsTarget(p), who -> mine(who, 0));
    }
    private void tools(Player p, int page, boolean confirmClear, Consumer<Player> back) {
        tools(p, page, confirmClear, paint.painter(p).current, back);
    }
    private void tools(Player p, int page, boolean confirmClear, Artwork target, Consumer<Player> back) {
        if (!allowed(p)) return;
        PaintFeature.Painter painter = paint.painter(p);
        PaintBrush brush = painter.brush;
        List<Byte> colours = paint.store.palette().hueOrder();
        int pages = (colours.size() + COLOURS_PER_PAGE - 1) / COLOURS_PER_PAGE;
        int at = page < 0 ? Math.max(0, colours.indexOf(brush.colour())) / COLOURS_PER_PAGE : Math.clamp(page, 0, pages - 1);
        colourPages.put(p.getUniqueId(), at);
        Holder h = holder(p, 54, text(p, "paint.menu-tools-title", "page", at + 1, "pages", pages));
        PaintTool[] tools = PaintTool.values();
        for (int i = 0; i < tools.length; i++) {
            PaintTool tool = tools[i];
            ItemStack icon = item(TOOL_ICONS[i], text(p, tool == brush.tool() ? "paint.menu-tool-current" : "paint.menu-tool", "tool", plain(p, tool.key())),
                    text(p, tool.key() + "-desc"));
            if (tool.size > 1) icon.setAmount(tool.size);
            h.set(i, icon, who -> { paint.tool(who, tool); tools(who, at, false, target, back); });
        }
        h.set(8, item(brush.mirror() ? Material.LIGHT_BLUE_STAINED_GLASS_PANE : Material.GLASS_PANE,
                text(p, brush.mirror() ? "paint.menu-mirror-on" : "paint.menu-mirror-off"), text(p, "paint.menu-mirror-lore")),
                who -> { paint.mirror(who, !paint.painter(who).brush.mirror()); tools(who, at, false, target, back); });
        for (int i = at * COLOURS_PER_PAGE, slot = 9; i < Math.min(colours.size(), (at + 1) * COLOURS_PER_PAGE); i++, slot++) {
            byte colour = colours.get(i);
            h.set(slot, swatch(p, colour, colour == brush.colour()), who -> { paint.colour(who, colour); tools(who, at, false, target, back); });
        }
        h.set(44, item(Material.BOOK, text(p, "paint.menu-back")), back);
        if (at > 0) h.set(45, item(Material.ARROW, text(p, "paint.menu-previous")), who -> tools(who, at - 1, false, back));
        List<Byte> recent = brush.recent();
        for (int i = 0; i < Math.min(4, recent.size()); i++) {
            byte colour = recent.get(i);
            h.set(46 + i, swatch(p, colour, colour == brush.colour()), who -> { paint.colour(who, colour); tools(who, at, false, target, back); });
        }
        h.set(50, item(Material.RECOVERY_COMPASS, text(p, "paint.menu-undo"), text(p, "paint.menu-undo-lore")), who -> { paint.undo(who, target, true); tools(who, at, false, target, back); });
        h.set(51, item(Material.COMPASS, text(p, "paint.menu-redo"), text(p, "paint.menu-redo-lore")), who -> { paint.undo(who, target, false); tools(who, at, false, target, back); });
        h.set(52, confirmClear ? item(Material.TNT, text(p, "paint.menu-clear-confirm").append(Component.text(" · " + (target == null ? "—" : target.name))), text(p, "paint.menu-clear-confirm-lore"))
                        : item(Material.BUCKET, text(p, "paint.menu-clear"), text(p, "paint.menu-clear-lore")),
                who -> { if (confirmClear) { paint.clear(who, target); tools(who, at, false, target, back); } else tools(who, at, true, target, back); });
        if (at + 1 < pages) h.set(53, item(Material.ARROW, text(p, "paint.menu-next")), who -> tools(who, at + 1, false, back));
        p.openInventory(h.inventory);
    }

    /** A colour as dyed leather: the item shows the exact colour, the name carries it and its code. */
    ItemStack swatch(Player p, byte colour, boolean current) {
        int rgb = paint.store.palette().rgb(colour);
        ItemStack item = new ItemStack(Material.LEATHER_HORSE_ARMOR);
        var platform = core.compat().platform();
        platform.editMeta(item, meta -> {
            if (meta instanceof LeatherArmorMeta leather) leather.setColor(Color.fromRGB(rgb));
            meta.addItemFlags(ItemFlag.HIDE_DYE, ItemFlag.HIDE_ATTRIBUTES);
            platform.displayName(meta, Component.text("██ " + paint.store.palette().hex(colour), TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false));
            platform.lore(meta, List.of(PaintItems.plain(text(p, current ? "paint.menu-colour-current" : "paint.menu-colour"))));
        });
        return item;
    }

    // ---- staff ----

    void review(Player p, int page) {
        if (!paint.moderator(p)) return;
        Boolean queue = queues.get(p.getUniqueId());
        List<Artwork> list = queue == null ? paint.store.review() : paint.store.queue(queue);
        int pages = Math.max(1, (list.size() + ARTWORKS_PER_PAGE - 1) / ARTWORKS_PER_PAGE), at = Math.clamp(page, 0, pages - 1);
        Holder h = holder(p, 54, text(p, "paint.menu-review-title", "count", list.size()));
        for (int i = at * ARTWORKS_PER_PAGE; i < Math.min(list.size(), (at + 1) * ARTWORKS_PER_PAGE); i++) {
            Artwork a = list.get(i);
            h.set(i % ARTWORKS_PER_PAGE, item(a.reports.isEmpty() ? Material.FILLED_MAP : Material.RED_BANNER, Component.text(a.name, TextColor.color(0xFFD700)),
                    text(p, "paint.menu-by", "artist", a.artistName), text(p, "paint.menu-reports", "count", a.reports.size()), state(p, a),
                    text(p, "paint.menu-moderate-lore")), who -> reviewDetail(who, a.id, false));
        }
        if (paint.approval()) h.set(46, item(Material.LIME_DYE, text(p, "paint.state-pending")), who -> queue(who, true));
        h.set(47, item(Material.RED_BANNER, text(p, "paint.label-reports")), who -> queue(who, false));
        h.set(48, item(Material.FILLED_MAP, text(p, "paint.menu-review")), who -> { queues.remove(who.getUniqueId()); review(who, 0); });
        if (list.isEmpty()) h.set(22, item(Material.PAPER, text(p, "paint.menu-review-empty")), null);
        if (at > 0) h.set(45, item(Material.ARROW, text(p, "paint.menu-previous")), who -> review(who, at - 1));
        h.set(49, item(Material.ARROW, text(p, "paint.menu-back")), who -> mine(who, 0));
        if (at + 1 < pages) h.set(53, item(Material.ARROW, text(p, "paint.menu-next")), who -> review(who, at + 1));
        p.openInventory(h.inventory);
    }

    void queue(Player p, boolean approvals) {
        queues.put(p.getUniqueId(), approvals);
        review(p, 0);
    }

    void reviewDetail(Player p, UUID id, boolean confirmDelete) {
        reviewDetail(p, id, confirmDelete, 0);
    }

    private void reviewDetail(Player p, UUID id, boolean confirmDelete, int reportPage) {
        Artwork a = paint.store.get(id);
        if (!paint.moderator(p) || a == null) { review(p, 0); return; }
        Holder h = holder(p, 27, Component.text(a.name));
        List<Component> lore = new ArrayList<>(List.of(text(p, "paint.menu-by", "artist", a.artistName), text(p, "paint.menu-id", "id", a.shortId()), state(p, a),
                text(p, "paint.menu-reports", "count", a.reports.size())));
        List<Artwork.Report> reports = List.copyOf(a.reports.values());
        int page = Math.clamp(reportPage, 0, Math.max(0, (reports.size() - 1) / 5));
        if (page > 0) h.set(18, item(Material.ARROW, text(p, "paint.menu-previous")), who -> reviewDetail(who, id, false, page - 1));
        if ((page + 1) * 5 < reports.size()) h.set(26, item(Material.ARROW, text(p, "paint.menu-next")), who -> reviewDetail(who, id, false, page + 1));
        int reportSlot = 0;
        for (Artwork.Report r : reports.subList(page * 5, Math.min(reports.size(), (page + 1) * 5))) {
            Component reason = text(p, "paint.menu-report-line", "reporter", r.reporterName(), "reason", r.reason().isEmpty() ? "-" : r.reason());
            lore.add(reason);
            if (reportSlot == 4) reportSlot++;
            h.set(reportSlot++, item(Material.PAPER, reason, text(p, "paint.menu-preview")), who -> { who.closeInventory(); paint.preview(who, a, r.reporter()); });
        }
        h.set(4, item(Material.FILLED_MAP, Component.text(a.name, TextColor.color(0xFFD700)), lore.toArray(Component[]::new)), null);
        h.set(9, item(Material.SPYGLASS, text(p, "paint.menu-preview"), text(p, "paint.menu-preview-lore")), who -> { who.closeInventory(); paint.preview(who, paint.store.get(id)); });
        h.set(10, item(a.hidden ? Material.ENDER_EYE : Material.ENDER_PEARL, text(p, a.hidden ? "paint.menu-show" : "paint.menu-hide")),
                who -> moderate(who, id, a.hidden ? PaintFeature.Moderation.SHOW : PaintFeature.Moderation.HIDE));
        h.set(11, item(a.locked ? Material.TRIPWIRE_HOOK : Material.IRON_BARS, text(p, a.locked ? "paint.menu-unlock" : "paint.menu-lock"), text(p, "paint.menu-lock-lore")),
                who -> moderate(who, id, a.locked ? PaintFeature.Moderation.UNLOCK : PaintFeature.Moderation.LOCK));
        if (paint.approval() && !a.approved && a.submitted) h.set(12, item(Material.LIME_DYE, text(p, "paint.menu-approve")), who -> moderate(who, id, PaintFeature.Moderation.APPROVE));
        if (!a.reports.isEmpty()) h.set(13, item(Material.MILK_BUCKET, text(p, "paint.menu-dismiss"), text(p, "paint.menu-dismiss-lore")), who -> core.dialogs().confirm(plugin.owner, who, paint.lang().ref("paint.menu-dismiss"), paint.lang().plain(who, "paint.menu-reports", "count", reports.size()),
                () -> { if (reports.equals(List.copyOf(a.reports.values()))) moderate(who, id, PaintFeature.Moderation.DISMISS); else reviewDetail(who, id, false); },
                () -> reviewDetail(who, id, false), viewer -> viewer.isOnline() && paint.moderator(viewer)));
        boolean banned = paint.store.ban(a.artist) != null;
        h.set(15, item(banned ? Material.LEVER : Material.REDSTONE_TORCH, text(p, banned ? "paint.menu-unban" : "paint.menu-ban", "artist", a.artistName), text(p, "paint.menu-ban-lore")),
                who -> {
                    if (banned) { paint.result(who, paint.unban(who, a.artist, a.artistName)); reviewDetail(who, id, false); return; }
                    prompt(who, "paint.ban-prompt", "", reason -> { paint.result(who, paint.ban(who, a.artist, a.artistName, reason)); reviewDetail(who, id, false); });
                });
        h.set(16, confirmDelete ? item(Material.TNT, text(p, "paint.menu-delete-confirm"), text(p, "paint.menu-delete-confirm-lore"))
                        : item(Material.BARRIER, text(p, "paint.menu-delete"), text(p, "paint.menu-delete-staff-lore")),
                who -> {
                    if (!confirmDelete) { reviewDetail(who, id, true); return; }
                    paint.result(who, paint.moderate(who, paint.store.get(id), PaintFeature.Moderation.DELETE));
                    review(who, 0);
                });
        Boolean queue = queues.get(p.getUniqueId());
        if (queue != null) h.set(24, item(Material.ARROW, text(p, "paint.menu-next")), who -> {
            List<Artwork> cases = paint.store.queue(queue);
            if (cases.isEmpty()) { review(who, 0); return; }
            int next = (cases.indexOf(a) + 1) % cases.size();
            reviewDetail(who, cases.get(next).id, false);
        });
        h.set(22, item(Material.ARROW, text(p, "paint.menu-back")), who -> review(who, 0));
        p.openInventory(h.inventory);
    }

    private void moderate(Player who, UUID id, PaintFeature.Moderation action) {
        paint.result(who, paint.moderate(who, paint.store.get(id), action));
        reviewDetail(who, id, false);
    }

    // ---- helpers ----

    void prompt(Player p, String key, String value, Consumer<String> callback) {
        p.closeInventory();
        core.dialogs().prompt(plugin.owner, p, paint.lang().ref("paint.menu-mine"), paint.lang().ref(key), value,
                text -> { if (p.isOnline() && paint.on()) callback.accept(text); }, () -> {}, who -> who.isOnline() && paint.on());
    }

    private Component text(Player p, String key, Object... args) { return PaintItems.plain(paint.lang().component(p, key, args)); }
    private String plain(Player p, String key) { return paint.lang().plain(p, key); }

    private ItemStack item(Material type, Component name, Component... lore) {
        var platform = core.compat().platform();
        ItemStack item = new ItemStack(type);
        platform.editMeta(item, meta -> {
            platform.displayName(meta, name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            List<Component> lines = new ArrayList<>();
            for (Component line : lore) lines.add(PaintItems.plain(line));
            platform.lore(meta, lines);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        });
        return item;
    }

    private Holder holder(Player p, int size, Component title) {
        Holder h = new Holder(p.getUniqueId());
        h.inventory = core.compat().platform().createInventory(h, size, title);
        return h;
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        Inventory top = core.compat().inventory().top(event.getView());
        if (top == null || !(top.getHolder() instanceof Holder h)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p) || !h.viewer.equals(p.getUniqueId()) || event.getClickedInventory() != h.inventory) return;
        Consumer<Player> action = h.actions.get(event.getSlot());
        if (action == null) return;
        // never change inventories inside the click event: one tick later, and only while this menu is still open
        plugin.tasks().entityLater(p, 1L, () -> {
            if (!p.isOnline() || core.compat().inventory().top(p.getOpenInventory()) != h.inventory) return;
            action.accept(p);
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) { Inventory top = core.compat().inventory().top(event.getView()); if (top != null && top.getHolder() instanceof Holder) event.setCancelled(true); }

    static final class Holder implements InventoryHolder {
        final UUID viewer;
        final Map<Integer, Consumer<Player>> actions = new HashMap<>();
        Inventory inventory;
        Holder(UUID viewer) { this.viewer = viewer; }
        void set(int slot, ItemStack icon, Consumer<Player> action) { inventory.setItem(slot, icon); if (action != null) actions.put(slot, action); }
        @Override public Inventory getInventory() { return inventory; }
    }
}
