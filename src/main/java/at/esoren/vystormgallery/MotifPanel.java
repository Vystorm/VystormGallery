package at.esoren.vystormgallery;

import Vystorm.vystorm_core.panel.*;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Pure motif presentation; painting access and mutations remain in GalleryPlugin's services. */
final class MotifPanel {
    static final String NAME = "motifs";
    static final int PAGE_SIZE = 9;
    record Row(String key, Object title, String size, boolean favourite) {}
    /** The painting's slideshow playlist in order (1.21.0); {@code currentListed} when the current motif is in it. */
    record Playlist(List<Row> entries, boolean currentListed, int max) {
        Playlist { entries = List.copyOf(entries); }
    }
    /**
     * {@code playlist} is null when playlists are not offered to the player; {@code random} and {@code undo} show the
     * buttons of {@code /vgallery random} and {@code /vgallery undo} (1.21.0).
     */
    record Overview(UUID painting, List<Row> rows, String current, boolean favourites, boolean lock,
                    boolean locked, String owner, boolean slideshow, int seconds, int minSeconds, int maxSeconds, int defaultSeconds,
                    Playlist playlist, boolean random, boolean undo) {
        Overview { rows = List.copyOf(rows); }
        Overview(UUID painting, List<Row> rows, String current, boolean favourites, boolean lock,
                 boolean locked, String owner, boolean slideshow, int seconds, int minSeconds, int maxSeconds, int defaultSeconds) {
            this(painting, rows, current, favourites, lock, locked, owner, slideshow, seconds, minSeconds, maxSeconds, defaultSeconds, null, false, false);
        }
    }
    interface Actions {
        void hub(Player p);
        default String slideshowStatus(Player p, UUID painting) { return ""; }
        boolean filtered(Player p);
        void filter(Player p, UUID id);
        /** {@code /vgallery playlist <action>} for the entry {@code motif} (null: the current motif). */
        Result playlist(Player player, UUID painting, String action, String motif);
        /** {@code /vgallery random} on this painting. */
        void random(Player player, UUID painting);
        /** {@code /vgallery undo} on this painting. */
        void undo(Player player, UUID painting);
        boolean allowed(Player player, UUID painting);
        void choose(Player player, UUID painting, String key);
        Result favourite(Player player, UUID painting, String key, boolean value);
        Result lock(Player player, UUID painting, boolean value);
        Result slideshow(Player player, UUID painting, boolean value);
        Result interval(Player player, UUID painting);
        Result seconds(Player player, UUID painting, int value);
    }
    private final Map<UUID, String> selected = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Integer> pages = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, String> listed = java.util.Collections.synchronizedMap(new HashMap<>());

    void forget(UUID player) { selected.remove(player); pages.remove(player); listed.remove(player); }
    void firstPage(UUID player) { forget(player); pages.put(player, 0); }
    Panel render(PanelContext ctx, Overview o, Actions actions) {
        UUID player = ctx.player().getUniqueId();
        String choice = selected.getOrDefault(player, o.current());
        int initial = 0;
        for (int i = 0; i < o.rows().size(); i++) if (o.rows().get(i).key().equals(choice)) initial = i / PAGE_SIZE;
        return panel(ctx, o, choice, pages.getOrDefault(player, initial), actions,
                (a, key) -> {
                    if (!actions.allowed(a.player(), o.painting()) || o.rows().stream().noneMatch(r -> r.key().equals(key))) return Result.error(ctx.text("denied"));
                    selected.put(a.player().getUniqueId(), key); a.refresh(); return Result.ok();
                }, (a, page) -> {
                    if (!actions.allowed(a.player(), o.painting())) return Result.error(ctx.text("denied"));
                    pages.put(a.player().getUniqueId(), page); selected.remove(a.player().getUniqueId()); a.refresh(); return Result.ok();
                }, listed.getOrDefault(player, o.current()), (a, key) -> {
                    if (!actions.allowed(a.player(), o.painting()) || o.playlist() == null
                            || o.playlist().entries().stream().noneMatch(r -> r.key().equals(key))) return Result.error(ctx.text("denied"));
                    listed.put(a.player().getUniqueId(), key); a.refresh(); return Result.ok();
                });
    }

    static Panel panel(PanelContext ctx, Overview o, String selected, int requestedPage, Actions actions,
                       Ui.Change<String> select, Ui.Change<Integer> turn) {
        return panel(ctx, o, selected, requestedPage, actions, select, turn, o.current(), (a, key) -> Result.ok());
    }

