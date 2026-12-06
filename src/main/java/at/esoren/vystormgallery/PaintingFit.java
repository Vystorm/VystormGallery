package at.esoren.vystormgallery;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Painting;
import org.bukkit.util.BoundingBox;

/** Read the wall once per distinct motif size without changing the displayed art. */
final class PaintingFit {
    private record Size(int width, int height) {}

    static List<Cycle.Variant> fitting(Painting painting, List<Cycle.Variant> candidates) {
        Cycle.Variant current = GalleryPlugin.variant(painting.getArt());
        Map<Size, Boolean> fits = new HashMap<>();
        fits.put(new Size(current.width(), current.height()), true);
        return candidates.stream().filter(v -> fits.computeIfAbsent(new Size(v.width(), v.height()),
                size -> fits(painting, current, size))).toList();
    }

    private static boolean fits(Painting painting, Cycle.Variant current, Size size) {
        var world = painting.getWorld();
        var back = painting.getAttachedFace();
        var box = footprint(painting.getBoundingBox(), back, current.width(), current.height(), size.width, size.height);
        for (int x = (int) Math.floor(box.getMinX()); x < box.getMaxX(); x++) {
            for (int z = (int) Math.floor(box.getMinZ()); z < box.getMaxZ(); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)
                        || !world.isChunkLoaded((x + back.getModX()) >> 4, (z + back.getModZ()) >> 4)) return false;
                for (int y = (int) Math.floor(box.getMinY()); y < box.getMaxY(); y++) {
                    if (y < world.getMinHeight() || y >= world.getMaxHeight()) return false;
                    Block front = world.getBlockAt(x, y, z);
                    Block support = front.getRelative(back);
                    if (!supports(support) || front.getCollisionShape().overlaps(box.clone().shift(-x, -y, -z))) return false;
                }
            }
        }
        return world.getNearbyEntities(box, e -> e instanceof Hanging && !e.equals(painting)).isEmpty();
    }

    private static boolean supports(Block block) {
        Material type = block.getType();
        if (type == Material.REPEATER || type == Material.COMPARATOR) return true;
        try { return block.isSolid(); }
        catch (LinkageError older) { return type.isSolid(); }
    }

    static BoundingBox footprint(BoundingBox old, BlockFace back, int oldWidth, int oldHeight, int width, int height) {
        // Even dimensions are centred half a block up and counterclockwise from the attachment.
        double along = ((oldWidth & 1) - (width & 1)) * 0.5;
        var center = old.getCenter().add(new org.bukkit.util.Vector(-back.getModZ() * along,
                ((oldHeight & 1) - (height & 1)) * 0.5, back.getModX() * along));
        return BoundingBox.of(center, back.getModX() == 0 ? width * 0.5 : old.getWidthX() * 0.5,
                height * 0.5, back.getModZ() == 0 ? width * 0.5 : old.getWidthZ() * 0.5);
    }
}
