package at.esoren.vystormgallery.paint;

import Vystorm.vystorm_core._coreMethods.eventRegulator.ProtectionProbe;
import at.esoren.vystormgallery.Cycle;
import at.esoren.vystormgallery.Feature;
import at.esoren.vystormgallery.GalleryFlags;
import at.esoren.vystormgallery.GalleryPlugin;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * The easel's input: brush clicks and swings on artwork frames, the mouse wheel for tools, a blank map put into a
 * frame and a painter leaving. {@link PaintFeature} keeps the painters and the registered handlers, which call these.
 * Server thread only (on Folia the painter's thread).
 */
final class PaintInput {
    private final PaintFeature paint;

    PaintInput(PaintFeature paint) { this.paint = paint; }

    /** Right click with the brush in the main hand (entity, block or air). Returns true when it was taken for painting. */
    boolean rightClick(Player player, Cancellable event) {
        PaintFeature.Painter painter = paint.painter(player);
        long nanos = System.nanoTime();
        if (player.isSneaking()) {
            if (event != null) event.setCancelled(true);
            if (PaintFeature.elapsed(nanos, painter.lastInputNanos, 150_000_000L)) {
                painter.lastInputNanos = nanos;
                painter.pen.end();
                PaintFeature.Hit hit = paint.look(player, painter, null);
                paint.menus.openTools(player, hit == null ? painter.current : hit.artwork());
            }
            return true;
        }
        PaintFeature.Hit hit = paint.look(player, painter, null);
        if (hit == null) {
            long tick = PaintFeature.now();
            if (!painter.pen.down() && PaintFeature.elapsed(tick, painter.lastMiss, 200)) paint.status(player, painter, true);
            painter.lastMiss = tick;
            return false;
        }
        Location at = hit.frame().getLocation();
        if (!paint.plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, at)) { painter.pen.end(); return true; }
        painter.strokeLocation = at;
        if (event != null) event.setCancelled(true);
        painter.lastInputNanos = nanos;
        String refused = paint.refusal(player, hit.artwork());
        if (refused != null) { refuse(player, painter, refused); return true; }
        paint.store.pixels(hit.artwork());
        boolean starting = !painter.pen.down();
        boolean picking = painter.brush.tool() == PaintTool.PICKER;
        painter.pen.press(PaintFeature.now(), hit.artwork(), hit.point());
        if (picking) paint.items.gesture(player, player.getInventory().getItemInMainHand(), painter.brush.tool());
        paint.painting(painter, hit.artwork());
        paint.activate(painter);
        if (starting) paint.status(player, painter, false);
        paint.flush(player, painter, false);
        return true;
    }

    /** Left click (attack on the frame, swing or left-click on the wall behind). */
    boolean leftClick(Player player, Cancellable event) {
        PaintFeature.Painter painter = paint.painter(player);
        long nanos = System.nanoTime();
        if (!PaintFeature.elapsed(nanos, painter.lastInputNanos, 30_000_000L)) { if (event != null) event.setCancelled(true); return true; } // the swing of the same click
        PaintFeature.Hit hit = paint.look(player, painter, null);
        if (hit == null) return false;
        if (!paint.plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, hit.frame().getLocation())) { painter.pen.end(); return true; }
        if (event != null) event.setCancelled(true);
        painter.lastInputNanos = nanos;
        String refused = paint.refusal(player, hit.artwork());
        if (refused != null) { refuse(player, painter, refused); return true; }
        paint.store.pixels(hit.artwork());
        if (player.isSneaking()) { paint.editHistory(player, hit.artwork(), true); return true; }
        PaintTool before = painter.brush.tool();
        painter.pen.click(hit.artwork(), hit.point());
        paint.painting(painter, hit.artwork());
        paint.activate(painter);
        if (before.shape()) paint.actionBar(player, paint.lang.component(player, before.key() + "-desc"));
        if (before == PaintTool.PICKER) {
            paint.items.gesture(player, player.getInventory().getItemInMainHand(), painter.brush.tool());
            paint.status(player, painter, false);
        }
        paint.flush(player, painter, false);
        return true;
    }

    private void refuse(Player player, PaintFeature.Painter painter, String key) {
        long now = PaintFeature.now();
        if (!PaintFeature.elapsed(now, painter.refusedAt, 20)) return;
        painter.refusedAt = now;
        var ban = paint.store.ban(player.getUniqueId());
        try { paint.actionBar(player, paint.lang.component(player, key, "reason", ban == null || ban.reason().isEmpty() ? "-" : ban.reason())); }
        catch (RuntimeException failure) { paint.plugin.owner.getLogger().log(Level.FINE, "Refusal not shown", failure); }
    }

    /** A placement needs a live click. Brush clicks also handle events cancelled to protect an artwork from rotation. */
    void onFrameClick(PlayerInteractEntityEvent event) {
        if (event instanceof ProtectionProbe || !(event.getRightClicked() instanceof ItemFrame frame) || !paint.on()) return;
        Player player = event.getPlayer();
        if (!event.isCancelled() && GalleryPlugin.enabled(paint.plugin, Feature.PAINT_FRAME_MAP)) {
            EquipmentSlot hand = event.getHand();
            ItemStack held = player.getInventory().getItem(hand);
            if (held != null && held.getType() == Material.MAP && frame.getItem().getType() == Material.AIR) {
                placeCanvas(event, frame, held);
                return;
            }
        }
        if (!paint.items.isBrush(player.getInventory().getItemInMainHand())) return;
        Artwork artwork = paint.artwork(frame);
        if (artwork == null) return;
        if (!artwork.artist.equals(player.getUniqueId()) && !player.isSneaking()) return; // others: the frame behaves as usual
        if (event.getHand() != EquipmentSlot.HAND) {
            if (paint.plugin.flags.allowed(GalleryFlags.Key.PAINT_ARTWORKS, player, frame.getLocation())) event.setCancelled(true);
            return;
        }
        if (!paint.plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, frame.getLocation())) { paint.painter(player).pen.end(); return; }
        if (!paint.rightClick(player, event)) event.setCancelled(true);
    }

    private void placeCanvas(PlayerInteractEntityEvent event, ItemFrame frame, ItemStack held) {
        Player player = event.getPlayer();
        if (frame.isFixed() || player.getGameMode() == GameMode.SPECTATOR) return;
        event.setCancelled(true);
        EquipmentSlot hand = event.getHand();
        if (!paint.mayCreate(player) || !paint.plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, frame.getLocation())
                || !paint.plugin.mayInteract(player, frame)) return;
        PaintFeature.CreatedCanvas canvas = paint.createCanvas(player, null);
        if (canvas == null) return;
        frame.setItem(canvas.item());
        if (player.getGameMode() != GameMode.CREATIVE) {
            if (held.getAmount() == 1) player.getInventory().setItem(hand, null);
            else {
                held.setAmount(held.getAmount() - 1);
                player.getInventory().setItem(hand, held);
            }
        }
        paint.lang.send(player, "paint.created", "name", canvas.artwork().name);
        paint.lang.send(player, "paint.framed-hint");
    }

    /** Stage ACT, cancelled events too (air clicks arrive cancelled): brush clicks that aim at the player's artwork. */
    void onInteract(PlayerInteractEvent event) {
        if (!paint.on() || event.useItemInHand() == Event.Result.DENY && event.getAction() != Action.LEFT_CLICK_BLOCK && event.getAction() != Action.LEFT_CLICK_AIR) return;
        Player player = event.getPlayer();
        if (!paint.items.isBrush(player.getInventory().getItemInMainHand())) return;
        Action action = event.getAction();
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            // the off hand acts after the brush found nothing to do: never let it place or use something on a canvas
            PaintFeature.Painter painter = paint.painters.get(player.getUniqueId());
            PaintFeature.Hit hit = painter == null ? null : paint.look(player, painter, null);
            if (hit != null && paint.plugin.flags.allowed(GalleryFlags.Key.PAINT_ARTWORKS, player, hit.frame().getLocation())) event.setCancelled(true);
            return;
        }
        if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) paint.rightClick(player, event);
        else if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) paint.leftClick(player, event);
    }

    /** Stage ACT: the artist hits an artwork frame with the brush (one dot, the map stays in the frame). */
    void onFrameHit(EntityDamageEvent damage) {
        if (!(damage instanceof EntityDamageByEntityEvent event) || !(event.getEntity() instanceof ItemFrame frame) || !(event.getDamager() instanceof Player player) || !paint.on()) return;
        if (!paint.items.isBrush(player.getInventory().getItemInMainHand())) return;
        Artwork artwork = paint.artwork(frame);
        if (artwork == null || !artwork.artist.equals(player.getUniqueId())) return;
        if (!paint.plugin.flags.allowedOrTell(GalleryFlags.Key.PAINT_ARTWORKS, player, frame.getLocation())) { paint.painter(player).pen.end(); return; }
        event.setCancelled(true);
        paint.leftClick(player, null);
    }

    /** Swings: left clicks on fixed frames raise no damage event (LESSONS 2026-11-17). */
    void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING || !paint.on()) return;
        Player player = event.getPlayer();
        if (!paint.painters.containsKey(player.getUniqueId()) || !paint.items.isBrush(player.getInventory().getItemInMainHand())) return;
        paint.leftClick(player, null);
    }

    /** Sneak + mouse wheel with the brush: next or previous tool. Switching to the brush shows how to paint. */
    void onHeld(PlayerItemHeldEvent event) {
        if (!paint.on()) return;
        Player player = event.getPlayer();
        ItemStack before = player.getInventory().getItem(event.getPreviousSlot());
        if (player.isSneaking() && paint.items.isBrush(before)) {
            int direction = Cycle.scroll(event.getPreviousSlot(), event.getNewSlot());
            if (direction == 0) return;
            event.setCancelled(true);
            PaintFeature.Painter painter = paint.painter(player);
            painter.pen.end();
            painter.brush.tool(painter.brush.tool().step(direction));
            paint.items.gesture(player, before, painter.brush.tool());
            paint.status(player, painter, false);
            return;
        }
        if (paint.items.isBrush(player.getInventory().getItem(event.getNewSlot()))) {
            PaintFeature.Painter painter = paint.painter(player);
            paint.items.gesture(player, player.getInventory().getItem(event.getNewSlot()), painter.brush.tool());
            painter.statusAt = Long.MIN_VALUE;
            paint.status(player, painter, true);
        }
    }

    /** A painter leaves: brush settings saved, strokes ended, pixels written, menus forgotten. */
    void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (paint.screen != null) paint.screen.forget(id);
        PaintFeature.Painter painter = paint.painters.remove(id);
        paint.active.remove(id);
        paint.guard.blockedRecipes.remove(id);
        if (painter != null) {
            paint.saveBrush(event.getPlayer(), painter);
            painter.pen.end();
        }
        for (Artwork artwork : paint.store.byArtist(id)) paint.store.savePixels(artwork);
        paint.maps.forget(id);
        if (paint.panels != null) paint.panels.forget(id);
        paint.menus.forget(id);
    }
}
