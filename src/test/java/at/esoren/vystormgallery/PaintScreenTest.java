package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Set;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class PaintScreenTest {
    @Test
    void givenTheScreenCanvas_whenBuilt_thenTheArtworkIsOnTopAndEveryColourCanBeClickedBelowIt() {
        PaintCanvas canvas = new PaintCanvas(PaintPalette.WHITE);
        canvas.set(5, 6, (byte) 18);
        byte[] picture = PaintScreen.picture(canvas, PaintPalette.DEFAULT, (byte) 50);
        int width = PaintScreen.GRID.pixelWidth();
        assertEquals(128 * 254, picture.length);
        assertEquals(18, picture[6 * width + 5]);
        assertEquals(PaintPalette.WHITE, picture[127 * width + 127]);
        List<Byte> order = PaintPalette.DEFAULT.hueOrder();
        for (int i = 0; i < order.size(); i++) {
            int x = (i % PaintScreen.COLUMNS) * PaintScreen.CELL_W + 3, y = PaintScreen.PALETTE_TOP + (i / PaintScreen.COLUMNS) * PaintScreen.CELL_H + 3;
            assertEquals(order.get(i), PaintScreen.paletteAt(PaintPalette.DEFAULT, x, y), "swatch " + i);
            assertEquals(order.get(i), picture[y * width + x], "drawn swatch " + i);
        }
        assertEquals(0, PaintScreen.paletteAt(PaintPalette.DEFAULT, 10, 20), "the canvas is no palette");
        assertEquals(0, PaintScreen.paletteAt(PaintPalette.DEFAULT, 127, PaintScreen.PALETTE_TOP + 15 * PaintScreen.CELL_H + 3), "empty cells after 244");
        assertEquals(50, picture[(PaintScreen.CURRENT_TOP + 2) * width + 64], "current colour bar");
        assertTrue(PaintScreen.CURRENT_TOP + 2 < 254 && PaintScreen.PALETTE_TOP + 16 * PaintScreen.CELL_H <= PaintScreen.CURRENT_TOP, "layout fits 254 rows");
    }

    @Test
    void givenTheClientVersion_whenAsked_thenTheScreenEditorIsOfferedOnlyBelow26_3() {
        Player old = mock(Player.class), current = mock(Player.class), unknown = mock(Player.class);
        org.mockito.Mockito.when(old.getProtocolVersion()).thenReturn(775);   // 26.2
        org.mockito.Mockito.when(current.getProtocolVersion()).thenReturn(777); // 26.3: Core hides screen maps
        org.mockito.Mockito.when(unknown.getProtocolVersion()).thenReturn(-1);
        assertTrue(PaintScreen.clientDrawsScreenMaps(old));
        assertFalse(PaintScreen.clientDrawsScreenMaps(current));
        assertFalse(PaintScreen.clientDrawsScreenMaps(unknown));
    }

    @Test
    void givenPaintingSwitches_whenPaintingIsOff_thenItsSubSwitchesAreOffAndApprovalShipsOff() {
        Feature.Switches defaults = Feature.Switches.read(null);
        assertTrue(defaults.on(Feature.PAINTING));
        assertTrue(defaults.on(Feature.PAINT_REPORTS));
        assertFalse(defaults.on(Feature.PAINT_APPROVAL));
        Feature.Switches off = Feature.Switches.without(Feature.PAINTING);
        for (Feature sub : List.of(Feature.PAINT_REPORTS, Feature.PAINT_PROTECT, Feature.PAINT_SCREEN, Feature.PAINT_APPROVAL)) assertFalse(off.on(sub), sub.name());
        assertFalse(Feature.Switches.without(Feature.GALLERY).on(Feature.PAINTING));
        assertEquals(Set.of(Feature.PAINT_APPROVAL), Feature.Switches.without().off());
    }

    @Test
    void givenTheConsole_whenCompletingArtworks_thenOnlyStaffActionsAreOffered() {
        CommandSender console = mock(CommandSender.class);
        assertEquals(List.of("hide"), PaintCommands.suggest(null, console, "hi"));
        assertTrue(PaintCommands.suggest(null, console, "").containsAll(PaintCommands.STAFF));
        assertFalse(PaintCommands.suggest(null, console, "").contains("new"));
        assertEquals(List.of(), PaintCommands.suggest(null, console, "hide abc"));
    }

    @Test
    void givenANeverSetTime_whenCompared_thenItCountsAsLongAgoWithoutOverflow() {
        // found by the server check: now - Long.MIN_VALUE overflows, so frames were never scanned and clicks deduplicated
        assertTrue(PaintFeature.elapsed(5, Long.MIN_VALUE, 20));
        assertTrue(PaintFeature.elapsed(-7_000_000_000L, Long.MIN_VALUE, 30_000_000L));
        assertFalse(PaintFeature.elapsed(110, 100, 20));
        assertTrue(PaintFeature.elapsed(120, 100, 20));
    }

    @Test
    void givenAStatePattern_whenDrawn_thenHiddenAndPendingDifferFromEachOtherAndFromWhite() {
        assertNotEquals(ArtworkMaps.patternPixel(ArtworkMaps.Shown.HIDDEN, 0, 0), ArtworkMaps.patternPixel(ArtworkMaps.Shown.PENDING, 0, 0));
        assertNotEquals(ArtworkMaps.patternPixel(ArtworkMaps.Shown.HIDDEN, 0, 0), ArtworkMaps.patternPixel(ArtworkMaps.Shown.HIDDEN, 8, 0), "stripes");
        for (ArtworkMaps.Shown shown : ArtworkMaps.Shown.values()) assertTrue(PaintPalette.valid(ArtworkMaps.patternPixel(shown, 3, 3)), shown.name());
    }
}
