package at.esoren.vystormgallery.paint;

import java.util.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /vgallery artworks [action]}: without an action the My artworks menu; the actions are for automation and
 * for staff, and every moderation action works from the console (an audit line is logged for each).
 * <p>
 * Server thread only (console or the sender's thread). Internal, not API: public only so that the gallery command tree in the root package can call it.
 */
public final class PaintCommands {
    static final List<String> PLAYER = List.of("new", "brush", "tools", "list", "submit");
    static final List<String> STAFF = List.of("review", "info", "hide", "show", "lock", "unlock", "approve", "dismiss", "delete", "ban", "unban", "bans", "restore");

    private PaintCommands() {}

    static List<String> suggest(PaintFeature paint, CommandSender sender, String prefix) {
        String typed = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        if (typed.contains(" ")) return List.of();
        List<String> options = new ArrayList<>();
        if (sender instanceof Player) options.addAll(PLAYER);
        if (paint == null || paint.moderator(sender)) options.addAll(STAFF);
        return options.stream().filter(a -> a.startsWith(typed)).toList();
    }

    public static List<String> complete(PaintFeature paint, CommandSender sender, String[] words, String prefix) {
        if (words.length <= 2) return suggest(paint, sender, prefix);
        if (paint == null || !paint.moderator(sender)) return List.of();
        String action = words[1].toLowerCase(Locale.ROOT);
        String typed = words[words.length - 1].toLowerCase(Locale.ROOT);
        if (words.length == 4 && action.equals("delete") && !(sender instanceof Player) && "confirm".startsWith(typed)) return List.of("confirm");
        if (words.length != 3) return List.of();
        java.util.stream.Stream<String> candidates = switch (action) {
            case "info", "hide", "show", "lock", "unlock", "approve", "dismiss", "delete" -> paint.store.all().stream().map(a -> a.id.toString());
            case "restore" -> paint.store.archived(typed).stream();
            case "unban" -> paint.store.bans().stream().map(ArtworkStore.Ban::name);
            case "ban" -> org.bukkit.Bukkit.getOnlinePlayers().stream().map(Player::getName);
            default -> java.util.stream.Stream.empty();
        };
        return candidates.filter(s -> s.toLowerCase(Locale.ROOT).startsWith(typed)).sorted().toList();
    }

    public static void run(PaintFeature paint, CommandSender sender, String input) {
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
                case "submit" -> {
                    Artwork a = args.length > 1 ? paint.store.find(args[1]) : paint.painter(player).current;
                    paint.result(player, paint.submit(player, a));
                }
                case "tools" -> paint.menus.openTools(player);
                default -> list(paint, sender, player.getUniqueId(), player.getName());
            }
            return;
        }
        if (!STAFF.contains(action)) { paint.lang().send(sender, "paint.usage"); return; }
        if (!paint.moderator(sender)) { paint.lang().send(sender, "denied"); return; }
        switch (action) {
            case "review" -> {
                if (paint.store.indexPending()) { paint.result(sender, ArtworkStore.Result.PENDING); for (String pending : paint.store.pendingActions) sender.sendMessage(pending); }
                if (player != null && args.length > 1) {
                    Artwork chosen = paint.store.find(args[1]);
                    if (chosen != null) paint.menus.reviewDetail(player, chosen.id, false);
                    else paint.result(player, ArtworkStore.Result.MISSING);
                } else if (player != null) paint.menus.openReview(player);
                else {
                    List<Artwork> works = paint.store.review();
                    int pages = Math.max(1, (works.size() + 19) / 20);
                    int page = 1;
                    if (args.length > 1) try { page = Math.clamp(Integer.parseInt(args[1]), 1, pages); }
                    catch (NumberFormatException invalid) { paint.lang().send(sender, "paint.usage"); return; }
                    paint.lang().send(sender, "paint.menu-review-title", "count", works.size());
                    if (works.isEmpty()) paint.lang().send(sender, "paint.menu-review-empty");
                    else {
                        paint.lang().send(sender, "paint.review-page", "page", page, "pages", pages);
                        for (Artwork a : works.subList((page - 1) * 20, Math.min(page * 20, works.size()))) line(paint, sender, a);
                    }
                }
            }
            case "restore" -> {
                try {
                    UUID id = UUID.fromString(args.length > 1 ? args[1] : "");
                    var result = paint.store.restore(id);
                    if (result == ArtworkStore.Result.SAVED) paint.maps.attach(paint.maps.view(paint.store.get(id)));
                    paint.result(sender, result);
                } catch (IllegalArgumentException invalid) { paint.result(sender, ArtworkStore.Result.INVALID); }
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
                if (moderation == PaintFeature.Moderation.DELETE) {
                    if (player != null) { paint.confirmDeletion(player, artwork); return; }
                    if (args.length != 3 || !args[2].equalsIgnoreCase("confirm") || !args[1].equalsIgnoreCase(artwork.id.toString())) {
                        paint.lang().send(sender, "qol.console-delete", "name", artwork.name, "artist", artwork.artistName, "id", artwork.id); return;
                    }
                }
                apply(paint, sender, artwork, moderation);
            }
        }
    }

    static void apply(PaintFeature paint, CommandSender sender, Artwork artwork, PaintFeature.Moderation moderation) {
        String action = moderation.name().toLowerCase(Locale.ROOT);
        ArtworkStore.Result result = paint.moderate(sender, artwork, moderation);
        if (result == ArtworkStore.Result.SAVED) paint.lang().send(sender, "paint.moderated-" + action, "name", artwork.name, "artist", artwork.artistName, "state", paint.lang().plain(sender, artwork.hidden ? "paint.state-hidden" : paint.approval() && !artwork.approved ? artwork.publishedSnapshot ? "paint.state-published-draft" : "paint.state-pending" : "paint.state-visible"));
        else paint.result(sender, result);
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
