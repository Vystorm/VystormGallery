package at.esoren.vystormgallery.paint;

import java.util.Arrays;

/**
 * A 128x128 canvas of map palette indices and the drawing operations of the paint tools. Pure Java, server thread only.
 * <p>
 * Every pixel that really changes is recorded in the open step (index, old and new colour packed into one int), so a
 * whole stroke undoes as one step and memory grows only with changed pixels. Changes also widen a dirty rectangle
 * that the map side takes to send only the changed part, and raise {@link #version()}.
 */
final class PaintCanvas {
    static final int SIZE = 128, PIXELS = SIZE * SIZE;

    private final byte[] pixels;
    private final byte background;
    private boolean mirror;
    private int version;
    private int minX = SIZE, minY = SIZE, maxX = -1, maxY = -1;
    private int[] step = new int[64];
    private int stepSize;
    private boolean recording;

    PaintCanvas(byte background) {
        this.background = PaintPalette.valid(background) ? background : PaintPalette.WHITE;
        pixels = new byte[PIXELS];
        Arrays.fill(pixels, this.background);
    }

    /** A canvas holding a copy of stored pixels (exactly {@link #PIXELS} long; invalid indices become the background). */
    PaintCanvas(byte[] stored, byte background) {
        this(background);
        if (stored == null || stored.length != PIXELS) throw new IllegalArgumentException("canvas needs " + PIXELS + " pixels");
        for (int i = 0; i < PIXELS; i++) pixels[i] = PaintPalette.valid(stored[i]) ? stored[i] : this.background;
    }

    byte background() { return background; }
    boolean mirror() { return mirror; }
    void mirror(boolean on) { mirror = on; }
    int version() { return version; }

    byte get(int x, int y) { return inside(x, y) ? pixels[y * SIZE + x] : background; }

    /** A copy of all pixels, row by row. */
    byte[] copy() { return pixels.clone(); }

    /** Read-only view for the renderer (never changed by the caller). */
    byte[] pixels() { return pixels; }

    static boolean inside(int x, int y) { return x >= 0 && y >= 0 && x < SIZE && y < SIZE; }

    // ---- steps (one undo step each) ----

    /** Starts recording a new step (an unfinished one is dropped from the record, its pixels stay). */
    void begin() { stepSize = 0; recording = true; }

    /** Ends the step; returns its changes (empty when nothing changed). */
    int[] end() {
        recording = false;
        int[] done = Arrays.copyOf(step, stepSize);
        stepSize = 0;
        if (step.length > 4096) step = new int[64]; // do not keep a big buffer around after a large step
        return done;
    }

    boolean open() { return recording; }

    /** Puts back the old colours of the open step and empties it (the preview of a line or rectangle). */
    void revertOpen() {
        for (int i = stepSize - 1; i >= 0; i--) {
            int change = step[i];
            write(index(change), oldColour(change));
        }
        stepSize = 0;
    }

    // ---- dirty rectangle ----

    /** The rectangle changed since the last call as {x, y, width, height}, or null when nothing changed. */
    int[] takeDirty() {
        if (maxX < 0) return null;
        int[] rect = {minX, minY, maxX - minX + 1, maxY - minY + 1};
        minX = SIZE; minY = SIZE; maxX = -1; maxY = -1;
        return rect;
    }

    // ---- drawing ----

    /** Sets one pixel (and its mirror pixel when mirror mode is on). */
    void set(int x, int y, byte colour) {
        plot(x, y, colour);
        if (mirror) plot(SIZE - 1 - x, y, colour);
    }

    /** A round stamp of the given diameter centred on the pixel. */
    void stamp(int x, int y, int diameter, byte colour) {
        for (int[] offset : Stamps.of(diameter)) set(x + offset[0], y + offset[1], colour);
    }

