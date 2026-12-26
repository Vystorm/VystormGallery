package at.esoren.vystormgallery.paint;

import java.util.Set;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Protects artworks: only the artist and staff take one out of its frame or turn it, explosions never break the frame,
 * and copies (crafting grid, cartography table, crafter) only when the artist allows them. {@link PaintFeature} keeps
 * the registered handlers, which call these. Server thread only (on Folia the thread of the frame or crafter).
 */
final class ArtworkGuard {
    private final PaintFeature paint;
    /** Crafters who were already told that a copy is refused (one action bar per attempt). */
    final Set<UUID> blockedRecipes = java.util.concurrent.ConcurrentHashMap.newKeySet();

    ArtworkGuard(PaintFeature paint) { this.paint = paint; }

    private boolean mayRemove(Entity actor, Artwork artwork) {
        if (actor instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) actor = shooter;
        return actor instanceof Player player && (artwork.artist.equals(player.getUniqueId()) || paint.moderator(player));
    }

    /** Stage PROTECT: only the artist and staff take an artwork out of its frame; explosions and mobs never do. */
    void protectFrame(EntityDamageEvent event) {
        if (!paint.protectFrames() || !(event.getEntity() instanceof ItemFrame frame)) return;
        Artwork artwork = paint.artwork(frame);
        if (artwork == null) return;
        Entity actor = event instanceof EntityDamageByEntityEvent byEntity ? byEntity.getDamager() : null;
        if (actor != null && mayRemove(actor, artwork)) return;
        event.setCancelled(true);
        if (actor instanceof Player player) paint.actionBar(player, paint.lang.component(player, "paint.frame-protected", "artist", artwork.artistName));
    }

    /**
     * Stage PROTECT: only the artist and staff turn an artwork in its frame (the artist's brush is handled at ACT).
     * A protection probe of Core (another plugin asking whether the player may use the frame) gets the same answer,
     * without the action bar line: it is no real click. Gallery itself probes only empty frames.
     */
    void protectRotation(PlayerInteractEntityEvent event) {
        if (!paint.protectFrames() || !(event.getRightClicked() instanceof ItemFrame frame)) return;
        Artwork artwork = paint.artwork(frame);
        if (artwork == null || artwork.artist.equals(event.getPlayer().getUniqueId()) || paint.moderator(event.getPlayer())) return;
        if (paint.items.isBrush(event.getPlayer().getInventory().getItemInMainHand()) && event.getPlayer().isSneaking()) return; // opens the own tools at ACT
        event.setCancelled(true);
        if (event instanceof Vystorm.vystorm_core._coreMethods.eventRegulator.ProtectionProbe) return;
        paint.actionBar(event.getPlayer(), paint.lang.component(event.getPlayer(), "paint.frame-protected", "artist", artwork.artistName));
    }

    /** Stage PROTECT: the frame of an artwork does not break by explosions or other players; a missing wall still drops it. */
    void protectBreak(HangingBreakEvent event) {
        if (!paint.protectFrames() || !(event.getEntity() instanceof ItemFrame frame)) return;
        Artwork artwork = paint.artwork(frame);
        if (artwork == null) return;
        if (event.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION) { event.setCancelled(true); return; }
        if (!(event instanceof HangingBreakByEntityEvent byEntity) || byEntity.getRemover() == null) {
            // Let the server drop the original frame contents when its support is removed.
            return;
        }
        if (mayRemove(byEntity.getRemover(), artwork)) return;
        event.setCancelled(true);
        Entity remover = byEntity.getRemover();
        if (remover instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) remover = shooter;
        if (remover instanceof Player player) paint.actionBar(player, paint.lang.component(player, "paint.frame-protected", "artist", artwork.artistName));
    }

    /**
     * Whether a crafting grid may turn an artwork map into something: only plain copies (filled map + empty maps),
     * and only by the artist or when the artist allows copies. Zooming (paper) would make a new map without the picture.
     */
    boolean mayCraft(ItemStack[] matrix, Player crafter) {
        Artwork artwork = null;
        boolean emptyMap = false, other = false;
        for (ItemStack item : matrix) {
            if (item == null || item.getType() == Material.AIR) continue;
            Artwork found = paint.artwork(item);
            if (found != null) artwork = found;
            else if (item.getType() == Material.MAP) emptyMap = true;
            else other = true;
        }
        if (artwork == null) return true;
        if (other || !emptyMap) return false;
        return artwork.copyAllowed || crafter != null && (artwork.artist.equals(crafter.getUniqueId()) || paint.moderator(crafter));
    }

    /** The prepared result of a crafting grid (Bukkit listener in {@link PaintFeature#onPrepareCraft}). */
    void onPrepareCraft(PrepareItemCraftEvent event) {
        if (!paint.on()) return;
        Player crafter = null; // not event.getView(): InventoryView changed from class to interface after 1.20.6
        for (org.bukkit.entity.HumanEntity viewer : event.getInventory().getViewers()) if (viewer instanceof Player p) { crafter = p; break; }
        if (event.getInventory().getResult() != null && !paint.mayCraft(event.getInventory().getMatrix(), crafter)) {
            event.getInventory().setResult(null);
            if (crafter != null && blockedRecipes.add(crafter.getUniqueId())) paint.actionBar(crafter, paint.lang.component(crafter, "paint.copy-refused"));
        } else if (crafter != null) blockedRecipes.remove(crafter.getUniqueId());
    }

    /** Stage PROTECT: the same rule when the result is taken (another plugin may have put a result back). */
    void onCraft(CraftItemEvent event) {
        if (!paint.on()) return;
        Player crafter = event.getWhoClicked() instanceof Player p ? p : null;
        if (!paint.mayCraft(event.getInventory().getMatrix(), crafter)) event.setCancelled(true);
    }

    /**
     * Stage PROTECT: the cartography table. Taking its result with an artwork in the map slot is allowed only for a
     * copy (empty map in the second slot) by the artist or when copies are allowed; locking and zooming make new maps.
     * Spigot fires no prepare event for this table, so the click on the result slot is what is checked.
     */
    void onCartography(InventoryClickEvent event) {
        if (!paint.on()) return;
        Inventory top = paint.core.compat().inventory().top(event.getView());
        if (top == null || top.getType() != InventoryType.CARTOGRAPHY || event.getRawSlot() != 2) return;
        Player clicker = event.getWhoClicked() instanceof Player p ? p : null;
        String refused = paint.cartography(top.getItem(0), top.getItem(1), clicker);
        if (refused == null) return;
        event.setCancelled(true);
        if (clicker != null) paint.actionBar(clicker, paint.lang.component(clicker, refused));
    }

    /** Null when the cartography table may hand out its result, else the language key of the refusal. */
    String cartography(ItemStack map, ItemStack second, Player clicker) {
        Artwork artwork = paint.artwork(map);
        if (artwork == null) return null;
        boolean copy = second != null && second.getType() == Material.MAP;
        if (!copy) return "paint.cartography-refused";
        return artwork.copyAllowed || clicker != null && (artwork.artist.equals(clicker.getUniqueId()) || paint.moderator(clicker)) ? null : "paint.copy-refused";
    }

    /** The crafter block (1.21+): automatic copies only when the artist allows copies. */
    boolean mayAutoCraft(ItemStack result) {
        Artwork artwork = paint.artwork(result);
        return artwork == null || artwork.copyAllowed && result.getAmount() >= 2; // a copy gives two or more maps, zooming one
    }
}
