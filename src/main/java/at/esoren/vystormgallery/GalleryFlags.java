package at.esoren.vystormgallery;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.AreaFlag;
import java.util.EnumMap;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Area flags of the gallery through Core's region service ({@link #NONE} without one). Server thread only (on Folia
 * the thread of the location concerned). Internal, not API: public only so that the paint package can check them.
 */
public interface GalleryFlags {
    enum Key {
        CHANGE_PAINTINGS("change-paintings"), PAINTING_LOCK("painting-lock"), SLIDESHOWS("slideshows"),
        PAINT_ARTWORKS("paint-artworks"), GUIDED_TOURS("guided-tours");

        final String id;
        Key(String id) { this.id = id; }
    }

    GalleryFlags NONE = new GalleryFlags() {};
    default boolean allowed(Key key, Location at) { return true; }
    default boolean allowed(Key key, Player player, Location at) { return true; }
    default boolean allowedOrTell(Key key, Player player, Location at) { return true; }

    static GalleryFlags create(boolean supported, API core, Plugin plugin, Lang lang) {
        return supported ? new Registered(core, plugin, lang) : NONE;
    }

    final class Registered implements GalleryFlags {
        private final EnumMap<Key, AreaFlag> flags = new EnumMap<>(Key.class);

        Registered(API core, Plugin plugin, Lang lang) {
            var registry = core.area().flags();
            for (Key key : Key.values()) {
                String label = "area-flag." + key.id;
                flags.put(key, registry.register(plugin, key.id,
                        key == Key.SLIDESHOWS ? AreaFlag.Kind.WORLD : AreaFlag.Kind.PLAYER,
                        lang.ref(label), lang.ref(label + "-desc")));
            }
        }

        public boolean allowed(Key key, Location at) { return flags.get(key).allowed(at); }
        public boolean allowed(Key key, Player player, Location at) { return flags.get(key).allowed(player, at); }
        public boolean allowedOrTell(Key key, Player player, Location at) { return flags.get(key).allowedOrTell(player, at); }
    }
}
