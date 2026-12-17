package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** When the motif album offers rewards (moved from PaintWorkflowTest). */
class AlbumRewardsTest {
    final GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
    final YamlConfiguration config = new YamlConfiguration();

    @Test void zeroRewardsHideClaimsAndConfiguredCommandsCanEnableThem() {
        when(plugin.owner.getConfig()).thenReturn(config);
        config.set("album.reward-xp", 0);
        doCallRealMethod().when(plugin).albumRewards();
        assertFalse(plugin.albumRewards());
        config.set("album.reward-commands", java.util.List.of("give {player} emerald"));
        assertTrue(plugin.albumRewards());
        config.set("album.rewards-enabled", false);
        assertDoesNotThrow(() -> GallerySafetyTest.field(plugin, "switches", Feature.Switches.read(config)));
        assertFalse(plugin.albumRewards());
    }
}
