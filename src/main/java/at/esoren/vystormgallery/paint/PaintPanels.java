package at.esoren.vystormgallery.paint;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core.panel.*;
import at.esoren.vystormgallery.GalleryPlugin;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Core panels of painting (Vystorm Screens and the client mod): My artworks, the paint tools with all 244 colours as
 * exactly coloured swatches, and the staff review list. Each falls back to its chest in {@link PaintMenus}. Every
 * handler checks ownership and rights again at the time of the click.
 * <p>
 * Server thread only (on Folia the viewer's thread).
 */
final class PaintPanels {
    static final String MINE = "artworks", TOOLS = "paint", REVIEW = "artwork-review";

    private final GalleryPlugin plugin;
    private final API core;
    private final PaintFeature paint;
    private final Panels panels;
    private final Map<UUID, String> selected = java.util.Collections.synchronizedMap(new HashMap<>()), reviewed = java.util.Collections.synchronizedMap(new HashMap<>());

    private PaintPanels(GalleryPlugin plugin, API core, PaintFeature paint) {
        this.plugin = plugin; this.core = core; this.paint = paint;
        panels = core.gui().panels().of(plugin.owner);
    }

    static PaintPanels register(GalleryPlugin plugin, API core, PaintFeature paint) {
        PaintPanels integration = new PaintPanels(plugin, core, paint);
        integration.register();
        return integration;
    }

    private void register() {
        panels.register(MINE, PanelSpec.builder(paint.lang().ref("paint.menu-mine"))
                .access(this::allowed).render(this::mine)
                .menu(MenuCategory.COMMUNITY, Material.FILLED_MAP, paint.lang().ref("paint.menu-description"))
                .fallback(p -> paint.menus.mine(p, 0)).build());
        panels.register(TOOLS, PanelSpec.builder(paint.lang().ref("paint.menu-tools"))
                .access(this::allowed).render(this::tools)
                .fallback(p -> paint.menus.tools(p, -1, false)).build());
        panels.register(REVIEW, PanelSpec.builder(paint.lang().ref("paint.menu-review"))
                .access(p -> paint.on() && paint.moderator(p)).render(this::review)
                .fallback(p -> paint.menus.review(p, 0)).build());
    }

    private boolean allowed(Player p) { return plugin.owner.isEnabled() && paint.on() && p.isOnline() && p.hasPermission(PaintFeature.PAINT); }

    boolean openMine(Player p) { return open(p, MINE); }
    boolean openTools(Player p) { return open(p, TOOLS); }
    boolean openReview(Player p) { return open(p, REVIEW); }

    private boolean open(Player p, String name) {
        try { return panels.open(p, name) != PanelOpenResult.NONE; }
        catch (RuntimeException failure) { plugin.owner.getLogger().fine("Panel unavailable; opening chest: " + failure); return false; }
    }

    void forget(UUID player) { selected.remove(player); reviewed.remove(player); }

    void close() {
        try { core.gui().panels().release(plugin.owner); } catch (RuntimeException failure) { plugin.owner.getLogger().fine("Panel cleanup: " + failure); }
        selected.clear(); reviewed.clear();
    }

    private Result result(Player p, ArtworkStore.Result r) {
        if (r == ArtworkStore.Result.REVIEW_HOLD) return Result.error(paint.lang().plain(p, "paint.label-reports"));
        String message = paint.lang().plain(p, "paint.result-" + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), "max", paint.store.perPlayer(), "total", paint.store.total());
        return r == ArtworkStore.Result.SAVED ? Result.ok(message) : Result.error(message);
    }

    private static Result refreshed(PanelAction a, Result r) { if (r.success()) a.refresh(); return r; }

    private String state(PanelContext ctx, Artwork a) {
        return ctx.text(a.hidden ? "paint.state-hidden" : a.locked ? "paint.state-locked" : paint.approval() && !a.approved ? "paint.state-pending" : "paint.state-visible");
    }

    // ---- My artworks ----

    Panel mine(PanelContext ctx) {
        Player player = ctx.player();
        List<Artwork> own = paint.store.byArtist(player.getUniqueId());
        String chosenId = selected.get(player.getUniqueId());
        Artwork chosen = own.stream().filter(a -> a.id.toString().equals(chosenId)).findFirst().orElse(own.isEmpty() ? null : own.getFirst());
        boolean unlimited = player.hasPermission(PaintFeature.UNLIMITED);
        Ui.ListView list = Ui.list("artworks").items(own, a -> Ui.listItem(a.shortId(), a.name).icon(Ui.item(Material.FILLED_MAP))
                        .subtitle(state(ctx, a)).right(ctx.text(a.copyAllowed ? "paint.copies-short-on" : "paint.copies-short-off")))
                .empty(ctx.text("paint.menu-none-lore")).selected(chosen == null ? null : chosen.shortId())
                .onSelect((a, key) -> {
                    Artwork pick = own.stream().filter(x -> x.shortId().equals(key)).findFirst().orElse(null);
                    if (pick == null) return Result.error(ctx.text("denied"));
                    selected.put(a.player().getUniqueId(), pick.id.toString());
                    a.refresh();
                    return Result.ok();
                }).grow(2);
        Ui.Box detail = Ui.col().gap(6).grow(3);
        if (chosen != null) {
            UUID id = chosen.id;
            detail.children(Ui.heading(chosen.name), Ui.kv().id("artwork-stats").row(ctx.text("paint.label-state"), state(ctx, chosen))
                            .row(ctx.text("paint.label-size"), chosen.size()).row(ctx.text("paint.label-id"), chosen.shortId()),
                    Ui.section(ctx.text("paint.label-settings")).list().children(
                            Ui.input("name", ctx.text("paint.label-name")).value(chosen.name).maxLength(ArtworkStore.NAME_LENGTH)
                                    .onChange((a, value) -> refreshed(a, result(a.player(), paint.rename(a.player(), paint.store.get(id), value)))),
                            Ui.toggle("copies", ctx.text("paint.label-copies")).value(chosen.copyAllowed).description(ctx.text("paint.menu-copies-lore"))
                                    .onChange((a, value) -> refreshed(a, result(a.player(), paint.copies(a.player(), paint.store.get(id), value))))),
                    Ui.row().wrap().gap(4).children(
                            Ui.button("copy").label(ctx.text("paint.button-copy")).icon(Ui.item(Material.MAP)).tooltip(ctx.text("paint.menu-copy-lore"))
                                    .onClick(a -> { a.closeAndThen(p -> paint.copy(p, paint.store.get(id))); return Result.ok(); }),
                            Ui.button("delete").label(ctx.text("paint.button-delete")).icon(Ui.item(Material.BARRIER)).danger()
                                    .confirm(ctx.text("paint.menu-delete"), ctx.text("paint.delete-confirm", "name", chosen.name))
                                    .onClick(a -> { selected.remove(a.player().getUniqueId()); return refreshed(a, result(a.player(), paint.deleteOwn(a.player(), paint.store.get(id)))); })));
            if (paint.approval() && !chosen.approved && !chosen.submitted) detail.child(Ui.button("submit").label(ctx.text("paint.submit"))
                    .onClick(a -> refreshed(a, result(a.player(), paint.submit(a.player(), chosen)))));
            if (paint.screen != null && paint.screenEditor() && PaintScreen.clientDrawsScreenMaps(player)) detail.child(Ui.button("screen").label(ctx.text("paint.button-screen")).icon(Ui.item(Material.ENDER_EYE))
                    .tooltip(ctx.text("paint.menu-screen-lore"))
                    .onClick(a -> { a.closeAndThen(p -> { if (!paint.openScreen(p, paint.store.get(id))) paint.lang().send(p, "paint.screen-unavailable"); }); return Result.ok(); }));
            // 1.26.0: no "your game cannot show the paint screen" line under every artwork; the page subtitle already
            // says how to paint on the easel
        }
        Panel page = Panel.page(ctx.text("paint.menu-mine-title", "count", own.size(), "max", unlimited ? "∞" : Integer.toString(paint.store.perPlayer())))
                .subtitle(ctx.text("paint.panel-mine-hint")).icon(Ui.item(Material.FILLED_MAP)).size(Panel.Size.LARGE)
                .child(Ui.row().gap(8).children(list, detail))
                .footer(Ui.button("new").label(ctx.text("paint.button-new")).icon(Ui.item(Material.MAP)).primary()
                        .onClick(a -> { a.closeAndThen(p -> paint.create(p, null)); return Result.ok(); }))
                .footer(Ui.button("brush").label(ctx.text("paint.button-brush")).icon(Ui.item(Material.FEATHER))
                        .onClick(a -> { a.closeAndThen(paint::giveBrush); return Result.ok(); }))
                .footer(Ui.button("tools").label(ctx.text("paint.button-tools")).icon(Ui.item(Material.BRUSH)).onClick(a -> { a.closeAndThen(p -> paint.menus.openTools(p, chosen)); return Result.ok(); }));
        if (paint.moderator(player)) page.footer(Ui.button("review").label(ctx.text("paint.button-review")).icon(Ui.item(Material.SPYGLASS)).navigate(REVIEW, ""));
        return page;
    }

    // ---- tools and colours ----

    Panel tools(PanelContext ctx) {
        Player player = ctx.player();
        Artwork target = paint.menus.toolsTarget(player);
        PaintBrush brush = paint.painter(player).brush;
        PaintPalette palette = paint.store.palette();
        Ui.Select tool = Ui.select("tool", ctx.text("paint.label-tool")).value(brush.tool().name());
        for (PaintTool t : PaintTool.values()) tool.option(t.name(), ctx.text(t.key()));
        tool.onChange((a, value) -> { paint.tool(a.player(), PaintTool.parse(value, PaintTool.BRUSH_SMALL)); a.refresh(); return Result.ok(); });
        Ui.Section settings = Ui.section(ctx.text("paint.label-brush")).list().children(tool,
                Ui.toggle("mirror", ctx.text("paint.label-mirror")).value(brush.mirror()).description(ctx.text("paint.menu-mirror-lore"))
                        .onChange((a, value) -> { paint.mirror(a.player(), value); a.refresh(); return Result.ok(); }));
        Ui.Box actions = Ui.row().wrap().gap(4).children(
                Ui.button("undo").label(ctx.text("paint.menu-undo")).icon(Ui.item(Material.RECOVERY_COMPASS)).onClick(a -> { paint.undo(a.player(), target, true); return Result.ok(); }),
                Ui.button("redo").label(ctx.text("paint.menu-redo")).icon(Ui.item(Material.COMPASS)).onClick(a -> { paint.undo(a.player(), target, false); return Result.ok(); }),
                Ui.button("pick").label(ctx.text("paint.button-pick")).icon(Ui.item(Material.SPYGLASS)).tooltip(ctx.text("paint.tool.picker-desc"))
                        .onClick(a -> { paint.tool(a.player(), PaintTool.PICKER); a.closeAndThen(p -> { }); return Result.ok(); }),
                Ui.button("clear").label(ctx.text("paint.menu-clear")).icon(Ui.item(Material.BUCKET)).danger()
                        .confirm(ctx.text("paint.menu-clear"), ctx.text("paint.clear-confirm") + " · " + (target == null ? "—" : target.name)).onClick(a -> { paint.clear(a.player(), target); return Result.ok(); }));
        Ui.Tabs colours = Ui.tabs("colours").select(palette.groupOf(brush.colour()).name().toLowerCase(Locale.ROOT));
        for (PaintPalette.Group group : PaintPalette.Group.values()) {
            Ui.Grid grid = Ui.grid(8).gap(2);
            for (byte c : palette.group(group)) grid.child(swatch(ctx, palette, c, c == brush.colour(), "c"));
            colours.tab(group.name().toLowerCase(Locale.ROOT), ctx.text("paint.group." + group.name().toLowerCase(Locale.ROOT)), grid);
        }
        Ui.Box recent = Ui.row().gap(2);
        for (byte c : brush.recent()) recent.child(swatch(ctx, palette, c, c == brush.colour(), "r"));
        Component current = Component.text("██ ", TextColor.color(palette.rgb(brush.colour()))).append(Component.text(palette.hex(brush.colour())));
        return Panel.page(ctx.text("paint.menu-tools")).subtitle(current).icon(Ui.item(Material.BRUSH)).size(Panel.Size.LARGE)
                .children(settings, actions, Ui.heading(ctx.text("paint.label-colours")).level(3), colours,
                        Ui.heading(ctx.text("paint.label-recent")).level(3), brush.recent().isEmpty() ? Ui.text(ctx.text("paint.recent-empty")) : recent)
                .footer(Ui.button("mine").label(ctx.text("paint.menu-mine")).icon(Ui.item(Material.FILLED_MAP)).ghost().navigate(MINE, ""));
    }

    private Ui.Button swatch(PanelContext ctx, PaintPalette palette, byte colour, boolean current, String prefix) {
        int rgb = palette.rgb(colour);
        return Ui.button(prefix + "-" + (colour & 0xFF)).label(Component.text(current ? "✔█" : "██", TextColor.color(rgb)))
                .tooltip(palette.hex(colour)).onClick(a -> { paint.colour(a.player(), colour); a.refresh(); return Result.ok(); });
    }

    // ---- review (staff) ----

    Panel review(PanelContext ctx) {
        Player player = ctx.player();
        List<Artwork> list = paint.store.review();
        String chosenId = reviewed.get(player.getUniqueId());
        Artwork chosen = list.stream().filter(a -> a.id.toString().equals(chosenId)).findFirst().orElse(list.isEmpty() ? null : list.getFirst());
        Ui.ListView view = Ui.list("review").items(list, a -> Ui.listItem(a.shortId(), a.name)
                        .icon(Ui.item(a.reports.isEmpty() ? Material.FILLED_MAP : Material.RED_BANNER))
                        .subtitle(ctx.text("paint.review-row", "artist", a.artistName, "count", a.reports.size())).right(state(ctx, a)))
                .empty(ctx.text("paint.menu-review-empty")).selected(chosen == null ? null : chosen.shortId())
                .onSelect((a, key) -> {
                    Artwork pick = paint.store.review().stream().filter(x -> x.shortId().equals(key)).findFirst().orElse(null);
                    if (pick == null) return Result.error(ctx.text("denied"));
                    reviewed.put(a.player().getUniqueId(), pick.id.toString());
                    a.refresh();
                    return Result.ok();
                }).grow(2);
        Ui.Box detail = Ui.col().gap(6).grow(3);
        if (chosen != null) {
            UUID id = chosen.id;
            Ui.Kv stats = Ui.kv().id("review-stats").row(ctx.text("paint.label-artist"), chosen.artistName).row(ctx.text("paint.label-state"), state(ctx, chosen))
                    .row(ctx.text("paint.label-reports"), Integer.toString(chosen.reports.size())).row(ctx.text("paint.label-id"), chosen.shortId());
            detail.children(Ui.heading(chosen.name), stats);
            PaintCanvas picture = paint.store.reviewPixels(chosen);
            if (picture != null) {
                List<Component> thumbnail = new ArrayList<>();
                for (int y = 0; y < PaintCanvas.SIZE; y += 16) {
                    var row = Component.text();
                    for (int x = 0; x < PaintCanvas.SIZE; x += 8)
                        row.append(Component.text("▀", TextColor.color(paint.store.palette().rgb(picture.get(x, y)))));
                    thumbnail.add(row.build());
                }
                detail.child(Ui.lines(thumbnail.toArray()).maxLines(thumbnail.size()));
            }
            List<Object> lines = new ArrayList<>();
            for (Artwork.Report r : chosen.reports.values()) lines.add(ctx.text("paint.menu-report-line", "reporter", r.reporterName(), "reason", r.reason().isEmpty() ? "-" : r.reason()));
            if (!lines.isEmpty()) detail.child(Ui.lines(lines.toArray()).maxLines(6));
            boolean banned = paint.store.ban(chosen.artist) != null;
            Ui.Box buttons = Ui.row().wrap().gap(4).children(
                    Ui.button("preview").label(ctx.text("paint.button-preview")).icon(Ui.item(Material.SPYGLASS)).tooltip(ctx.text("paint.menu-preview-lore"))
                            .onClick(a -> { a.closeAndThen(p -> paint.preview(p, paint.store.get(id))); return Result.ok(); }),
                    Ui.button("hide").label(ctx.text(chosen.hidden ? "paint.menu-show" : "paint.menu-hide")).icon(Ui.item(chosen.hidden ? Material.ENDER_EYE : Material.ENDER_PEARL))
                            .onClick(a -> refreshed(a, result(a.player(), paint.moderate(a.player(), paint.store.get(id), chosen.hidden ? PaintFeature.Moderation.SHOW : PaintFeature.Moderation.HIDE)))),
                    Ui.button("lock").label(ctx.text(chosen.locked ? "paint.menu-unlock" : "paint.menu-lock")).icon(Ui.item(chosen.locked ? Material.TRIPWIRE_HOOK : Material.IRON_BARS))
                            .tooltip(ctx.text("paint.menu-lock-lore"))
                            .onClick(a -> refreshed(a, result(a.player(), paint.moderate(a.player(), paint.store.get(id), chosen.locked ? PaintFeature.Moderation.UNLOCK : PaintFeature.Moderation.LOCK)))));
            if (paint.approval() && !chosen.approved && chosen.submitted) buttons.child(Ui.button("approve").label(ctx.text("paint.menu-approve")).icon(Ui.item(Material.LIME_DYE)).primary()
                    .onClick(a -> refreshed(a, result(a.player(), paint.moderate(a.player(), paint.store.get(id), PaintFeature.Moderation.APPROVE)))));
            var displayedReports = List.copyOf(chosen.reports.values());
            if (!displayedReports.isEmpty()) buttons.child(Ui.button("dismiss").label(ctx.text("paint.menu-dismiss")).icon(Ui.item(Material.MILK_BUCKET))
                    .tooltip(ctx.text("paint.menu-dismiss-lore")).confirm(ctx.text("paint.menu-dismiss"), ctx.text("paint.menu-reports", "count", chosen.reports.size()))
                    .onClick(a -> {
                        if (!displayedReports.equals(List.copyOf(chosen.reports.values()))) { a.refresh(); return Result.error(ctx.text("paint.menu-reports", "count", chosen.reports.size())); }
                        return refreshed(a, result(a.player(), paint.moderate(a.player(), paint.store.get(id), PaintFeature.Moderation.DISMISS)));
                    }));
            buttons.child(banned
                    ? Ui.button("unban").label(ctx.text("paint.button-unban")).icon(Ui.item(Material.LEVER))
                            .onClick(a -> refreshed(a, result(a.player(), paint.unban(a.player(), chosen.artist, chosen.artistName))))
                    : Ui.button("ban").label(ctx.text("paint.button-ban")).icon(Ui.item(Material.REDSTONE_TORCH)).danger().tooltip(ctx.text("paint.menu-ban-lore"))
                            .onClick(a -> { a.closeAndThen(p -> paint.menus.prompt(p, "paint.ban-prompt", "", reason -> paint.result(p, paint.ban(p, chosen.artist, chosen.artistName, reason)))); return Result.ok(); }));
            buttons.child(Ui.button("delete").label(ctx.text("paint.button-delete")).icon(Ui.item(Material.BARRIER)).danger()
                    .confirm(ctx.text("paint.menu-delete"), ctx.text("paint.delete-staff-confirm", "name", chosen.name, "artist", chosen.artistName))
                    .onClick(a -> { reviewed.remove(a.player().getUniqueId()); return refreshed(a, result(a.player(), paint.moderate(a.player(), paint.store.get(id), PaintFeature.Moderation.DELETE))); }));
            detail.child(buttons);
        }
        Panel page = Panel.page(ctx.text("paint.menu-review-title", "count", list.size())).subtitle(ctx.text("paint.panel-review-hint"))
                .icon(Ui.item(Material.SPYGLASS)).size(Panel.Size.LARGE).child(Ui.row().gap(8).children(view, detail))
                .footer(Ui.button("reports").label(ctx.text("paint.label-reports")).icon(Ui.item(Material.RED_BANNER))
                        .onClick(a -> { a.closeAndThen(p -> paint.menus.queue(p, false)); return Result.ok(); }));
        // 1.26.0: "Waiting for approval" only where approval is on (it was a greyed-out button everywhere else)
        if (paint.approval()) page.footer(Ui.button("pending").label(ctx.text("paint.state-pending")).icon(Ui.item(Material.CLOCK))
                .onClick(a -> { a.closeAndThen(p -> paint.menus.queue(p, true)); return Result.ok(); }));
        return page.footer(Ui.button("mine").label(ctx.text("paint.menu-mine")).icon(Ui.item(Material.FILLED_MAP)).ghost().navigate(MINE, ""));
    }
}
