package at.esoren.vystormgallery;

import static at.esoren.vystormgallery.GalleryFlags.Key.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GalleryFlagsTest {
    final GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
    final Player player = mock(Player.class);
    final Painting painting = mock(Painting.class);
    final Location at = new Location(null, 4, 64, 9);

    @BeforeEach void denyFlags() {
        plugin.flags = mock(GalleryFlags.class);
        when(plugin.owner.getName()).thenReturn("VystormGallery");
        when(plugin.owner.namespace()).thenReturn("vystormgallery");
        when(painting.getLocation()).thenReturn(at);
    }

    @Test void missingCapabilityAllowsEveryCheckWithoutCore() {
        GalleryFlags flags = GalleryFlags.create(false, null, null, null);
        for (var key : GalleryFlags.Key.values()) {
            assertTrue(flags.allowed(key, at));
            assertTrue(flags.allowed(key, player, at));
            assertTrue(flags.allowedOrTell(key, player, at));
        }
    }

    @Test void everyLanguageHasExactlyTheFlagLabelsAndDescriptions() {
        Set<String> expected = new HashSet<>();
        for (var key : GalleryFlags.Key.values()) {
            expected.add(key.id);
            expected.add(key.id + "-desc");
        }
        for (File file : new File("src/main/resources/lang").listFiles((dir, name) -> name.endsWith(".yml"))) {
            var section = YamlConfiguration.loadConfiguration(file).getConfigurationSection("area-flag");
            assertNotNull(section, file.getName());
            assertEquals(expected, section.getKeys(false), file.getName());
            for (String key : expected) assertFalse(section.getString(key, "").isBlank());
        }
    }

    @Test void deniedRandomDoesNotAttemptAnyMotif() {
        doCallRealMethod().when(plugin).random(player, painting);
        plugin.random(player, painting);
        verify(plugin.flags).allowedOrTell(CHANGE_PAINTINGS, player, at);
        verify(painting, never()).setArt(any(), anyBoolean());
    }

    @Test void deniedLockLeavesAnExplosionFreeToBreakThePainting() {
        PaintingLock lock = spy(new PaintingLock(plugin, mock(PlatformCompatInterface.class)));
        doReturn("owner").when(lock).owner(painting);
        var event = new HangingBreakEvent(painting, HangingBreakEvent.RemoveCause.EXPLOSION);
        lock.onBreak(event);
        verify(plugin.flags).allowed(PAINTING_LOCK, at);
        assertFalse(event.isCancelled());
    }

    @Test void deniedSlideshowSkipsADueStepAndKeepsTheTimer() throws Exception {
        var platform = mock(PlatformCompatInterface.class);
        var slides = spy(new Slideshow(plugin, platform));
        UUID id = UUID.randomUUID();
        Map<UUID, Long> due = new java.util.HashMap<>();
        due.put(id, 0L);
        GallerySafetyTest.field(slides, "due", due);
        var server = mock(Server.class);
        when(plugin.owner.getServer()).thenReturn(server);
        when(server.getEntity(id)).thenReturn(painting);
        when(painting.isValid()).thenReturn(true);
        doReturn(5).when(slides).seconds(painting);
        when(platform.getNearbyPlayers(at, 32)).thenReturn(List.of(player));
        slides.tick();
        verify(plugin.flags).allowed(SLIDESHOWS, at);
        verify(plugin, never()).advance(any(), any(), anyBoolean(), anyBoolean());
        assertTrue(due.get(id) > 0);
    }

    @Test void deniedBrushPressLeavesCanvasAndEventUntouched() throws Exception {
        var paint = mock(PaintFeature.class);
        GallerySafetyTest.field(paint, "plugin", plugin);
        var painter = paint.new Painter(UUID.randomUUID());
        var frame = mock(ItemFrame.class);
        when(frame.getLocation()).thenReturn(at);
        var artwork = mock(Artwork.class);
        when(paint.painter(player)).thenReturn(painter);
        when(paint.look(player, painter, null)).thenReturn(new PaintFeature.Hit(artwork, frame, 5));
        var event = mock(Cancellable.class);
        doCallRealMethod().when(paint).rightClick(player, event);
        paint.rightClick(player, event);
        verify(plugin.flags).allowedOrTell(PAINT_ARTWORKS, player, at);
        verifyNoInteractions(event, artwork);
        assertFalse(painter.pen.down());
    }

    @Test void deniedTourDoesNotStartOrCloseTheMenu(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        var tours = new GuidedTours(plugin, null, mock(ExhibitionStore.class), dir.resolve("tours.yml"));
        when(plugin.owner.getConfig()).thenReturn(new YamlConfiguration());
        when(player.getLocation()).thenReturn(at);
        tours.start(player, UUID.randomUUID());
        verify(plugin.flags).allowedOrTell(GUIDED_TOURS, player, at);
        assertFalse(tours.touring(player));
        verify(player, never()).closeInventory();
    }
}