    /** A line of stamps from one pixel to another (Bresenham), so a fast pointer leaves no gaps. */
    void line(int x0, int y0, int x1, int y1, int diameter, byte colour) {
        int dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0), sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1, error = dx + dy;
        int x = x0, y = y0;
        for (int guard = 0; guard <= 2 * SIZE * 4; guard++) {
            stamp(x, y, diameter, colour);
            if (x == x1 && y == y1) return;
            int e2 = 2 * error;
            if (e2 >= dy) { error += dy; x += sx; }
            if (e2 <= dx) { error += dx; y += sy; }
        }
    }

    /** The outline (1 px) or the filled area of the rectangle between two corners. */
    void rectangle(int x0, int y0, int x1, int y1, boolean filled, byte colour) {
        int left = Math.max(0, Math.min(x0, x1)), right = Math.min(SIZE - 1, Math.max(x0, x1));
        int top = Math.max(0, Math.min(y0, y1)), bottom = Math.min(SIZE - 1, Math.max(y0, y1));
        if (left > right || top > bottom) return;
        for (int y = top; y <= bottom; y++)
            for (int x = left; x <= right; x++)
                if (filled || x == left || x == right || y == top || y == bottom) set(x, y, colour);
    }

    /**
     * Flood fill of the 4-connected area of the start pixel's colour, bounded by the canvas. With mirror mode the
     * mirrored start pixel is filled too. Returns the number of changed pixels.
     */
    int fill(int x, int y, byte colour) {
        if (!inside(x, y)) return 0;
        int changed = fillFrom(x, y, colour);
        if (mirror) changed += fillFrom(SIZE - 1 - x, y, colour);
        return changed;
    }

    private int fillFrom(int startX, int startY, byte colour) {
        byte target = pixels[startY * SIZE + startX];
        if (target == colour) return 0;
        int[] stack = new int[PIXELS];
        int top = 0, changed = 0;
        stack[top++] = startY * SIZE + startX;
        boolean[] seen = new boolean[PIXELS];
        seen[stack[0]] = true;
        while (top > 0) {
            int at = stack[--top];
            if (pixels[at] != target) continue;
            plotIndex(at, colour);
            changed++;
            int x = at % SIZE, y = at / SIZE;
            if (x > 0 && !seen[at - 1]) { seen[at - 1] = true; stack[top++] = at - 1; }
            if (x < SIZE - 1 && !seen[at + 1]) { seen[at + 1] = true; stack[top++] = at + 1; }
            if (y > 0 && !seen[at - SIZE]) { seen[at - SIZE] = true; stack[top++] = at - SIZE; }
            if (y < SIZE - 1 && !seen[at + SIZE]) { seen[at + SIZE] = true; stack[top++] = at + SIZE; }
        }
        return changed;
    }

    /** Every pixel back to the background colour (one undoable change when a step is open). */
    void clear() {
        for (int i = 0; i < PIXELS; i++) plotIndex(i, background);
    }

    /** Applies the changes of a step backwards (undo) or forwards (redo), without recording. */
    void apply(int[] changes, boolean backwards) {
        if (backwards) for (int i = changes.length - 1; i >= 0; i--) write(index(changes[i]), oldColour(changes[i]));
        else for (int change : changes) write(index(change), newColour(change));
    }

    // ---- internals ----

    private void plot(int x, int y, byte colour) {
        if (inside(x, y)) plotIndex(y * SIZE + x, colour);
    }

    private void plotIndex(int at, byte colour) {
        byte old = pixels[at];
        if (old == colour || !PaintPalette.valid(colour)) return;
        if (recording) {
            if (stepSize == step.length) step = Arrays.copyOf(step, step.length * 2);
            step[stepSize++] = pack(at, old, colour);
        }
        write(at, colour);
    }

    private void write(int at, byte colour) {
        if (pixels[at] == colour) return;
        pixels[at] = colour;
        int x = at % SIZE, y = at / SIZE;
        if (x < minX) minX = x;
        if (x > maxX) maxX = x;
        if (y < minY) minY = y;
        if (y > maxY) maxY = y;
        version++;
    }

    static int pack(int at, byte old, byte colour) { return (at << 16) | ((old & 0xFF) << 8) | (colour & 0xFF); }
    static int index(int change) { return change >>> 16; }
    static byte oldColour(int change) { return (byte) (change >>> 8); }
    static byte newColour(int change) { return (byte) change; }

    /** Round stamp shapes, built once per diameter. */
    static final class Stamps {
        private static final int[][][] CACHE = new int[16][][];

        private Stamps() {}

        static int[][] of(int diameter) {
            int d = Math.clamp(diameter, 1, CACHE.length - 1);
            int[][] known = CACHE[d];
            if (known != null) return known;
            java.util.List<int[]> offsets = new java.util.ArrayList<>();
            double radius = d / 2.0, limit = radius * radius - 0.5;
            int from = -(d - 1) / 2, to = d / 2;
            for (int dy = from; dy <= to; dy++)
                for (int dx = from; dx <= to; dx++)
                    if ((dx == 0 && dy == 0) || dx * dx + dy * dy <= limit) offsets.add(new int[]{dx, dy});
            int[][] shape = offsets.toArray(new int[0][]);
            CACHE[d] = shape;
            return shape;
        }
    }
}
