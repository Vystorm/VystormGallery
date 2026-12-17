package at.esoren.vystormgallery.paint;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PaintPaletteTest {
    @Test
    void givenTheBuiltInTable_whenRead_thenAll244ColoursAreDistinctAndMatchExactly() {
        PaintPalette palette = PaintPalette.DEFAULT;
        Set<Integer> seen = new HashSet<>();
        for (int i = PaintPalette.FIRST; i <= PaintPalette.LAST; i++) {
            assertTrue(seen.add(palette.rgb((byte) i)), "duplicate colour at " + i);
            assertEquals((byte) i, palette.nearest(palette.rgb((byte) i)), "nearest of " + i);
        }
        assertEquals(244, seen.size());
        assertEquals(0xFFFFFF, palette.rgb(PaintPalette.WHITE));
        assertFalse(PaintPalette.valid((byte) 3));
        assertFalse(PaintPalette.valid((byte) 248));
        assertTrue(PaintPalette.valid((byte) 247));
    }

    @Test
    void givenTheHueOrder_whenGrouped_thenEveryColourIsInExactlyOneGroupAndGreysComeFirst() {
        PaintPalette palette = PaintPalette.DEFAULT;
        List<Byte> order = palette.hueOrder();
        assertEquals(244, order.size());
        assertEquals(244, new HashSet<>(order).size());
        int total = 0;
        for (PaintPalette.Group group : PaintPalette.Group.values()) {
            List<Byte> colours = palette.group(group);
            assertFalse(colours.isEmpty(), group.name());
            assertTrue(colours.size() <= 45, group + " fits one chest page: " + colours.size());
            for (byte c : colours) assertEquals(group, palette.groupOf(c));
            total += colours.size();
        }
        assertEquals(244, total);
        assertEquals(PaintPalette.Group.GREYS, palette.groupOf(order.getFirst()));
        assertEquals(PaintPalette.Group.REDS, palette.groupOf((byte) 18), "pure red");
        assertEquals(PaintPalette.Group.BLUES, palette.groupOf((byte) 50), "water blue");
        // each base colour stays together, bright to dark
        for (int i = 0; i < order.size(); i += 4) {
            int base = (order.get(i) & 0xFF) / 4;
            for (int k = 0; k < 4; k++) assertEquals(base * 4 + PaintPalette.SHADES_BRIGHT_TO_DARK[k], order.get(i + k) & 0xFF);
        }
    }

    @Test
    void givenTheServerPalette_whenEqual_thenTheBuiltInOneIsKeptAndAnUnanswerableOneIsRefused() {
        PaintPalette same = PaintPalette.of(i -> PaintPalette.DEFAULT.rgb((byte) i));
        assertSame(PaintPalette.DEFAULT, same);
        PaintPalette shifted = PaintPalette.of(i -> PaintPalette.DEFAULT.rgb((byte) i) ^ 1);
        assertNotNull(shifted);
        assertEquals(PaintPalette.DEFAULT.rgb((byte) 34) ^ 1, shifted.rgb((byte) 34));
        assertNull(PaintPalette.of(i -> { throw new IllegalStateException("no palette"); }));
        assertEquals("#FFFFFF", PaintPalette.DEFAULT.hex(PaintPalette.WHITE));
    }
}
