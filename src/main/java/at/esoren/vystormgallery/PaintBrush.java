package at.esoren.vystormgallery;

import java.util.ArrayList;
import java.util.List;

/** One painter's brush settings: tool, colour, mirror mode and the recently used colours. Pure Java. */
final class PaintBrush {
    static final int RECENT = 8;

    private PaintTool tool = PaintTool.BRUSH_SMALL, beforePicker = PaintTool.BRUSH_SMALL;
    private byte colour = 119; // black (palette 29 x 4 + 3)
    private boolean mirror;
    private final List<Byte> recent = new ArrayList<>();

    PaintTool tool() { return tool; }

    void tool(PaintTool next) {
        if (next == null) return;
        if (next == PaintTool.PICKER && tool != PaintTool.PICKER) beforePicker = tool;
        tool = next;
    }

    /** After a colour was picked from the canvas the brush goes back to the tool used before the picker. */
    void picked(byte index) {
        colour(index);
        tool = beforePicker == PaintTool.PICKER ? PaintTool.BRUSH_SMALL : beforePicker;
    }

    byte colour() { return colour; }

    /** Chooses a colour (only real map colours) and moves it to the front of the recent colours. */
    void colour(byte index) {
        if (!PaintPalette.valid(index)) return;
        colour = index;
        recent.remove(Byte.valueOf(index));
        recent.addFirst(index);
        while (recent.size() > RECENT) recent.removeLast();
    }

    List<Byte> recent() { return List.copyOf(recent); }

    boolean mirror() { return mirror; }
    void mirror(boolean on) { mirror = on; }

    /** The colour a stroke paints: the background for the eraser, else the chosen colour. */
    byte paintColour(byte background) { return tool == PaintTool.ERASER ? background : colour; }
}
