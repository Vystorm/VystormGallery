package at.esoren.vystormgallery.paint.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class EaselLimitsTest {
    @Test void givenReach_whenRead_thenClampedToTwoToEight() {
        assertEquals(5d, EaselLimits.reach(5));
        assertEquals(2d, EaselLimits.reach(1));
        assertEquals(8d, EaselLimits.reach(30));
    }

    @Test void givenUnusableReach_whenRead_thenDefaultFive() {
        assertEquals(5d, EaselLimits.reach(Double.NaN));
        assertEquals(5d, EaselLimits.reach(Double.POSITIVE_INFINITY));
    }

    @Test void givenTicks_whenRead_thenClampedToTheirRanges() {
        assertEquals(5, EaselLimits.holdTicks(1));
        assertEquals(20, EaselLimits.holdTicks(99));
        assertEquals(6, EaselLimits.holdTicks(6));
        assertEquals(1, EaselLimits.previewTicks(0));
        assertEquals(20, EaselLimits.previewTicks(21));
        assertEquals(2, EaselLimits.previewTicks(2));
    }

    @Test void givenAutosaveSeconds_whenRead_thenClampedAndInSteps() {
        assertEquals(600, EaselLimits.autosaveTicks(30));
        assertEquals(100, EaselLimits.autosaveTicks(1));
        assertEquals(12_000, EaselLimits.autosaveTicks(10_000));
    }
}
