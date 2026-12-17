package at.esoren.vystormgallery;

import at.esoren.vystormgallery.paint.PaintFeature;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;

/** Crafter blocks (1.21+) copy maps without a player: only artworks whose artist allows copies. */
public final class ModernCrafter implements Listener {
    private final PaintFeature paint;

    public ModernCrafter(PaintFeature paint) { this.paint = paint; }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent event) {
        if (paint.on() && !paint.mayAutoCraft(event.getResult())) event.setCancelled(true);
    }
}
