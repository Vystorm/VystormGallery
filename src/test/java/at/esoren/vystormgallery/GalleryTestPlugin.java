package at.esoren.vystormgallery;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;
import org.mockito.stubbing.Answer;
import static org.mockito.Mockito.*;

/** Mocked gallery plugins for tests, also for the tests in the sub-packages (which cannot reach its package-private parts). */
public final class GalleryTestPlugin {
    public static GalleryPlugin mockFullMode() {
        return mockFullMode(RETURNS_DEFAULTS);
    }

    public static GalleryPlugin mockFullMode(Answer<?> answer) {
        return mock(GalleryPlugin.class, withSettings().useConstructor(mock(JavaPlugin.class)).defaultAnswer(answer));
    }

    /** Sets the feature switches as {@code GalleryPlugin.load} would read them from this config. */
    public static void readSwitches(GalleryPlugin plugin, ConfigurationSection config) throws Exception {
        GallerySafetyTest.field(plugin, "switches", Feature.Switches.read(config));
    }

    /** Stubs {@code plugin.lang()} on a mocked plugin. */
    public static void stubLang(GalleryPlugin plugin, Vystorm.vystorm_core.lang.Lang lang) {
        when(plugin.lang()).thenReturn(lang);
    }
}
