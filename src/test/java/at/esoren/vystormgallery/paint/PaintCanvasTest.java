package at.esoren.vystormgallery.paint;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class PaintCanvasTest {
    static final byte RED = 18, BLUE = 50, BLACK = 119, WHITE = PaintPalette.WHITE;

    static int count(PaintCanvas canvas, byte colour) {
        int n = 0;
        for (byte b : canvas.pixels()) if (b == colour) n++;
        return n;
    }

    @ParameterizedTest(name = "diameter {0} at ({1},{2}) paints {3} pixels")
    @CsvSource({"1,64,64,1", "3,64,64,5", "7,64,64,37", "3,0,0,3", "7,0,0,13", "7,127,127,13", "1,-1,5,0"})
    void givenAStamp_whenPainted_thenItIsRoundAndClippedAtTheEdge(int diameter, int x, int y, int expected) {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        canvas.stamp(x, y, diameter, RED);
        assertEquals(expected, count(canvas, RED));
    }

    static Stream<Arguments> lines() {
        return Stream.of(Arguments.of(0, 0, 127, 0), Arguments.of(5, 0, 5, 127), Arguments.of(0, 0, 127, 127),
                Arguments.of(127, 3, 0, 90), Arguments.of(10, 10, 12, 100), Arguments.of(64, 64, 64, 64));
    }

    @ParameterizedTest(name = "line ({0},{1}) to ({2},{3})")
    @MethodSource("lines")
    void givenTwoSamples_whenJoined_thenTheLineHasNoGapsAndReachesBothEnds(int x0, int y0, int x1, int y1) {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        canvas.line(x0, y0, x1, y1, 1, BLACK);
        assertEquals(BLACK, canvas.get(x0, y0));
        assertEquals(BLACK, canvas.get(x1, y1));
        // 8-connected: every painted pixel except the ends has a painted neighbour on both sides of the main axis
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        assertEquals(steps + 1, count(canvas, BLACK), "one pixel per step of the longer axis");
        boolean horizontal = Math.abs(x1 - x0) >= Math.abs(y1 - y0);
        Set<Integer> covered = new HashSet<>();
        for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) if (canvas.get(x, y) == BLACK) covered.add(horizontal ? x : y);
        for (int v = Math.min(horizontal ? x0 : y0, horizontal ? x1 : y1); v <= Math.max(horizontal ? x0 : y0, horizontal ? x1 : y1); v++)
            assertTrue(covered.contains(v), "gap at " + v);
    }

    @Test
    void givenAClosedOutline_whenFilledInside_thenOnlyTheInsideChanges() {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        canvas.rectangle(10, 10, 29, 19, false, BLACK);
        assertEquals(2 * 20 + 2 * 8, count(canvas, BLACK));
        assertEquals(18 * 8, canvas.fill(15, 15, RED));
        assertEquals(WHITE, canvas.get(5, 5));
        assertEquals(BLACK, canvas.get(10, 10));
        assertEquals(16384 - 56 - 144, canvas.fill(0, 0, BLUE), "outside fill stops at the outline");
        assertEquals(0, canvas.fill(0, 0, BLUE), "same colour: nothing");
        assertEquals(0, canvas.fill(200, 0, BLUE), "outside the canvas: nothing");
    }

    @Test
    void givenMirrorMode_whenPainting_thenTheMirroredPixelChangesToo() {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        canvas.mirror(true);
        canvas.set(10, 5, RED);
        assertEquals(RED, canvas.get(117, 5));
        canvas.stamp(64, 20, 1, RED);
        assertEquals(RED, canvas.get(63, 20));
        canvas.rectangle(0, 40, 3, 40, true, BLUE);
        assertEquals(BLUE, canvas.get(124, 40));
        canvas.fill(0, 100, BLACK);
        assertEquals(BLACK, canvas.get(127, 100));
    }

    @Test
    void givenInvalidColours_whenPainting_thenTransparentIndicesAreRefused() {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        canvas.set(1, 1, (byte) 0);
        canvas.set(1, 1, (byte) 2);
        canvas.set(1, 1, (byte) 250);
        assertEquals(WHITE, canvas.get(1, 1));
        byte[] stored = new byte[PaintCanvas.PIXELS];
        stored[7] = (byte) 3;
        stored[8] = RED;
        PaintCanvas loaded = new PaintCanvas(stored, WHITE);
        assertEquals(WHITE, loaded.pixels()[7]);
        assertEquals(RED, loaded.pixels()[8]);
        assertEquals(WHITE, loaded.pixels()[0]);
    }

    @Test
    void givenSteps_whenUndoneAndRedone_thenEveryPixelIsExactlyRestored() {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        PaintHistory history = new PaintHistory();
        byte[] start = canvas.copy();
        canvas.begin(); canvas.line(0, 0, 127, 127, 7, RED); history.push(canvas.end());
        byte[] afterLine = canvas.copy();
        canvas.begin(); canvas.fill(120, 5, BLUE); history.push(canvas.end());
        byte[] afterFill = canvas.copy();
        canvas.begin(); canvas.clear(); history.push(canvas.end());
        assertEquals(16384, count(canvas, WHITE));
        assertTrue(history.undo(canvas)); assertArrayEquals(afterFill, canvas.pixels());
        assertTrue(history.undo(canvas)); assertArrayEquals(afterLine, canvas.pixels());
        assertTrue(history.undo(canvas)); assertArrayEquals(start, canvas.pixels());
        assertFalse(history.undo(canvas));
        assertTrue(history.redo(canvas)); assertArrayEquals(afterLine, canvas.pixels());
        canvas.begin(); canvas.set(1, 1, BLACK); history.push(canvas.end());
        assertEquals(0, history.redoSteps(), "a new step drops the redo list");
        assertFalse(history.redo(canvas));
    }

    @Test
    void givenManySteps_whenRecorded_thenAtMost50StepsAndAboutOneMebibyteAreKept() {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        PaintHistory history = new PaintHistory();
        for (int i = 0; i < 70; i++) { canvas.begin(); canvas.set(i, 0, RED); history.push(canvas.end()); }
        assertEquals(PaintHistory.MAX_STEPS, history.undoSteps());
        for (int i = 0; i < 40; i++) { canvas.begin(); canvas.fill(0, 64, i % 2 == 0 ? BLUE : BLACK); history.push(canvas.end()); }
        assertTrue(history.changes() <= PaintHistory.MAX_CHANGES, "memory cap " + history.changes());
        assertTrue(history.undoSteps() <= 17, "whole-canvas fills: " + history.undoSteps());
        assertTrue(history.undo(canvas));
    }

    @Test
    void givenChanges_whenTheDirtyRectangleIsTaken_thenItCoversExactlyTheChangedPixels() {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        assertNull(canvas.takeDirty());
        int before = canvas.version();
        canvas.set(10, 20, RED);
        canvas.set(30, 5, RED);
        canvas.set(30, 5, RED); // no change
        assertArrayEquals(new int[]{10, 5, 21, 16}, canvas.takeDirty());
        assertNull(canvas.takeDirty());
        assertEquals(before + 2, canvas.version());
    }

    @Test
    void givenAPreview_whenReverted_thenTheCanvasIsAsBefore() {
        PaintCanvas canvas = new PaintCanvas(WHITE);
        canvas.set(50, 50, BLUE);
        byte[] before = canvas.copy();
        canvas.begin();
        canvas.line(0, 50, 127, 50, 1, RED);
        canvas.revertOpen();
        assertArrayEquals(before, canvas.pixels());
        assertEquals(0, canvas.end().length);
    }
}
