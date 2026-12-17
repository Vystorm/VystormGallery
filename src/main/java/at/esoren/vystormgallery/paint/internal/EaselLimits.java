package at.esoren.vystormgallery.paint.internal;

/**
 * The bounds of the easel settings under {@code painting.*} in config.yml: values outside are clamped, an unusable
 * reach falls back to the default. Internal, not API. Any thread (pure functions).
 */
public final class EaselLimits {
    private EaselLimits() {}

    /** {@code easel.reach} in blocks, 2 to 8; NaN or Infinity give 5. */
    public static double reach(double blocks) {
        return Double.isFinite(blocks) ? Math.clamp(blocks, 2, 8) : 5;
    }

    /** {@code easel.hold-ticks}: how long a held button counts as down, 5 to 20 steps. */
    public static int holdTicks(int ticks) {
        return Math.clamp(ticks, 5, 20);
    }

    /** {@code easel.preview-ticks}: how often the painter gets the whole map, 1 to 20 steps. */
    public static int previewTicks(int ticks) {
        return Math.clamp(ticks, 1, 20);
    }

    /** {@code autosave-seconds}, 5 to 600, as 50 ms steps. */
    public static int autosaveTicks(int seconds) {
        return Math.clamp(seconds, 5, 600) * 20;
    }
}
