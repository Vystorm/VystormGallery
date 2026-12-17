package at.esoren.vystormgallery.paint;

import static at.esoren.vystormgallery.GalleryFlags.Key.PAINT_ARTWORKS;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

import at.esoren.vystormgallery.GalleryFlags;
import at.esoren.vystormgallery.GalleryPlugin;
import at.esoren.vystormgallery.GallerySafetyTest;
import at.esoren.vystormgallery.GalleryTestPlugin;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.junit.jupiter.api.Test;

/** The easel's input under a denying area flag (moved from GalleryFlagsTest). */
class PaintInputTest {
    final GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
    final Player player = mock(Player.class);
    final Location at = new Location(null, 4, 64, 9);

    @Test void deniedBrushPressLeavesCanvasAndEventUntouched() throws Exception {
        plugin.flags = mock(GalleryFlags.class);
        var paint = mock(PaintFeature.class);
        GallerySafetyTest.field(paint, "plugin", plugin);
        var painter = paint.new Painter(UUID.randomUUID());
        var frame = mock(ItemFrame.class);
        when(frame.getLocation()).thenReturn(at);
        var artwork = mock(Artwork.class);
        when(paint.painter(player)).thenReturn(painter);
        when(paint.look(player, painter, null)).thenReturn(new PaintFeature.Hit(artwork, frame, 5));
        var event = mock(Cancellable.class);
        var input = new PaintInput(paint);
        input.rightClick(player, event);
        verify(plugin.flags).allowedOrTell(PAINT_ARTWORKS, player, at);
        verifyNoInteractions(event, artwork);
        assertFalse(painter.pen.down());
    }
}
