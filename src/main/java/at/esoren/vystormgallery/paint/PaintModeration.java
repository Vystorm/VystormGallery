package at.esoren.vystormgallery.paint;

import at.esoren.vystormgallery.GalleryPlugin;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.map.MapView;

/**
 * Reports and moderation of artworks: players report what they see, staff hide, lock, approve, dismiss, delete, ban
 * and preview; every staff action leaves one audit line in the console. {@link PaintFeature} keeps the entry points
 * menus, panels and commands call. Server thread only (on Folia the actor's thread).
 */
final class PaintModeration {
    private final PaintFeature paint;

    PaintModeration(PaintFeature paint) { this.paint = paint; }

    /** {@code /vgallery report [reason]} on the looked-at artwork. */
    Artwork reportable(Player p) {
        if (!paint.on() || !paint.reports() || !p.hasPermission(PaintFeature.PAINT) || paint.store.readOnly()) return null;
        Artwork target = targetArtwork(p);
        if (target == null || target.artist.equals(p.getUniqueId()) || target.reports.containsKey(p.getUniqueId())) return null;
        var shown = paint.maps.shown(target.id, p);
        return shown == ArtworkMaps.Shown.PICTURE || shown == ArtworkMaps.Shown.PUBLISHED ? target : null;
    }

    private Artwork targetArtwork(Player p) {
        return paint.core.compat().gameplay().getTargetEntity(p, 6) instanceof ItemFrame frame ? paint.artwork(frame) : null;
    }

    void askReport(Player p, Artwork target) {
        var lang = paint.lang;
        paint.core.dialogs().prompt(paint.plugin.owner, p, lang.plain(p, "qol.report", "name", target.name, "artist", target.artistName),
                lang.ref("qol.reason"), "", reason -> {
                    if (paint.reportable(p) == target) paint.report(p, reason); else lang.send(p, "paint.look-at-artwork");
                }, () -> paint.plugin.hub(p), who -> who.isOnline() && who.hasPermission(PaintFeature.PAINT) && paint.on() && paint.reports());
    }

    void report(Player player, String reason) {
        var lang = paint.lang;
        if (!paint.reports()) { lang.send(player, "feature-off"); return; }
        if (!player.hasPermission(PaintFeature.PAINT)) { lang.send(player, "denied"); return; }
        PaintFeature.Painter reporter = paint.painter(player);
        long now = PaintFeature.now();
        if (!PaintFeature.elapsed(now, reporter.reportedAt, 200)) { lang.send(player, "paint.report-wait", "seconds", (219 - (now - reporter.reportedAt)) / 20); return; }
        Artwork artwork = targetArtwork(player);
        if (artwork == null || paint.maps.shown(artwork.id, player) == ArtworkMaps.Shown.HIDDEN || paint.maps.shown(artwork.id, player) == ArtworkMaps.Shown.PENDING) { lang.send(player, "paint.look-at-artwork"); return; }
        paint.report(player, artwork, reason);
    }

    void report(Player player, Artwork artwork, String reason) {
        var store = paint.store;
        var lang = paint.lang;
        ArtworkStore.Result result = store.report(artwork, player.getUniqueId(), player.getName(), reason, System.currentTimeMillis(), paint.maps.shown(artwork.id, player) == ArtworkMaps.Shown.PUBLISHED);
        if (result == ArtworkStore.Result.PENDING) {
            store.pendingActions.add("REPORT " + artwork.id + " · " + player.getName());
            paint.painter(player).reportedAt = PaintFeature.now();
        }
        if (result != ArtworkStore.Result.SAVED) { lang.send(player, result == ArtworkStore.Result.DUPLICATE ? "paint.report-duplicate" : "paint.result-" + result.name().toLowerCase(Locale.ROOT).replace('_', '-'), "max", store.perPlayer(), "total", store.total()); return; }
        paint.painter(player).reportedAt = PaintFeature.now();
        lang.send(player, "paint.reported", "name", artwork.name);
        if (artwork.reports.size() > 1) return;
        paint.plugin.owner.getLogger().info("Artwork report: " + player.getName() + " reported " + artwork.shortId() + " \"" + artwork.name + "\" by "
                + artwork.artistName + (reason == null || reason.isBlank() ? "" : ": " + reason.strip()) + " (" + artwork.reports.size() + " reports)");
        int reports = artwork.reports.size();
        GalleryPlugin.eachPlayer(paint.plugin, online -> { // each on his own thread (Folia)
            if (paint.moderator(online)) lang.send(online, "paint.report-notice", "name", artwork.name, "artist", artwork.artistName,
                    "reporter", player.getName(), "count", reports, "id", artwork.shortId());
        });
    }

    void confirmDeletion(Player p, Artwork artwork) {
        var lang = paint.lang;
        paint.core.dialogs().confirm(paint.plugin.owner, p, lang.ref("paint.menu-delete"), lang.plain(p, "qol.delete", "name", artwork.name, "artist", artwork.artistName, "id", artwork.id),
                () -> { if (paint.on() && paint.moderator(p) && paint.store.get(artwork.id) == artwork) PaintCommands.apply(paint, p, artwork, PaintFeature.Moderation.DELETE); },
                () -> {}, who -> who.isOnline() && paint.on() && paint.moderator(who) && who.hasPermission("vystormgallery.use"));
    }

