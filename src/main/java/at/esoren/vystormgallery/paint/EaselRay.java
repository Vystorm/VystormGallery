package at.esoren.vystormgallery.paint;

/**
 * Which map pixel a player looks at on a map in an item frame. Pure Java.
 * <p>
 * The geometry follows the client's item frame renderer (ItemFrameRenderer of the 26.3 client): the map lies in the
 * block the frame occupies, parallel to the face it hangs on, {@code 1/16 + 1.01/128} blocks in front of that face for a
 * visible frame and {@code 1.01/128} for an invisible one; it covers the whole block face; a frame holding a map turns
 * it in steps of 90 degrees clockwise ({@code rotation % 4}). At rotation 0 map pixel x runs along {@link Face#right}
 * and pixel y against {@link Face#up}.
 */
final class EaselRay {
    private EaselRay() {}

    /** The direction an item frame faces (its front), with the two in-plane axes as seen by a viewer in front of it. */
    enum Face {
        SOUTH(0, 0, 1, 1, 0, 0, 0, 1, 0),
        NORTH(0, 0, -1, -1, 0, 0, 0, 1, 0),
        WEST(-1, 0, 0, 0, 0, 1, 0, 1, 0),
        EAST(1, 0, 0, 0, 0, -1, 0, 1, 0),
        UP(0, 1, 0, 1, 0, 0, 0, 0, -1),
        DOWN(0, -1, 0, 1, 0, 0, 0, 0, 1);

        final int nx, ny, nz, rx, ry, rz, ux, uy, uz;

        Face(int nx, int ny, int nz, int rx, int ry, int rz, int ux, int uy, int uz) {
            this.nx = nx; this.ny = ny; this.nz = nz; this.rx = rx; this.ry = ry; this.rz = rz; this.ux = ux; this.uy = uy; this.uz = uz;
        }

        static Face of(String blockFace) {
            try { return valueOf(blockFace); } catch (IllegalArgumentException | NullPointerException other) { return null; }
        }
    }

    /** A frame: the block it occupies, where it faces, its item rotation (0..7) and whether the frame itself is invisible. */
    record Frame(int blockX, int blockY, int blockZ, Face face, int rotation, boolean invisible) {}

    static final double VISIBLE_OFFSET = 0.0625 + 1.01 / 128, INVISIBLE_OFFSET = 1.01 / 128;

    /**
     * The pixel under the ray as {@code y * 128 + x}, or {@link EaselPen#NONE} when the ray misses the map, comes from
     * behind it or the map is further than {@code reach} blocks from the eye.
     */
    static int pixel(double eyeX, double eyeY, double eyeZ, double dirX, double dirY, double dirZ, Frame frame, double reach) {
        Face f = frame.face();
        if (f == null) return EaselPen.NONE;
        double offset = (frame.invisible() ? INVISIBLE_OFFSET : VISIBLE_OFFSET) - 0.5;
        double cx = frame.blockX() + 0.5 + f.nx * offset, cy = frame.blockY() + 0.5 + f.ny * offset, cz = frame.blockZ() + 0.5 + f.nz * offset;
        double facing = dirX * f.nx + dirY * f.ny + dirZ * f.nz;
        if (facing >= -1e-9) return EaselPen.NONE; // parallel or looking at the back
        double t = ((cx - eyeX) * f.nx + (cy - eyeY) * f.ny + (cz - eyeZ) * f.nz) / facing;
        double length = Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
        if (t <= 0 || t * length > reach) return EaselPen.NONE;
        double hx = eyeX + t * dirX - cx, hy = eyeY + t * dirY - cy, hz = eyeZ + t * dirZ - cz;
        double s = hx * f.rx + hy * f.ry + hz * f.rz, u = hx * f.ux + hy * f.uy + hz * f.uz;
        double mx, my;
        switch (Math.floorMod(frame.rotation(), 4)) {
            case 1 -> { mx = -u; my = -s; }
            case 2 -> { mx = -s; my = u; }
            case 3 -> { mx = u; my = s; }
            default -> { mx = s; my = -u; }
        }
        int px = (int) Math.floor(mx * 128 + 64), py = (int) Math.floor(my * 128 + 64);
        return EaselPen.point(px, py);
    }

    /** The look direction of a yaw and pitch in degrees, as Minecraft computes it. */
    static double[] direction(float yaw, float pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        return new double[]{-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p)};
    }
}
