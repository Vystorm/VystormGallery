package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.Field;
import java.util.List;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;

/** Stopping or reloading closes every gallery chest menu, so no icon can be taken out of a dead menu. */
class MenusClosedOnStopTest {
    @Test void givenEveryGalleryMenuOpen_whenThePluginStops_thenEachIsClosedButAWorldChestStaysOpen() throws Exception {
        GalleryPlugin plugin = GalleryTestPlugin.mockFullMode(CALLS_REAL_METHODS);
        Field core = GalleryPlugin.class.getDeclaredField("core");
        core.setAccessible(true);
        core.set(plugin, TestCore.api());
        Server server = mock(Server.class);
        when(plugin.owner.getServer()).thenReturn(server);
        Player player = mock(Player.class);
        doReturn(List.of(player)).when(server).getOnlinePlayers();
        InventoryView view = mock(InventoryView.class);
        Inventory top = mock(Inventory.class);
        when(player.getOpenInventory()).thenReturn(view);
        when(view.getTopInventory()).thenReturn(top);
        List<Class<?>> menus = List.of(MotifMenu.class, PlaylistMenu.class, Class.forName(Exhibitions.class.getName() + "$Holder"),
                Class.forName("at.esoren.vystormgallery.paint.PaintMenus$Holder"));
        for (Class<?> menu : menus) {
            when(top.getHolder()).thenReturn((InventoryHolder) mock(menu));
            plugin.closeMenus();
        }
        when(top.getHolder()).thenReturn(mock(org.bukkit.block.Chest.class));
        plugin.closeMenus();
        verify(player, times(menus.size())).closeInventory();
        assertFalse(GalleryPlugin.ownMenu(null));
    }
}
