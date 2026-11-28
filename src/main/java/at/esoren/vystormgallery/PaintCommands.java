package at.esoren.vystormgallery;

import java.util.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /vgallery artworks [action]}: without an action the My artworks menu; the actions are for automation and
 * for staff, and every moderation action works from the console (an audit line is logged for each).
 */
final class PaintCommands {
    static final List<String> PLAYER = List.of("new", "brush", "tools", "list");
    static final List<String> STAFF = List.of("review", "info", "hide", "show", "lock", "unlock", "approve", "dismiss", "delete", "ban", "unban", "bans");

    private PaintCommands() {}

    static List<String> suggest(PaintFeature paint, CommandSender sender, String prefix) {
        String typed = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        if (typed.contains(" ")) return List.of();
        List<String> options = new ArrayList<>();
        if (sender instanceof Player) options.addAll(PLAYER);
        if (paint == null || paint.moderator(sender)) options.addAll(STAFF);
        return options.stream().filter(a -> a.startsWith(typed)).toList();
    }

    static void run(PaintFeature paint, CommandSender sender, String input) {
        String[] args = input == null || input.isBlank() ? new String[0] : input.strip().split("\\s+", 3);
        Player player = sender instanceof Player p ? p : null;
        if (args.length == 0) {
            if (player != null) paint.menus.openMine(player); else paint.lang().send(sender, "paint.usage");
            return;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        if (PLAYER.contains(action)) {
            if (player == null) { paint.lang().send(sender, "paint.usage"); return; }
            switch (action) {
                case "new" -> paint.create(player, args.length > 1 ? String.join(" ", Arrays.copyOfRange(args, 1, args.length)) : null);
                case "brush" -> paint.giveBrush(player);
                case "tools" -> paint.menus.openTools(player);
                default -> list(paint, sender, player.getUniqueId(), player.getName());
            }
            return;
        }
        if (!STAFF.contains(action)) { paint.lang().send(sender, "paint.usage"); return; }
        if (!paint.moderator(sender)) { paint.lang().send(sender, "denied"); return; }
        switch (action) {
            case "review" -> {
                if (player != null) paint.menus.openReview(player);
                else for (Artwork a : paint.store.review()) line(paint, sender, a);
            }
            case "bans" -> {
                Collection<ArtworkStore.Ban> bans = paint.store.bans();
                if (bans.isEmpty()) paint.lang().send(sender, "paint.bans-none");
                for (ArtworkStore.Ban b : bans) paint.lang().send(sender, "paint.bans-line", "player", b.name(), "reason", b.reason().isEmpty() ? "-" : b.reason(), "by", b.by());
            }
            case "ban", "unban" -> {
                if (args.length < 2) { paint.lang().send(sender, "paint.usage"); return; }
                Map.Entry<UUID, String> target = paint.player(args[1]);
                if (target == null) { paint.lang().send(sender, "paint.unknown-player", "player", args[1]); return; }
                ArtworkStore.Result result = action.equals("ban") ? paint.ban(sender, target.getKey(), target.getValue(), args.length > 2 ? args[2] : "")
                        : paint.unban(sender, target.getKey(), target.getValue());
                if (result == ArtworkStore.Result.SAVED) paint.lang().send(sender, action.equals("ban") ? "paint.ban-done" : "paint.unban-done", "player", target.getValue());
                else paint.result(sender, result);
            }
            default -> {
                if (args.length < 2) { paint.lang().send(sender, "paint.usage"); return; }
                Artwork artwork = paint.store.find(args[1]);
                if (artwork == null) { paint.lang().send(sender, "paint.unknown-artwork", "id", args[1]); return; }
                if (action.equals("info")) { info(paint, sender, artwork); return; }
                PaintFeature.Moderation moderation = PaintFeature.Moderation.valueOf(action.toUpperCase(Locale.ROOT));
                ArtworkStore.Result result = paint.moderate(sender, artwork, moderation);
                if (result == ArtworkStore.Result.SAVED) paint.lang().send(sender, "paint.moderated-" + action, "name", artwork.name, "artist", artwork.artistName);
                else paint.result(sender, result);
            }
        }
    }

    private static void list(PaintFeature paint, CommandSender sender, UUID artist, String name) {
        List<Artwork> own = paint.store.byArtist(artist);
        paint.lang().send(sender, "paint.list-head", "player", name, "count", own.size());
        for (Artwork a : own) line(paint, sender, a);
    }

    private static void line(PaintFeature paint, CommandSender sender, Artwork a) {
        paint.lang().send(sender, "paint.list-line", "id", a.shortId(), "name", a.name, "artist", a.artistName, "count", a.reports.size(),
                "state", paint.lang().plain(sender, a.hidden ? "paint.state-hidden" : a.locked ? "paint.state-locked"
                        : paint.approval() && !a.approved ? "paint.state-pending" : "paint.state-visible"));
    }

    private static void info(PaintFeature paint, CommandSender sender, Artwork a) {
        line(paint, sender, a);
        paint.lang().send(sender, "paint.info-map", "map", a.mapId, "copies", paint.lang().plain(sender, a.copyAllowed ? "paint.copies-short-on" : "paint.copies-short-off"));
        for (Artwork.Report r : a.reports.values())
            paint.lang().send(sender, "paint.menu-report-line", "reporter", r.reporterName(), "reason", r.reason().isEmpty() ? "-" : r.reason());
    }
}
