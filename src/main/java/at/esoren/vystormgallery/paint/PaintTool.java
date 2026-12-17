package at.esoren.vystormgallery.paint;

import java.util.Locale;

/**
 * The tools of the paint engine, in the order sneak + scroll steps through them.
 * <p>
 * Immutable; any thread.
 */
enum PaintTool {
    PENCIL(1), BRUSH_SMALL(3), BRUSH_LARGE(7), ERASER(3), FILL(0), LINE(1), RECTANGLE(1), PICKER(0);

    /** Diameter of the round stamp in pixels; 0 for tools that do not stamp. */
    final int size;

    PaintTool(int size) { this.size = size; }

    /** Tools that paint along the pointer while the button is held. */
    boolean strokes() { return this == PENCIL || this == BRUSH_SMALL || this == BRUSH_LARGE || this == ERASER; }

    /** Tools that draw a shape from the press point to the release point. */
    boolean shape() { return this == LINE || this == RECTANGLE; }

    /** Tools that act once per press. */
    boolean single() { return this == FILL || this == PICKER; }

    /** Language key of the tool name ({@code paint.tool.brush-small}). */
    String key() { return "paint.tool." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    /** The next tool for a wheel step ({@code steps} may be negative). */
    PaintTool step(int steps) {
        PaintTool[] all = values();
        return all[Math.floorMod(ordinal() + steps, all.length)];
    }

    static PaintTool parse(String name, PaintTool otherwise) {
        if (name == null) return otherwise;
        try { return valueOf(name.toUpperCase(Locale.ROOT).replace('-', '_')); }
        catch (IllegalArgumentException unknown) { return otherwise; }
    }
}
