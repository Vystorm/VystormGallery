package at.esoren.vystormgallery;

import org.bukkit.plugin.java.JavaPlugin;
import org.mockito.stubbing.Answer;
import static org.mockito.Mockito.*;

final class GalleryTestPlugin {
    static GalleryPlugin mockFullMode() {
        return mockFullMode(RETURNS_DEFAULTS);
    }

    static GalleryPlugin mockFullMode(Answer<?> answer) {
        return mock(GalleryPlugin.class, withSettings().useConstructor(mock(JavaPlugin.class)).defaultAnswer(answer));
    }
}
