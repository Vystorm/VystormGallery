package at.esoren.vystormgallery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.lang.Lang;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.persistence.PersistentDataType;

import static org.junit.jupiter.api.Assertions.*;

class GuidedToursTest {
    @Test
    void givenDistance_whenAdvancing_thenOnlyInsideRadiusMovesOn() {
        assertEquals(1, GuidedTours.advance(0, 9, 4));
        assertEquals(1, GuidedTours.advance(0, 16, 4), "exactly at the radius counts");
        assertEquals(0, GuidedTours.advance(0, 16.5, 4));
    }

    @TempDir Path dir;

    @Test void migratedCaptionsAreIndependentAcrossShowsAndRestarts() throws Exception {
        var plugin = GalleryTestPlugin.mockFullMode();
        when(plugin.owner.getName()).thenReturn("Gallery");
        when(plugin.owner.namespace()).thenReturn("gallery");
        when(plugin.owner.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        var data = new ExhibitionStore(dir.resolve("shows.yml"), plugin.owner.getLogger(), AtomicFilesInterface.DEFAULT);
        UUID curator = UUID.randomUUID(), entity = UUID.randomUUID();
        var stop = new ExhibitionStore.PaintingRef(entity, UUID.randomUUID(), 1, 2, 3, "minecraft:kebab");
        for (String name : List.of("One", "Two")) {
            data.create(curator, name);
            data.painting(curator, data.own(curator, name).id(), stop, true);
        }
        Path file = dir.resolve("tours.yml");
        Files.writeString(file, "captions:\n  " + entity + ": Original\n");
        var tours = new GuidedTours(plugin, AtomicFilesInterface.DEFAULT, data, file);
        UUID one = data.own(curator, "One").id(), two = data.own(curator, "Two").id();
        assertEquals("Original", tours.caption(one, entity));
        assertTrue(tours.caption(one, entity, "Changed"));
        tours = new GuidedTours(plugin, AtomicFilesInterface.DEFAULT, data, file);
        assertEquals("Original", tours.caption(two, entity));
        assertEquals("Changed", tours.caption(one, entity));
    }

    @Test void adjacentStopsRequireFacingAndExplicitAdvanceAndCheckpointSurvivesDisconnect() {
        var plugin = GalleryTestPlugin.mockFullMode();
        when(plugin.owner.getName()).thenReturn("Gallery");
        when(plugin.owner.namespace()).thenReturn("gallery");
        when(plugin.owner.getConfig()).thenReturn(new YamlConfiguration());
        var lang = mock(Lang.class);
        when(plugin.lang()).thenReturn(lang);
        var world = mock(World.class);
        UUID worldId = UUID.randomUUID(), showId = UUID.randomUUID(), visitor = UUID.randomUUID();
        var first = new ExhibitionStore.PaintingRef(UUID.randomUUID(), worldId, 0, 0, 0, "minecraft:kebab");
        var second = new ExhibitionStore.PaintingRef(UUID.randomUUID(), worldId, 0, 0, 0, "minecraft:pool");
        var show = new ExhibitionStore.Exhibition(showId, visitor, "show", "Show", "", true, List.of(first, second), Set.of());
        var data = mock(ExhibitionStore.class);
        when(data.get(showId)).thenReturn(show);
        var player = mock(Player.class, RETURNS_DEEP_STUBS);
        when(player.getUniqueId()).thenReturn(visitor);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 0, 0, 0));
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        var bag = new HashMap<NamespacedKey, String>();
        var pdc = player.getPersistentDataContainer();
        doAnswer(i -> { bag.put(i.getArgument(0), i.getArgument(2)); return null; })
                .when(pdc).set(any(), eq(PersistentDataType.STRING), anyString());
        when(pdc.get(any(), eq(PersistentDataType.STRING))).thenAnswer(i -> bag.get(i.getArgument(0)));
        var painting = mock(Painting.class);
        when(plugin.stopEntity(eq(world), any())).thenReturn(painting);
        when(plugin.stopTitle(eq(painting), any(), eq(player))).thenReturn("Current title");
        var tours = new GuidedTours(plugin, AtomicFilesInterface.DEFAULT, data, dir.resolve("tours.yml"));
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld(worldId)).thenReturn(world);
            bukkit.when(() -> Bukkit.getPlayer(visitor)).thenReturn(player);
            tours.start(player, showId);
            tours.tick();
            tours.next(player, false);
            assertTrue(bag.values().iterator().next().contains(first.entity().toString()));
            when(plugin.facingStop(player, first.entity())).thenReturn(true);
            tours.next(player, false);
            assertTrue(bag.values().iterator().next().contains(second.entity().toString()));
            tours.quit(new org.bukkit.event.player.PlayerQuitEvent(player, "left"));
            assertFalse(tours.touring(player));
            tours.resume(player);
            assertTrue(tours.touring(player));
            when(plugin.stopEntity(world, second.entity())).thenReturn(null);
            tours.next(player, true);
            assertFalse(tours.touring(player));
            verify(player, never()).giveExp(anyInt());
        }
    }

    @Test
    void givenCaptions_whenValidated_thenLengthAndControlCharactersChecked() {
        assertTrue(ExhibitionStore.text("A quiet harbour at dawn", GuidedTours.MAX_CAPTION, false));
        assertFalse(ExhibitionStore.text("x".repeat(GuidedTours.MAX_CAPTION + 1), GuidedTours.MAX_CAPTION, false));
        assertFalse(ExhibitionStore.text("bad\u00a7c colour", GuidedTours.MAX_CAPTION, false));
    }
}