    /** A staff action on an artwork; one audit line in the console for each. */
    ArtworkStore.Result moderate(CommandSender actor, Artwork artwork, PaintFeature.Moderation action) {
        var store = paint.store;
        var maps = paint.maps;
        if (!paint.moderator(actor)) return ArtworkStore.Result.BANNED;
        if (store.readOnly()) return ArtworkStore.Result.UNAVAILABLE;
        if (artwork == null || store.get(artwork.id) != artwork) return ArtworkStore.Result.MISSING;
        int map = artwork.mapId;
        ArtworkStore.Result result;
        switch (action) {
            case HIDE, SHOW -> { artwork.hidden = action == PaintFeature.Moderation.HIDE; if (artwork.hidden) paint.endStrokesOn(artwork); result = store.flags(artwork); maps.reattach(artwork); }
            case LOCK, UNLOCK -> { artwork.locked = action == PaintFeature.Moderation.LOCK; if (artwork.locked) paint.endStrokesOn(artwork); result = store.flags(artwork); }
            case APPROVE -> {
                if (!artwork.submitted) return ArtworkStore.Result.INVALID;
                paint.endPens(artwork);
                if (!store.persistCurrent(artwork) || !store.publishPixels(artwork)) return ArtworkStore.Result.UNAVAILABLE;
                artwork.approved = true;
                result = store.flags(artwork);
                maps.reattach(artwork);
            }
            case DISMISS -> result = store.clearReports(artwork);
            default -> { paint.endStrokesOn(artwork); result = store.delete(artwork); if (result == ArtworkStore.Result.SAVED) maps.deleted(map); }
        }
        if (result == ArtworkStore.Result.PENDING) store.pendingActions.add(action + " " + artwork.id);
        if (result == ArtworkStore.Result.SAVED) audit(actor, action.name().toLowerCase(Locale.ROOT), artwork, null);
        return result;
    }

    ArtworkStore.Result ban(CommandSender actor, UUID player, String name, String reason) {
        if (!paint.moderator(actor)) return ArtworkStore.Result.BANNED;
        ArtworkStore.Result result = paint.store.ban(player, name, reason, actor.getName(), System.currentTimeMillis());
        if (result == ArtworkStore.Result.PENDING) paint.store.pendingActions.add("BAN " + player);
        if (result == ArtworkStore.Result.SAVED || result == ArtworkStore.Result.PENDING) {
            PaintFeature.Painter painter = paint.painters.get(player);
            if (painter != null) painter.pen.end();
            if (paint.screen != null) paint.screen.forget(player);
            paint.plugin.owner.getLogger().info("Artwork moderation: " + actor.getName() + " banned " + name + " from painting" + (reason == null || reason.isBlank() ? "" : ": " + reason.strip()));
            Player online = Bukkit.getPlayer(player);
            if (online != null) paint.lang.send(online, "paint.banned", "reason", reason == null || reason.isBlank() ? "-" : reason.strip());
        }
        return result;
    }

    ArtworkStore.Result unban(CommandSender actor, UUID player, String name) {
        if (!paint.moderator(actor)) return ArtworkStore.Result.BANNED;
        ArtworkStore.Result result = paint.store.unban(player);
        if (result == ArtworkStore.Result.PENDING) paint.store.pendingActions.add("UNBAN " + player);
        if (result == ArtworkStore.Result.SAVED) paint.plugin.owner.getLogger().info("Artwork moderation: " + actor.getName() + " lifted the painting ban of " + name);
        return result;
    }

    private void audit(CommandSender actor, String action, Artwork artwork, String detail) {
        paint.plugin.owner.getLogger().info("Artwork moderation: " + actor.getName() + " " + action + " " + artwork.id + " \"" + artwork.name
                + "\" by " + artwork.artistName + (detail == null ? "" : " (" + detail + ")"));
    }

    /** Gives a moderator the preview map showing the chosen artwork (also hidden or pending ones), only to them. */
    void preview(Player moderatorPlayer, Artwork artwork, UUID reporter) {
        if (!paint.moderator(moderatorPlayer) || artwork == null) return;
        paint.store.pixels(artwork);
        MapView view = paint.maps.previewView(moderatorPlayer.getWorld());
        paint.maps.preview(moderatorPlayer, artwork, reporter);
        boolean has = false;
        for (ItemStack item : moderatorPlayer.getInventory().getContents()) if (PaintItems.mapId(item) == view.getId()) has = true;
        if (!has) {
            if (!paint.roomFor(moderatorPlayer, 1)) { paint.menus.reviewDetail(moderatorPlayer, artwork.id, false); return; }
            moderatorPlayer.getInventory().addItem(paint.items.preview(moderatorPlayer, view));
        }
        moderatorPlayer.sendMap(view);
        paint.lang.send(moderatorPlayer, "paint.preview-shown", "name", artwork.name, "artist", artwork.artistName);
        paint.core.compat().platform().sendMessage(moderatorPlayer, Component.text("/vgallery artworks review " + artwork.id).clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/vgallery artworks review " + artwork.id)));
    }

    /** A player for a ban: an online name, a known artist name or a UUID; never a lookup over the network. */
    Map.Entry<UUID, String> player(String name) {
        if (name == null || name.isBlank()) return null;
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return Map.entry(online.getUniqueId(), online.getName());
        for (Artwork artwork : paint.store.all()) if (artwork.artistName.equalsIgnoreCase(name)) return Map.entry(artwork.artist, artwork.artistName);
        for (ArtworkStore.Ban ban : paint.store.bans()) if (ban.name().equalsIgnoreCase(name)) return Map.entry(ban.player(), ban.name());
        try { UUID id = UUID.fromString(name); return Map.entry(id, name); } catch (IllegalArgumentException notAnId) { return null; }
    }
}
