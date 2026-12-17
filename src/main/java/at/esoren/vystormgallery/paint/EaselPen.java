package at.esoren.vystormgallery.paint;

/**
 * Turns the inputs a server gets from a player into strokes. Pure Java, server thread only.
 * <p>
 * A Minecraft client repeats a held right button every 4 ticks (Minecraft.rightClickDelay = 4 in the 26.3 client),
 * and the server sees no release. So the pen goes down with the first right click, and every tick the pixel under the
 * pointer is sampled ({@link #tick}). Samples up to {@code repeat} ticks after the last click are painted at once
 * (joined to the previous one by a line, so fast looks leave no gaps). Later samples are held back: the next click
 * paints them, and when no click comes within {@code hold} ticks the pen is up, the held-back samples are dropped and
 * the stroke ends as one undo step. The painted tail after a release is therefore at most {@code repeat} ticks.
 * <p>
 * Points are packed as {@code y * 128 + x}; {@link #NONE} means the pointer is not on this artwork.
 */
final class EaselPen {
    static final int NONE = -1;

    /** The artwork a stroke paints on. */
    interface Target {
        PaintCanvas canvas();
        PaintHistory history();
        /** Called after a step was recorded (the artwork is now unsaved). */
        default void changed() { }
    }

    private final PaintBrush brush;
    private final int repeat, hold;
    private Target target;
    private boolean down, acted, picked;
    private long lastPress;
    private int last = NONE, anchor = NONE;
    private final int[] pending = new int[32];
    private int pendingCount;

    EaselPen(PaintBrush brush, int repeatTicks, int holdTicks) {
        this.brush = brush;
        repeat = Math.max(1, repeatTicks);
        hold = Math.max(repeat + 1, holdTicks);
    }

    boolean down() { return down; }
    Target target() { return target; }

    static int point(int x, int y) { return PaintCanvas.inside(x, y) ? y * PaintCanvas.SIZE + x : NONE; }
    static int x(int point) { return point % PaintCanvas.SIZE; }
    static int y(int point) { return point / PaintCanvas.SIZE; }

    /**
     * A right click (first press or a repeat of the held button) with the pointer on {@code point} of {@code on}.
     * A press on another artwork than the stroke's ends that stroke and starts a new one there.
     */
    void press(long tick, Target on, int point) {
        if (on == null) return;
        if (down && picked && tick - lastPress <= hold) { lastPress = tick; return; }
        if (down && (on != target || tick - lastPress > hold)) end();
        if (!down) {
            down = true;
            target = on;
            acted = false;
            picked = false;
            last = NONE;
            anchor = NONE;
            pendingCount = 0;
            target.canvas().mirror(brush.mirror());
            target.canvas().begin();
        } else {
            for (int i = 0; i < pendingCount; i++) apply(pending[i]);
            pendingCount = 0;
        }
        lastPress = tick;
        apply(point);
    }

    /** The pixel under the pointer this tick ({@link #NONE} when it is off the stroke's artwork). */
    void tick(long tick, int point) {
        if (!down) return;
        long age = tick - lastPress;
        if (age <= repeat) apply(point);
        else if (age <= hold) { if (pendingCount < pending.length) pending[pendingCount++] = point; }
        else end();
    }

    /** No sample this tick (a front end without a pointer between clicks): only ends the stroke after the hold window. */
    void idle(long tick) {
        if (down && tick - lastPress > hold) end();
    }

    /** A left click: one dot with the stroke tools, a fill or a picked colour; nothing for the shape tools. */
    void click(Target on, int point) {
        if (on == null || point == NONE) return;
        if (down) end();
        PaintTool tool = brush.tool();
        PaintCanvas canvas = on.canvas();
        if (tool == PaintTool.PICKER) { brush.picked(canvas.get(x(point), y(point))); return; }
        if (tool.shape()) return;
        canvas.mirror(brush.mirror());
        canvas.begin();
        if (tool == PaintTool.FILL) canvas.fill(x(point), y(point), brush.colour());
        else canvas.stamp(x(point), y(point), tool.size, brush.paintColour(canvas.background()));
        finish(on, canvas.end());
    }

    /** Ends the stroke now (pen up, player left, artwork closed); held-back samples are dropped. */
    void end() {
        if (!down) return;
        down = false;
        pendingCount = 0;
        Target done = target;
        target = null;
        finish(done, done.canvas().end());
        last = NONE;
        anchor = NONE;
    }

    private void finish(Target on, int[] step) {
        if (step.length == 0) return;
        on.history().push(step);
        on.changed();
    }

    private void apply(int point) {
        if (picked) return;
        PaintTool tool = brush.tool();
        PaintCanvas canvas = target.canvas();
        if (tool.strokes()) {
            if (point == NONE) { last = NONE; return; }
            byte colour = brush.paintColour(canvas.background());
            if (last == NONE) canvas.stamp(x(point), y(point), tool.size, colour);
            else if (last != point) canvas.line(x(last), y(last), x(point), y(point), tool.size, colour);
            last = point;
        } else if (tool.shape()) {
            if (point == NONE) return;
            if (anchor == NONE) anchor = point;
            canvas.revertOpen();
            if (tool == PaintTool.LINE) canvas.line(x(anchor), y(anchor), x(point), y(point), 1, brush.colour());
            else canvas.rectangle(x(anchor), y(anchor), x(point), y(point), false, brush.colour());
        } else if (!acted && point != NONE) {
            acted = true;
            if (tool == PaintTool.FILL) canvas.fill(x(point), y(point), brush.colour());
            else { brush.picked(canvas.get(x(point), y(point))); picked = true; }
        }
    }
}