    static Panel panel(PanelContext ctx, Overview o, String selected, int requestedPage, Actions actions,
                       Ui.Change<String> select, Ui.Change<Integer> turn, String listedSelected, Ui.Change<String> selectListed) {
        int pages = Math.max(1, (o.rows().size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.clamp(requestedPage, 0, pages - 1);
        List<Row> rows = o.rows().subList(page * PAGE_SIZE, Math.min(o.rows().size(), (page + 1) * PAGE_SIZE));
        Row chosen = rows.stream().filter(r -> r.key().equals(selected)).findFirst().orElse(rows.isEmpty() ? null : rows.getFirst());
        Ui.ListView list = Ui.list("motifs").items(rows, r -> Ui.listItem(r.key(), r.title())
                .icon(Ui.item(Material.PAINTING)).right(r.size()).subtitle(r.favourite() ? ctx.text("panel.favourite") : ""))
                .empty(ctx.text("no-options")).selected(chosen == null ? null : chosen.key()).onSelect(select).grow(2);
        Ui.Box detail = Ui.col().gap(6).grow(3);
        if (chosen != null) {
            detail.children(Ui.heading(chosen.title()), Ui.kv().id("motif-stats").row(ctx.text("panel.size"), chosen.size()));
            if (chosen.key().equals(o.current())) detail.child(Ui.badge(ctx.text("panel.current")).id("current"));
            detail.child(Ui.button("apply").label(ctx.text("panel.apply")).icon(Ui.item(Material.PAINTING)).primary()
                    .onClick(a -> { a.closeAndThen(p -> actions.choose(p, o.painting(), chosen.key())); return Result.ok(); }));
            if (o.favourites()) detail.child(Ui.toggle("favourite", ctx.text("panel.favourite")).value(chosen.favourite())
                    .onChange((a, value) -> refresh(a, actions.favourite(a.player(), o.painting(), chosen.key(), value))));
        }
        Ui.Tabs tabs = Ui.tabs("motif-tabs").tab("motifs", ctx.text("panel.motifs"), Ui.row().gap(8).children(list, detail));
        if (o.lock() || o.slideshow()) {
            // settings of this painting: one row each on Vystorm Screens (Core 0.66.0 list layout)
            Ui.Section settings = Ui.section(ctx.text("panel.settings-title")).list();
            if (o.lock()) settings.child(Ui.toggle("lock", ctx.text("panel.lock-name")).value(o.locked())
                    .description(o.locked() ? ctx.text("menu-locked", "owner", o.owner()) : ctx.text("panel.lock-hint"))
                    .onChange((a, value) -> refresh(a, actions.lock(a.player(), o.painting(), value))));
            if (o.slideshow()) settings.children(
                    Ui.toggle("slideshow", ctx.text("panel.slideshow-name")).value(o.seconds() > 0)
                            .description(ctx.text("panel.slideshow-desc") + " " + actions.slideshowStatus(ctx.player(), o.painting()))
                            .onChange((a, value) -> refresh(a, actions.slideshow(a.player(), o.painting(), value))),
                    Ui.number("interval", ctx.text("panel.interval")).range(o.minSeconds(), o.maxSeconds(), 1)
                            .value(o.seconds() > 0 ? o.seconds() : o.defaultSeconds()).decimals(0).disabled(o.seconds() == 0)
                            .tooltip(ctx.text("panel.interval-desc"))
                            .onChange((a, value) -> refresh(a, actions.seconds(a.player(), o.painting(), value.intValue()))),
                    Ui.button("next-interval").label(ctx.text("panel.next-interval")).icon(Ui.item(Material.CLOCK))
                            .tooltip(ctx.text("panel.next-interval-desc"))
                            .onClick(a -> refresh(a, actions.interval(a.player(), o.painting()))));
            tabs.tab("settings", ctx.text("panel.settings"), settings);
        }
        if (o.playlist() != null) tabs.tab("playlist", ctx.text("panel.playlist"), playlist(ctx, o, actions, listedSelected, selectListed));
        // 1.26.0: the tab is "More" (it was named like its own Gallery button); the filter, used more often, comes first
        tabs.tab("browse-tools", ctx.text("panel.more"), Ui.col().gap(4).children(
                Ui.button("filter").label(ctx.text(actions.filtered(ctx.player()) ? "qol.clear-filter" : "qol.filter"))
                        .icon(Ui.item(Material.NAME_TAG)).onClick(a -> {
                    a.closeAndThen(p -> actions.filter(p, o.painting())); return Result.ok();
                }),
                Ui.button("hub").label(ctx.text("qol.hub")).icon(Ui.item(Material.ITEM_FRAME)).ghost()
                        .onClick(a -> { a.closeAndThen(actions::hub); return Result.ok(); })));
        // 1.26.0: no subtitle; the list and the "Hang this motif" button explain themselves
        Panel result = Panel.page(ctx.text("menu-title", "count", o.rows().size()))
                .icon(Ui.item(Material.PAINTING)).size(Panel.Size.LARGE).child(tabs)
                .footer(Ui.button("previous").label(ctx.text("menu-previous", "page", Math.max(1, page), "pages", pages)).icon(Ui.item(Material.ARROW)).ghost()
                                .disabled(page == 0).onClick(a -> turn.handle(a, page - 1)));
        // 1.21.0: /vgallery random and /vgallery undo as buttons; both close the menu so the change is seen on the wall
        if (o.random()) result.footer(Ui.button("random").label(ctx.text("panel.random")).icon(Ui.item(Material.ENDER_EYE))
                .tooltip(ctx.text("panel.random-desc"))
                .onClick(a -> { a.closeAndThen(p -> actions.random(p, o.painting())); return Result.ok(); }));
        if (o.undo()) result.footer(Ui.button("undo").label(ctx.text("panel.undo")).icon(Ui.item(Material.RECOVERY_COMPASS))
                .tooltip(ctx.text("panel.undo-desc"))
                .onClick(a -> { a.closeAndThen(p -> actions.undo(p, o.painting())); return Result.ok(); }));
        return result.footer(Ui.button("next").label(ctx.text("menu-next", "page", Math.min(pages, page + 2), "pages", pages)).icon(Ui.item(Material.ARROW)).ghost()
                .disabled(page + 1 >= pages).onClick(a -> turn.handle(a, page + 1)));
    }

    /**
     * The Playlist tab (1.21.0): the entries in slideshow order with move first, move last and remove for the
     * selected one, "Add this motif" for the painting's current motif and "Clear list" behind a confirmation.
     */
    static Ui.Box playlist(PanelContext ctx, Overview o, Actions actions, String selected, Ui.Change<String> select) {
        Playlist p = o.playlist();
        Row chosen = p.entries().stream().filter(r -> r.key().equals(selected)).findFirst().orElse(p.entries().isEmpty() ? null : p.entries().getFirst());
        List<Row> entries = p.entries();
        Ui.ListView list = Ui.list("playlist").items(entries, r -> Ui.listItem(r.key(), r.title())
                        .icon(Ui.item(Material.PAINTING)).right("#" + (entries.indexOf(r) + 1))
                        .subtitle(r.key().equals(o.current()) ? ctx.text("panel.current") : r.size()))
                .empty(ctx.text("panel.playlist-empty")).selected(chosen == null ? null : chosen.key()).onSelect(select).grow(2);
        Ui.Box detail = Ui.col().gap(6).grow(3);
        if (chosen != null) {
            int position = entries.indexOf(chosen);
            detail.children(Ui.heading(chosen.title()), Ui.kv().id("playlist-stats")
                            .row(ctx.text("panel.position"), (position + 1) + " / " + entries.size()).row(ctx.text("panel.size"), chosen.size()),
                    Ui.row().wrap().gap(4).children(
                            Ui.button("playlist-first").label(ctx.text("panel.playlist-first")).icon(Ui.item(Material.SPECTRAL_ARROW))
                                    .disabled(position == 0)
                                    .onClick(a -> refresh(a, actions.playlist(a.player(), o.painting(), "first", chosen.key()))),
                            Ui.button("playlist-last").label(ctx.text("panel.playlist-last")).icon(Ui.item(Material.ARROW))
                                    .disabled(position == entries.size() - 1)
                                    .onClick(a -> refresh(a, actions.playlist(a.player(), o.painting(), "last", chosen.key()))),
                            Ui.button("playlist-remove").label(ctx.text("panel.playlist-remove")).icon(Ui.item(Material.BARRIER)).danger()
                                    .onClick(a -> refresh(a, actions.playlist(a.player(), o.painting(), "remove", chosen.key())))));
        }
        Ui.Box tools = Ui.row().wrap().gap(4).children(
                Ui.button("playlist-add").label(ctx.text("panel.playlist-add")).icon(Ui.item(Material.LIME_DYE)).primary()
                        .tooltip(ctx.text("panel.playlist-add-desc")).disabled(p.currentListed() || entries.size() >= p.max())
                        .onClick(a -> refresh(a, actions.playlist(a.player(), o.painting(), "add", null))),
                Ui.button("playlist-clear").label(ctx.text("panel.playlist-clear")).icon(Ui.item(Material.TNT)).danger()
                        .disabled(entries.isEmpty()).confirm(ctx.text("panel.playlist-clear"), ctx.text("panel.playlist-clear-confirm", "count", entries.size()))
                        .onClick(a -> refresh(a, actions.playlist(a.player(), o.painting(), "clear", null))));
        return Ui.col().gap(8).children(Ui.text(ctx.text("panel.playlist-desc")), Ui.row().gap(8).children(list, detail), tools);
    }

    static Result refresh(PanelAction action, Result result) { if (result.success()) action.refresh(); return result; }
}
