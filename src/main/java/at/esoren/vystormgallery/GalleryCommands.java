package at.esoren.vystormgallery;

import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import at.esoren.vystormgallery.paint.PaintCommands;
import java.util.List;
import java.util.Locale;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;

/**
 * {@code /vgallery}: the Core command tree and the command logic behind it. Every node of the tree ends in
 * {@link #handle} with English ids ({@code "slideshow", "off"}) or in the feature that owns the subcommand.
 * Server thread only (on Folia the sender's thread).
 */
final class GalleryCommands {
    private final GalleryPlugin plugin;

    GalleryCommands(GalleryPlugin plugin) { this.plugin = plugin; }

    /** The command logic with English ids ({@code "slideshow", "off"}); every node of the Core tree ends here. */
    void handle(CommandSender sender, String label, String... args) {
        var lang = plugin.lang;
        String sub = args.length == 0 ? "menu" : args[0].toLowerCase(Locale.ROOT);
        if (sender instanceof Player p && sub.equals("cancel")) {
            plugin.changes.cancel(p);
            return;
        }
        if (sub.equals("reload")) {
            if (!sender.hasPermission("vystormgallery.admin")) { lang.send(sender, "denied"); return; }
            GalleryPlugin.reload(plugin, sender);
            return;
        }
        if (GalleryPlugin.off(plugin, sender, Feature.GALLERY)) return;
        if (!(sender instanceof Player player)) { lang.send(sender, "usage", "label", label); return; }
        if (!player.hasPermission("vystormgallery.use")) { lang.send(player, "denied"); return; }
        Feature needed = switch (sub) {
            case "undo" -> Feature.UNDO;
            case "lock" -> Feature.LOCK;
            case "playlist" -> Feature.PLAYLISTS;
            case "slideshow" -> Feature.SLIDESHOW;
            default -> Feature.MOTIF_MENU; // menu, random and a motif name
        };
        if (args.length == 0) {
            Painting painting = GalleryPlugin.enabled(plugin, Feature.MOTIF_MENU) ? plugin.lookedAt(player) : null;
            if (painting == null) plugin.hub(player); else plugin.openMenu(player, painting, -1);
            return;
        }
        if (GalleryPlugin.off(plugin, player, needed) || sub.equals("playlist") && GalleryPlugin.needs(plugin, player, Feature.SLIDESHOW)) return;
        switch (sub) {
            case "change" -> {
                if (args.length > 1) plugin.changes.pick(player, args[1]);
                else {
                    Painting painting = plugin.lookedAt(player);
                    if (painting == null) { lang.send(player, "look-at-painting"); return; }
                    if (!plugin.flags.allowedOrTell(GalleryFlags.Key.CHANGE_PAINTINGS, player, painting.getLocation())
                            || !plugin.lock.check(player, painting) || !plugin.mayInteract(player, painting)) return;
                    plugin.sessions.remove(player.getUniqueId());
                    var motifs = plugin.fittingMotifs(player, painting);
                    if (motifs.isEmpty()) lang.send(player, "no-options");
                    else MotifScreen.open(plugin, plugin.core, player, painting, motifs);
                }
            }
            case "menu" -> { Painting painting = lookedAt(player); if (painting != null) plugin.openMenu(player, painting, -1); }
            case "random" -> { Painting painting = lookedAt(player); if (painting != null) plugin.random(player, painting); }
            case "undo" -> { Painting painting = lookedAt(player); if (painting != null) plugin.undo(player, painting); }
            case "lock" -> { Painting painting = lookedAt(player); if (painting != null) plugin.lock.toggle(player, painting); }
            case "playlist" -> {
                Painting painting = plugin.lookedAt(player);
                if (painting == null) lang.send(player, "look-at-painting");
                else if (args.length > 1 && args[1].equals("clear")) plugin.confirmPlaylistClear(player, painting, 0);
                else if (args.length > 2 && args[2] != null) plugin.playlist.command(player, painting, args[1], args[2]);
                else plugin.playlist.command(player, painting, args.length > 1 ? args[1] : "list");
            }
            case "slideshow" -> { Painting painting = lookedAt(player); if (painting != null) plugin.slideshow.command(player, painting, args.length > 1 ? args[1] : null, label); }
            default -> plugin.changes.pick(player, args[0]);
        }
    }

    /** The painting the player looks at, or null after telling them to look at one. */
    private Painting lookedAt(Player player) {
        Painting painting = plugin.lookedAt(player);
        if (painting == null) plugin.lang.send(player, "look-at-painting");
        return painting;
    }

    /**
     * Keeps a subcommand out of help and tab completion while its switch (or gallery.enabled) is off, asked at every
     * completion so a switch applies at once; it still answers the off message.
     */
    static CommandSpec.Builder gate(CommandSpec.Builder sub, GalleryPlugin p, Feature feature) {
        return p == null ? sub : sub.visibleWhen(() -> GalleryPlugin.enabled(p, feature));
    }

