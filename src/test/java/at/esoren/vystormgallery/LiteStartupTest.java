package at.esoren.vystormgallery;

import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteStartupTest {
    enum CoreState { MISSING, OUTDATED, DISABLED }

    @ParameterizedTest
    @EnumSource(CoreState.class)
    void startsInLiteMode(CoreState state) {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("Vystorm.vystorm_core.API"));
        GalleryBootstrap plugin = mock(GalleryBootstrap.class);
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        var logger = mock(java.util.logging.Logger.class);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.namespace()).thenReturn("vystormgallery");
        if (state != CoreState.MISSING) {
            Plugin core = mock(Plugin.class);
            when(manager.getPlugin("vystorm_core")).thenReturn(core);
            when(core.isEnabled()).thenReturn(state != CoreState.DISABLED);
            when(core.getDescription()).thenReturn(new PluginDescriptionFile("vystorm_core",
                    state == CoreState.OUTDATED ? "0.65.0" : "0.79.0", "example.Core"));
        }
        doCallRealMethod().when(plugin).onEnable();
        plugin.onEnable();
        verify(manager).registerEvents(isA(LiteMode.class), same(plugin));
        verify(logger).info(LiteMode.NOTICE);
        doCallRealMethod().when(plugin).onDisable();
        plugin.onDisable();
    }

    @Test void checksTheMinimumCoreVersionNumerically() {
        assertFalse(GalleryBootstrap.supported("0.9.9"));
        assertFalse(GalleryBootstrap.supported("0.65.99"));
        assertFalse(GalleryBootstrap.supported("unknown"));
        assertTrue(GalleryBootstrap.supported("0.66.0"));
        assertTrue(GalleryBootstrap.supported("0.100.0-SNAPSHOT"));
        assertTrue(GalleryBootstrap.supported("1.0.0"));
    }

}
