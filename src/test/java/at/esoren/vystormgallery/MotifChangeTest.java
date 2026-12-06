package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.pack.AssetRequirement;
import Vystorm.vystorm_core.screen.*;
import org.bukkit.Art;
import org.bukkit.Registry;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class MotifChangeTest {
    @Test void edgeToleranceAllowsANearMissButAnExactHitOnAnotherPaintingWins() {
        var world = mock(org.bukkit.World.class);
        var eye = new org.bukkit.Location(world, 0, 1.5, 0);
        var player = mock(Player.class);
        var painting = mock(Painting.class);
        var other = mock(Painting.class);
        var wall = new org.bukkit.util.RayTraceResult(eye.toVector(), mock(org.bukkit.block.Block.class), BlockFace.NORTH);
        when(world.rayTrace(eq(eye), any(), eq(6d), any(), eq(true), eq(0d), any()))
                .thenReturn(wall, new org.bukkit.util.RayTraceResult(eye.toVector(), other), wall);
        when(world.rayTrace(eq(eye), any(), eq(6d), any(), eq(true), eq(1.0 / 16), any()))
                .thenReturn(new org.bukkit.util.RayTraceResult(eye.toVector(), painting), wall);
        assertSame(painting, PaintingSight.target(player, eye, 6));
        assertSame(other, PaintingSight.target(player, eye, 6));
        assertNull(PaintingSight.target(player, eye, 6));
    }

    @Test void growingAndShrinkingKeepTheSameAttachmentOnEveryWall() {
        for (BlockFace back : List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
            var box = BoundingBox.of(new org.bukkit.util.Vector(.5, 1.5, .5),
                    back.getModX() == 0 ? .5 : .03125, .5, back.getModZ() == 0 ? .5 : .03125);
            var larger = PaintingFit.footprint(box, back, 1, 1, 4, 2);
            assertEquals(2, larger.getCenterY());
            assertEquals(.5 - .5 * back.getModZ(), larger.getCenterX());
            assertEquals(.5 + .5 * back.getModX(), larger.getCenterZ());
            assertEquals(box, PaintingFit.footprint(larger, back, 4, 2, 1, 1));
        }
    }

    @Test void missingPackGoesStraightToChestAndScreenClickAppliesTheVisibleTile() {
        GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
        var player = mock(Player.class);
        var painting = mock(Painting.class);
        var id = UUID.randomUUID();
        when(painting.getUniqueId()).thenReturn(id);
        var motifs = IntStream.range(0, 9).mapToObj(i -> new Cycle.Variant("test:art" + i, 1, 1)).toList();
        var core = mock(API.class, RETURNS_DEEP_STUBS);
        var packs = core.ressource().packs();
        var needed = AssetRequirement.of("vystorm_screens", "vystormgallery_motifs");
        when(packs.hasRequiredAssets(player, needed)).thenReturn(false, true);
        MotifScreen.open(plugin, core, player, painting, motifs);
        verify(plugin).changeChest(player, painting, motifs, 0);
        var lang = mock(Vystorm.vystorm_core.lang.Lang.class);
        when(plugin.lang()).thenReturn(lang);
        var screens = core.gui().screens().of(plugin.owner);
        when(screens.open(eq(player), any())).thenReturn(ScreenOpenResult.opened(ScreenSpec.Mode.PINNED));
        try (var statics = mockStatic(GalleryPlugin.class, CALLS_REAL_METHODS)) {
            Registry<Art> registry = mock(Registry.class);
            statics.when(GalleryPlugin::arts).thenReturn(registry);
            MotifScreen.open(plugin, core, player, painting, motifs);
            var captured = ArgumentCaptor.forClass(ScreenSpec.class);
            verify(screens).open(eq(player), captured.capture());
            var spec = captured.getValue();
            assertTrue(spec.layout().widgets().stream().anyMatch(w -> w.id().equals("tile-7") && w.clickable()));
            var session = mock(ScreenSession.class);
            spec.onInput().accept(session, new ScreenInput.Click("next", 0, 0, false));
            verify(session).setLayout(any());
            spec.onInput().accept(session, new ScreenInput.Click("tile-0", 0, 0, false));
            verify(plugin, never()).choose(any(), any(), anyString());
            spec.onInput().accept(session, new ScreenInput.Click("tile-8", 0, 0, false));
            verify(session).close();
            verify(plugin).choose(player, id, "test:art8");
        }
    }
}