    /**
     * {@code /vgallery} as a Vystorm Core command tree: names, aliases, usage and help come from
     * {@code commands.vgallery.*} in the language files ({@code /gemaelde zufall}, {@code /画廊 随机}); English always works.
     * A word that is no subcommand is a motif name, as before. Every node hands the English ids to {@link #handle}.
     */
    static CommandSpec spec(GalleryPlugin p) {
        return CommandSpec.command("vgallery")
                .permission("vystormgallery.use")
                .aliases("gallery")
                .sub("exhibitions", s -> gate(s, p, Feature.EXHIBITIONS).playerOnly().arg(Arg.greedy("action").optional().suggests((ctx, prefix) -> p == null || p.exhibitions == null ? Exhibitions.suggestActions(prefix) : p.exhibitions.suggest(ctx.player(), ctx.rawArgs())))
                        .executes(ctx -> { if (!GalleryPlugin.off(p, ctx.player(), Feature.EXHIBITIONS)) p.exhibitions.command(ctx.player(), ctx.get("action")); }))
                .sub("album", s -> gate(s, p, Feature.ALBUM).playerOnly().executes(ctx -> p.openAlbum(ctx.player())))
                .arg(Arg.word("motif").optional().suggests((ctx, prefix) -> p == null || !ctx.isPlayer() ? List.of() : p.motifs(ctx.player())))
                .executes(ctx -> {
                    String motif = ctx.get("motif");
                    if (motif == null) p.handle(ctx.sender(), ctx.label());
                    else p.handle(ctx.sender(), ctx.label(), motif);
                })
                .sub("menu", s -> gate(s, p, Feature.MOTIF_MENU).playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "menu")))
                .sub("random", s -> gate(s, p, Feature.MOTIF_MENU).playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "random")))
                .sub("undo", s -> gate(s, p, Feature.UNDO).playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "undo")))
                .sub("lock", s -> gate(s, p, Feature.LOCK).permission("vystormgallery.lock").playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "lock")))
                .sub("slideshow", s -> gate(s, p, Feature.SLIDESHOW).permission("vystormgallery.slideshow").playerOnly()
                        .arg(Arg.word("interval").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("off"), "10", "30", "60", "5m")))
                        .executes(ctx -> {
                            String interval = ctx.get("interval");
                            if (interval == null) p.handle(ctx.sender(), ctx.label(), "slideshow");
                            else p.handle(ctx.sender(), ctx.label(), "slideshow", ctx.keyword(interval, "off") != null ? "off" : interval);
                        }))
                // listed while playlists are on, so that with slideshows off it can say which switch it needs
                .sub("playlist", s -> gate(s, p, Feature.PLAYLISTS).permission("vystormgallery.slideshow").playerOnly()
                        .executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "list"))
                        .sub("add", a -> a.arg(Arg.greedy("motifs").optional()).executes(ctx -> { String argument = ctx.get("motifs"); if (argument == null) p.handle(ctx.sender(), ctx.label(), "playlist", "add"); else p.handle(ctx.sender(), ctx.label(), "playlist", "add", argument); }))
                        .sub("remove", a -> a.executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "remove")))
                        .sub("first", a -> a.executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "first")))
                        .sub("last", a -> a.executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "last")))
                        .sub("clear", a -> a.executes(ctx -> p.handle(ctx.sender(), ctx.label(), "playlist", "clear")))
                        .sub("list", a -> a.arg(Arg.word("page").optional()).executes(ctx -> { String argument = ctx.get("page"); if (argument == null) p.handle(ctx.sender(), ctx.label(), "playlist", "list"); else p.handle(ctx.sender(), ctx.label(), "playlist", "list", argument); })))
                // 1.22.0: painting in game; without an action the My artworks menu, the actions also from the console
                .sub("artworks", s -> gate(s, p, Feature.PAINTING).arg(Arg.greedy("action").optional()
                                .suggests((ctx, prefix) -> PaintCommands.complete(p == null ? null : p.paint, ctx.sender(), ctx.rawArgs(), prefix)))
                        .executes(ctx -> { if (!GalleryPlugin.off(p, ctx.sender(), Feature.GALLERY, Feature.PAINTING)) PaintCommands.run(p.paint, ctx.sender(), ctx.get("action")); }))
                .sub("report", s -> gate(s, p, Feature.PAINT_REPORTS).playerOnly().arg(Arg.greedy("reason").optional())
                        .executes(ctx -> { if (!GalleryPlugin.off(p, ctx.player(), Feature.GALLERY, Feature.PAINTING, Feature.PAINT_REPORTS)) p.paint.report(ctx.player(), ctx.get("reason")); }))
                .sub("cancel", s -> gate(s, p, Feature.SCROLL).playerOnly().executes(ctx -> p.handle(ctx.sender(), ctx.label(), "cancel")))
                .sub("autoselect", s -> gate(s, p, Feature.SELECT_ON_PLACE).playerOnly().executes(ctx -> {
                    var data = ctx.player().getPersistentDataContainer();
                    var key = new org.bukkit.NamespacedKey(p.owner, "skip-auto-select");
                    if (data.has(key)) data.remove(key); else data.set(key, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
                    ctx.player().sendMessage(p.lang().plain(ctx.player(), "qol.autoselect-status", "state", data.has(key) ? "✗" : "✓"));
                }))
                .sub("transfer", s -> gate(s, p, Feature.LOCK).permission("vystormgallery.lock").playerOnly()
                        .arg(Arg.word("player")).executes(ctx -> {
                            Player recipient = org.bukkit.Bukkit.getPlayerExact(ctx.get("player"));
                            Painting painting = p.lookedAt(ctx.player());
                            p.lang.send(ctx.player(), painting != null && p.lock.transfer(ctx.player(), painting, recipient) ? "paint.result-saved" : "denied");
                        }))
                .sub("change", s -> gate(s, p, Feature.MOTIF_MENU).playerOnly()
                        .arg(Arg.word("motif").optional().suggests((ctx, prefix) -> p == null ? List.of() : p.changeNames(ctx.player())))
                        .executes(ctx -> {
                            String name = ctx.get("motif");
                            if (name == null) p.handle(ctx.sender(), ctx.label(), "change");
                            else p.handle(ctx.sender(), ctx.label(), "change", name);
                        }))
                .sub("reload", s -> s.permission("vystormgallery.admin").executes(ctx -> p.handle(ctx.sender(), ctx.label(), "reload")))
                .build();
    }
}
