package at.esoren.vystormgallery.paint;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Undo and redo of one artwork while its artist paints. Each step is the list of changed pixels of one stroke, shape,
 * fill or clear (4 bytes per changed pixel), not a copy of the canvas. Bounded twice: at most {@link #MAX_STEPS} steps
 * and at most {@link #MAX_CHANGES} recorded pixels for undo and redo together (about 1 MiB); the oldest steps go first.
 * <p>
 * Pure Java, server thread only (on Folia the painter's thread).
 */
final class PaintHistory {
    static final int MAX_STEPS = 50;
    /** 262,144 packed ints = 1 MiB; a clear of the whole canvas is 16,384. */
    static final int MAX_CHANGES = 262_144;

    private final Deque<int[]> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private int changes;

    /** Records a finished step; an empty one is ignored. A new step drops everything that could be redone. */
    void push(int[] step) {
        if (step == null || step.length == 0) return;
        for (int[] dropped : redo) changes -= dropped.length;
        redo.clear();
        undo.push(step);
        changes += step.length;
        trim();
    }

    /** Undoes the newest step on the canvas; false when there is none. */
    boolean undo(PaintCanvas canvas) {
        int[] step = undo.poll();
        if (step == null) return false;
        canvas.apply(step, true);
        redo.push(step);
        return true;
    }

    /** Redoes the step undone last; false when there is none. */
    boolean redo(PaintCanvas canvas) {
        int[] step = redo.poll();
        if (step == null) return false;
        canvas.apply(step, false);
        undo.push(step);
        return true;
    }

    int undoSteps() { return undo.size(); }
    int redoSteps() { return redo.size(); }
    /** Recorded pixels in undo and redo together. */
    int changes() { return changes; }

    void clear() { undo.clear(); redo.clear(); changes = 0; }

    private void trim() {
        while (undo.size() + redo.size() > MAX_STEPS || changes > MAX_CHANGES) {
            int[] oldest = !redo.isEmpty() && undo.size() <= 1 ? redo.pollLast() : undo.pollLast();
            if (oldest == null) break;
            changes -= oldest.length;
        }
    }
}
