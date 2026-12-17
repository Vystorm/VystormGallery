package at.esoren.vystormgallery.motif.internal;

/**
 * The limits of a scroll session as read from config.yml: how long it waits for the wheel and how far the player may
 * be from the painting. Internal, not API. Any thread (pure functions).
 */
public final class ScrollLimits {
    private ScrollLimits() {}

    /** {@code scroll-timeout-seconds} in milliseconds, at least 3 seconds. */
    public static long timeoutMillis(int seconds) {
        return Math.max(3, seconds) * 1000L;
    }

    /** {@code max-distance}, at least 2 blocks; NaN or Infinity (which would switch every distance check off) give 8. */
    public static double maxDistance(double distance) {
        return Double.isFinite(distance) ? Math.max(2, distance) : 8;
    }
}
