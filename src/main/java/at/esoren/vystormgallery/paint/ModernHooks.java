package at.esoren.vystormgallery.paint;

import Vystorm.vystorm_core.compat.ServerCompatInterface;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

/**
 * Listeners for events only newer servers have; their classes are loaded only when the event exists.
 * <p>
 * Server thread only.
 */
final class ModernHooks {
    private ModernHooks() {}

    /** The crafter block (Minecraft 1.21+, {@code CrafterCraftEvent}): no automatic copies of artworks against the artist's rule. */
    static void crafter(Plugin plugin, PaintFeature paint, ServerCompatInterface server) {
        if (!server.hasClass("org.bukkit.event.block.CrafterCraftEvent")) return;
        try {
            Listener listener = (Listener) Class.forName("at.esoren.vystormgallery.ModernCrafter").getConstructor(PaintFeature.class).newInstance(paint);
            plugin.getServer().getPluginManager().registerEvents(listener, plugin);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            plugin.getLogger().fine("Crafter guard not registered: " + unavailable);
        }
    }
}
