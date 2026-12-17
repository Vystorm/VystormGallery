package at.esoren.vystormgallery.paint;

import static at.esoren.vystormgallery.GallerySafetyTest.field;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import at.esoren.vystormgallery.GalleryPlugin;
import at.esoren.vystormgallery.GalleryTestPlugin;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;

/** Navigation inside the painting menus and the report prompt (moved from GalleryNavigationTest). */
class PaintNavigationTest {
    final GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
    final API core = mock(API.class, RETURNS_DEEP_STUBS);
    final Lang lang = mock(Lang.class);
    final Player player = mock(Player.class);
    final UUID viewer = UUID.randomUUID(), id = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        field(plugin, "core", core);
        field(plugin, "lang", lang);
        GalleryTestPlugin.stubLang(plugin, lang);
        when(lang.ref(anyString())).thenAnswer(i -> i.getArgument(0));
        when(lang.component(eq(player), anyString(), any(Object[].class))).thenAnswer(i -> Component.text(i.<String>getArgument(1)));
        when(player.getUniqueId()).thenReturn(viewer);
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission(anyString())).thenReturn(true);
    }

    @Test void toolsKeepTheOriginWhenAColourRefreshesTheChest() throws Exception {
        PaintFeature paint = mock(PaintFeature.class);
        ArtworkStore works = mock(ArtworkStore.class);
        field(paint, "store", works);
        when(paint.lang()).thenReturn(lang);
        when(paint.on()).thenReturn(true);
        var painter = paint.new Painter(viewer);
        when(paint.painter(player)).thenReturn(painter);
        when(works.palette()).thenReturn(PaintPalette.DEFAULT);
        Artwork artwork = new Artwork(id, viewer, "Artist", "Lake", 1);
        when(works.get(id)).thenReturn(artwork);
        when(works.byArtist(viewer)).thenReturn(Collections.nCopies(46, artwork));
        var menus = spy(new PaintMenus(plugin, core, paint));
        var holders = new ArrayList<PaintMenus.Holder>();
        when(core.compat().platform().createInventory(any(PaintMenus.Holder.class), anyInt(), any(Component.class))).thenAnswer(i -> {
            holders.add(i.getArgument(0)); return mock(org.bukkit.inventory.Inventory.class);
        });
        try (var items = mockConstruction(org.bukkit.inventory.ItemStack.class)) {
            menus.mine(player, 1);
            holders.getLast().actions.get(49).accept(player);
            holders.getLast().actions.get(9).accept(player);
            holders.getLast().actions.get(44).accept(player);
            verify(menus, times(2)).mine(player, 1);
            menus.detail(player, id, false);
            holders.getLast().actions.get(13).accept(player);
            holders.getLast().actions.get(9).accept(player);
            holders.getLast().actions.get(44).accept(player);
            verify(menus, times(2)).detail(player, id, false);
        }
    }

    @Test void reportPromptKeepsTheOriginalTargetAndOptionalReason() throws Exception {
        PaintFeature paint = mock(PaintFeature.class);
        field(paint, "core", core);
        field(paint, "plugin", plugin);
        field(paint, "lang", lang);
        Artwork art = new Artwork(id, UUID.randomUUID(), "Alex", "Lake", 1);
        var moderation = new PaintModeration(paint);
        moderation.askReport(player, art);
        var submit = ArgumentCaptor.forClass(Consumer.class);
        verify(core.dialogs()).prompt(any(), eq(player), any(), eq("qol.reason"), eq(""), submit.capture(), any(), any());
        when(paint.reportable(player)).thenReturn(art);
        submit.getValue().accept("");
        verify(paint).report(player, "");
        when(paint.reportable(player)).thenReturn(null);
        submit.getValue().accept("other");
        verify(paint, never()).report(player, "other");
    }
}
