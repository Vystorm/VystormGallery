package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** Wave 3 wishes: many slideshows never change more than max-changes-per-second paintings in one second. */
class SlideshowBudgetTest {
    @Test void onlyTheBudgetChangesPerSecondAndTheLongestWaitingGoFirst() throws Exception {
        GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
        when(plugin.owner.getName()).thenReturn("VystormGallery");
        when(plugin.owner.namespace()).thenReturn("vystormgallery");
        plugin.flags = mock(GalleryFlags.class);
        when(plugin.flags.allowed(any(GalleryFlags.Key.class), any(Location.class))).thenReturn(true);
        var platform = mock(PlatformCompatInterface.class);
        var server = mock(Server.class);
        when(plugin.owner.getServer()).thenReturn(server);
        var slides = spy(new Slideshow(plugin, platform));
        var config = new YamlConfiguration();
        config.set("max-changes-per-second", 2);
        slides.load(config);
        assertEquals(2, slides.budget());

        Location at = new Location(null, 1, 64, 1);
        when(platform.getNearbyPlayers(at, 32)).thenReturn(List.of(mock(Player.class)));
        Map<UUID, Long> due = new HashMap<>();
        Map<UUID, Painting> paintings = new HashMap<>();
        for (int i = 0; i < 5; i++) {
            UUID id = UUID.randomUUID();
            Painting painting = mock(Painting.class);
            when(painting.isValid()).thenReturn(true);
            when(painting.getLocation()).thenReturn(at);
            when(server.getEntity(id)).thenReturn(painting);
            doReturn(10).when(slides).seconds(painting);
            due.put(id, 100L + i); // all due; index 0 waited longest
            paintings.put(id, painting);
        }
        GallerySafetyTest.field(slides, "due", due);
        var oldest = Slideshow.dueFirst(due, System.currentTimeMillis()).subList(0, 2).stream().map(Map.Entry::getKey).toList();

        slides.tick();
        verify(plugin, times(2)).advance(any(), any(), anyBoolean(), anyBoolean());
        for (UUID id : oldest) verify(plugin).advance(eq(paintings.get(id)), any(), anyBoolean(), anyBoolean());
        long stillDue = due.values().stream().filter(t -> t <= System.currentTimeMillis()).count();
        assertEquals(3, stillDue, "the others wait for the next second");

        slides.tick();
        slides.tick();
        verify(plugin, times(5)).advance(any(), any(), anyBoolean(), anyBoolean());
    }

    @Test void zeroMeansNoLimit() throws Exception {
        GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
        when(plugin.owner.getName()).thenReturn("VystormGallery");
        when(plugin.owner.namespace()).thenReturn("vystormgallery");
        var slides = new Slideshow(plugin, mock(PlatformCompatInterface.class));
        var config = new YamlConfiguration();
        config.set("max-changes-per-second", 0);
        slides.load(config);
        assertEquals(0, slides.budget());
        slides.load(new YamlConfiguration());
        assertEquals(20, slides.budget(), "default");
    }

    @Test void dueFirstSortsByWaitingTimeAndSkipsNotYetDue() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var order = Slideshow.dueFirst(Map.of(a, 50L, b, 10L, c, 5_000L), 1_000L).stream().map(Map.Entry::getKey).toList();
        assertEquals(List.of(b, a), order);
    }
}
