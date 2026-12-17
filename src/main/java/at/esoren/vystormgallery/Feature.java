package at.esoren.vystormgallery;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Every feature of the plugin with its on/off key in config.yml. All are on by default (except
 * {@code painting.require-approval}), so a config written before a key existed behaves as before. The description shown in {@code /vadmin features} is the language key
 * {@code switches.<id>} (see {@link #description()}). Keys that existed before 1.18.0 keep their names.
 * <p>
 * Immutable; any thread. Internal, not API: public only so that the paint package can name its switches.
 */
public enum Feature {
    /** Master switch: no painting reacts, no menu, slideshow or tour runs, commands except reload are off. */
    GALLERY("gallery.enabled"),
    SCROLL("scroll-mode.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    SNEAK_FLIP("sneak-click-flips"),
    RESIZE("resize.enabled"),
    EXCLUDED("excluded-motifs.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    SOUND("sound"),
    ACTION_BAR("action-bar.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    SELECT_ON_PLACE("select-on-place"),
    MOTIF_MENU("motif-menu.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    BRUSH("brush"),
    /** Older key that keeps its name; declared as a feature. */
    FAVOURITES("favourites"),
    LOCK("lock.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    LOCK_BREAK("lock.protect-break"),
    /** Older key that keeps its name; declared as a feature. */
    LOCK_EXPLOSIONS("lock.protect-explosions"),
    SLIDESHOW("slideshow.enabled"),
    PLAYLISTS("slideshow.playlists.enabled"),
    UNDO("undo.enabled"),
    ALBUM("album.enabled"),
    ALBUM_REWARDS("album.rewards-enabled", true, ALBUM),
    EXHIBITIONS("exhibitions.enabled"),
    TOURS("tours.enabled"),
    PROTECTION_CHECK("protection-check.enabled"),
    /** The rankings gallery:votes and gallery:paintings in Core's placeholders (1.20.0; needs Core 0.67.0 and exhibitions). */
    RANKINGS("rankings.enabled"),
    TUTORIAL("tutorial.enabled"),
    /** Painting in game (1.22.0): artworks on maps, the easel, My artworks; the switches below need it. */
    PAINTING("painting.enabled"),
    /** The screen editor where Core can draw screen maps; off: only the easel. */
    PAINT_SCREEN("painting.screen-editor.enabled", true, PAINTING),
    /** Only the artist and staff take an artwork out of its frame or break the frame. */
    PAINT_PROTECT("painting.protect-frames", true, PAINTING),
    /** /vgallery report and the Report button. */
    PAINT_REPORTS("painting.reports.enabled", true, PAINTING),
    /** New and changed artworks show only to their artist and staff until staff approve them. Off by default. */
    PAINT_APPROVAL("painting.require-approval", false, PAINTING),
    PAINT_FRAME_MAP("painting.empty-map-in-frame", true, PAINTING);

    public final String path;
    /** The value when the key is missing from config.yml. */
    final boolean defaultOn;
    /** A switch this one needs (besides gallery.enabled), or null. */
    final Feature parent;

    Feature(String path) { this(path, true, null); }

    Feature(String path, boolean defaultOn, Feature parent) { this.path = path; this.defaultOn = defaultOn; this.parent = parent; }

    /** Language key of the one-line description. */
    String description() { return "switches." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    /** Language key of the readable name shown in {@code /vadmin features}. */
    String label() { return "switch-names." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }


    /** The switches as read from a config; a missing key counts as on. */
    static final class Switches {
        private final Set<Feature> off = EnumSet.noneOf(Feature.class);

        static Switches read(ConfigurationSection config) {
            Switches switches = new Switches();
            for (Feature feature : values()) if (config == null ? !feature.defaultOn : !config.getBoolean(feature.path, feature.defaultOn)) switches.off.add(feature);
            return switches;
        }

        /** Every switch at its default (all on but painting.require-approval), except the given features, which are off. */
        static Switches without(Feature... off) {
            Switches switches = new Switches();
            for (Feature feature : values()) if (!feature.defaultOn) switches.off.add(feature);
            switches.off.addAll(List.of(off));
            return switches;
        }

        /** On when its own switch and the master switch are on. */
        boolean on(Feature feature) {
            return !off.contains(feature) && (feature == GALLERY || !off.contains(GALLERY)) && (feature.parent == null || on(feature.parent));
        }

        Set<Feature> off() { return off.isEmpty() ? EnumSet.noneOf(Feature.class) : EnumSet.copyOf(off); }

        @Override public boolean equals(Object other) { return other instanceof Switches s && s.off.equals(off); }

        @Override public int hashCode() { return off.hashCode(); }
    }
}
