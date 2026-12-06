package at.esoren.vystormgallery;

import java.util.UUID;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;

/** Use the nearest visible hit, allowing one sixteenth of a block at painting edges. */
final class PaintingSight {
    private PaintingSight() {}

    static Painting target(Player player, Location eye, double reach) {
        var direct = eye.getWorld().rayTrace(eye, eye.getDirection(), reach, FluidCollisionMode.NEVER, true,
                0, entity -> !entity.equals(player));
        if (direct != null && direct.getHitEntity() != null)
            return direct.getHitEntity() instanceof Painting painting ? painting : null;
        var hit = eye.getWorld().rayTrace(eye, eye.getDirection(), reach, FluidCollisionMode.NEVER, true,
                1.0 / 16, entity -> !entity.equals(player));
        return hit != null && hit.getHitEntity() instanceof Painting painting ? painting : null;
    }

    static boolean hits(Player player, Painting painting, double reach) {
        Location eye = player.getEyeLocation();
        var box = painting.getBoundingBox().expand(1.0 / 16);
        var origin = eye.toVector();
        if (!box.contains(origin) && box.rayTrace(origin, eye.getDirection(), reach) == null) return false;
        // A server can configure a long reach. Never trace past the far side of this painting.
        var center = box.getCenter();
        double limit = origin.distance(center) + box.getMax().distance(center);
        return hits(player, eye, painting.getUniqueId(), Math.min(reach, limit));
    }

    static boolean hits(Player player, Location eye, UUID id, double reach) {
        Painting hit = target(player, eye, reach);
        return hit != null && hit.getUniqueId().equals(id);
    }
}
