package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core._coreMethods.eventRegulator.ProtectionProbe;
import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Gallery asks the protection plugins through Core's protection probe before it locks a painting, changes its motif or
 * starts a slideshow by command or menu: a main-hand right-click on the painting that only the PROTECT handlers see,
 * that no click or brush handler acts on, and that is cancelled (sealed) afterwards so loggers never record it.
 */
class ProtectionProbeTest {
    private final GalleryPlugin gallery = GalleryTestPlugin.mockFullMode();
    private final Plugin protection = EventStageTesting.plugin("AProtectionPlugin");
    private final Painting painting = mock(Painting.class);
    private final Player player = mock(Player.class);
    private final List<String> calls = new ArrayList<>();
    private final List<PlayerInteractEntityEvent> seen = new ArrayList<>();
    private EventStageTesting stages;

    @BeforeEach
    void setUp() throws Exception {
        stages = EventStageTesting.detached();
        when(gallery.owner.getName()).thenReturn("VystormGallery");
        when(gallery.owner.namespace()).thenReturn("vystormgallery");
        when(gallery.owner.isEnabled()).thenReturn(true);
        GallerySafetyTest.field(gallery, "switches", Feature.Switches.without());
        GallerySafetyTest.field(gallery, "lock", new PaintingLock(gallery, mock(PlatformCompatInterface.class)));
        API core = mock(API.class);
        when(core.priority()).thenReturn(stages.priority());
        GallerySafetyTest.field(gallery, "core", core);
        doCallRealMethod().when(gallery).mayInteract(any(Player.class), any(Painting.class));
        doCallRealMethod().when(gallery).handleSharedEvents(any());
        gallery.handleSharedEvents(stages.stages());
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission(anyString())).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(painting.isValid()).thenReturn(true);
        for (EventStage stage : List.of(EventStage.ADJUST, EventStage.ACT, EventStage.FINISH, EventStage.OBSERVE))
            stages.handle(protection, PlayerInteractEntityEvent.class, stage, event -> calls.add(stage.name()));
    }

    private void protectionAnswers(boolean deny) {
        stages.handle(protection, PlayerInteractEntityEvent.class, EventStage.PROTECT, event -> {
            calls.add("PROTECT");
            seen.add(event);
            if (deny) event.setCancelled(true);
        });
    }

    @Test
    void givenNoProtectionDenies_whenGalleryAsks_thenAllowedAndOnlyProtectionSawTheProbe() {
        protectionAnswers(false);
        assertTrue(gallery.mayInteract(player, painting));
        assertEquals(List.of("PROTECT"), calls, "no feature, click or brush handler runs for a probe");
        PlayerInteractEntityEvent probe = seen.getFirst();
        assertTrue(probe instanceof ProtectionProbe, "plugins can tell it from a real click");
        assertSame(player, probe.getPlayer());
        assertSame(painting, probe.getRightClicked());
        assertEquals(EquipmentSlot.HAND, probe.getHand());
        assertTrue(probe.isCancelled(), "sealed: listeners that skip cancelled events (loggers) never see it");
        assertFalse(gallery.probing, "the flag is reset after the probe");
    }

    @Test
    void givenAProtectionDenies_whenGalleryAsks_thenTheChangeIsRefused() {
        protectionAnswers(true);
        assertFalse(gallery.mayInteract(player, painting));
        assertEquals(List.of("PROTECT"), calls);
    }

    @Test
    void givenAnIneligiblePlayer_whenGalleryAsks_thenNoProbeIsFired() {
        protectionAnswers(false);
        when(player.getGameMode()).thenReturn(GameMode.SPECTATOR);
        assertFalse(gallery.mayInteract(player, painting));
        assertTrue(calls.isEmpty());
    }
}
