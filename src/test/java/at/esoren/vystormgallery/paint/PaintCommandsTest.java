package at.esoren.vystormgallery.paint;

import static at.esoren.vystormgallery.GallerySafetyTest.field;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** {@code /vgallery artworks}: moderation actions that need a confirmation (moved from GalleryCommandsTest). */
class PaintCommandsTest {
    @Test
    void resolvedArtworkDeletionRequiresPlayerDialogOrFullConsoleConfirmation() throws Exception {
        PaintFeature paint = mock(PaintFeature.class);
        ArtworkStore works = mock(ArtworkStore.class);
        field(paint, "store", works);
        when(paint.lang()).thenReturn(mock(Lang.class));
        when(paint.moderator(any(org.bukkit.command.CommandSender.class))).thenReturn(true);
        Artwork art = new Artwork(UUID.randomUUID(), UUID.randomUUID(), "Alex", "Lake", 1);
        when(works.find(art.shortId())).thenReturn(art);
        when(works.find(art.id.toString())).thenReturn(art);
        Player p = mock(Player.class);
        when(p.locale()).thenReturn(Locale.US);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        var console = mock(ConsoleCommandSender.class);
        PaintCommands.run(paint, p, "delete " + art.shortId());
        verify(paint).confirmDeletion(p, art);
        PaintCommands.run(paint, console, "delete " + art.id);
        PaintCommands.run(paint, console, "delete " + art.shortId() + " confirm");
        verify(paint, never()).moderate(any(), any(), any());
        PaintCommands.run(paint, console, "delete " + art.id + " confirm");
        verify(paint).moderate(console, art, PaintFeature.Moderation.DELETE);
    }
}
