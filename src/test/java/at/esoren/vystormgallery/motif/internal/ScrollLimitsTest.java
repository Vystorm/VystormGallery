package at.esoren.vystormgallery.motif.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ScrollLimitsTest {
    @Test void givenSeconds_whenTimeoutRead_thenMillisWithAtLeastThreeSeconds() {
        assertEquals(20_000L, ScrollLimits.timeoutMillis(20));
        assertEquals(3_000L, ScrollLimits.timeoutMillis(1));
        assertEquals(3_000L, ScrollLimits.timeoutMillis(-5));
    }

    @Test void givenDistance_whenRead_thenAtLeastTwoBlocks() {
        assertEquals(8d, ScrollLimits.maxDistance(8));
        assertEquals(12.5d, ScrollLimits.maxDistance(12.5));
        assertEquals(2d, ScrollLimits.maxDistance(0.5));
    }

    @Test void givenNaNOrInfinity_whenDistanceRead_thenDefaultEight() {
        assertEquals(8d, ScrollLimits.maxDistance(Double.NaN));
        assertEquals(8d, ScrollLimits.maxDistance(Double.POSITIVE_INFINITY));
        assertEquals(8d, ScrollLimits.maxDistance(Double.NEGATIVE_INFINITY));
    }
}
