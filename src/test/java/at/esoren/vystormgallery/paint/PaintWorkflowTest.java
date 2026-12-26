package at.esoren.vystormgallery.paint;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import at.esoren.vystormgallery.Feature;
import at.esoren.vystormgallery.GalleryFlags;
import at.esoren.vystormgallery.GalleryPlugin;
import at.esoren.vystormgallery.GallerySafetyTest;
import at.esoren.vystormgallery.GalleryTestPlugin;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.ItemFrame;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.map.MapView;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class PaintWorkflowTest {
    @TempDir Path dir;
    final GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
    final API core = mock(API.class, RETURNS_DEEP_STUBS);
    final Lang lang = mock(Lang.class);
    final Player artist = mock(Player.class, RETURNS_DEEP_STUBS);
    final YamlConfiguration config = new YamlConfiguration();
    PaintFeature paint;

    @BeforeEach void setup() throws Exception {
        when(plugin.owner.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.owner.getName()).thenReturn("Gallery");
        when(plugin.owner.namespace()).thenReturn("gallery");
        when(plugin.owner.getConfig()).thenReturn(config);
        when(plugin.owner.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(artist.getUniqueId()).thenReturn(UUID.randomUUID());
        when(artist.hasPermission(PaintFeature.PAINT)).thenReturn(true);
        when(core.data().files()).thenReturn(AtomicFilesInterface.DEFAULT);
        when(lang.component(any(Player.class), anyString(), any(Object[].class))).thenReturn(Component.empty());
        paint = new PaintFeature(plugin, core, lang);
        paint.online = id -> null;
        GallerySafetyTest.field(paint, "tasks", mock(TaskGroup.class));
    }

    @AfterEach void close() { paint.disable(); }

    Artwork create(String name) {
        return paint.store.create(artist.getUniqueId(), "Artist", name, false, 1).artwork();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"SURVIVAL,HAND,1", "SURVIVAL,OFF_HAND,3", "CREATIVE,HAND,4"})
    void framingEmptyMapCreatesOwnedCanvas(GameMode mode, EquipmentSlot hand, int count) throws Exception {
        ItemFrame frame = mock(ItemFrame.class);
        ItemStack held = mock(ItemStack.class), empty = mock(ItemStack.class), canvas = mock(ItemStack.class);
        when(empty.getType()).thenReturn(Material.AIR);
        when(frame.getItem()).thenReturn(empty);
        when(held.getType()).thenReturn(Material.MAP);
        when(held.getAmount()).thenReturn(count);
        when(artist.getInventory().getItem(hand)).thenReturn(held);
        when(artist.getGameMode()).thenReturn(mode);
        when(plugin.mayInteract(artist, frame)).thenReturn(true);
        when(artist.getName()).thenReturn("Artist");
        when(lang.plain(artist, "paint.default-name", "number", 1)).thenReturn("Artwork 1");
        PaintItems items = mock(PaintItems.class);
        GallerySafetyTest.field(paint, "items", items);
        MapView view = mock(MapView.class);
        when(view.getId()).thenReturn(42);
        when(items.canvas(eq(artist), any(Artwork.class), eq(view))).thenReturn(canvas);
        config.set("painting.require-approval", true);
        var click = new PlayerInteractEntityEvent(artist, frame, hand);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createMap(artist.getWorld())).thenReturn(view);
            paint.onFrameClick(click);
        }
        assertTrue(click.isCancelled());
        Artwork work = paint.store.byMap(42);
        assertEquals(artist.getUniqueId(), work.artist);
        assertEquals("Artwork 1", work.name);
        assertEquals(PaintPalette.WHITE, work.canvas().get(0, 0));
        assertFalse(work.approved);
        verify(frame).setItem(canvas);
        verify(lang).send(artist, "paint.framed-hint");
        if (mode == GameMode.CREATIVE) {
            verify(held, never()).setAmount(anyInt());
            verify(artist.getInventory(), never()).setItem(eq(hand), any());
        }
        else if (count == 1) verify(artist.getInventory()).setItem(hand, null);
        else {
            verify(held).setAmount(count - 1);
            verify(artist.getInventory()).setItem(hand, held);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"permission", "region", "protection", "limit",
            "cancelled", "disabled", "painting-off", "filled", "occupied", "fixed", "spectator", "probe"})
    void refusedOrUnrelatedPlacementsPreserveHandAndFrame(String reason) throws Exception {
        ItemFrame frame = mock(ItemFrame.class);
        ItemStack held = mock(ItemStack.class), displayed = mock(ItemStack.class);
        when(frame.getItem()).thenReturn(displayed);
        when(displayed.getType()).thenReturn(reason.equals("occupied") ? Material.STONE : Material.AIR);
        when(held.getType()).thenReturn(reason.equals("filled") ? Material.FILLED_MAP : Material.MAP);
        when(artist.getInventory().getItem(EquipmentSlot.HAND)).thenReturn(held);
        when(artist.hasPermission(PaintFeature.PAINT)).thenReturn(!reason.equals("permission"));
        when(plugin.mayInteract(artist, frame)).thenReturn(!reason.equals("protection"));
        when(frame.isFixed()).thenReturn(reason.equals("fixed"));
        when(artist.getGameMode()).thenReturn(reason.equals("spectator") ? GameMode.SPECTATOR : GameMode.SURVIVAL);
        if (reason.equals("region")) plugin.flags = mock(GalleryFlags.class);
        if (reason.equals("limit")) {
            paint.store.limits(1, 100);
            create("Existing");
            when(lang.plain(artist, "paint.default-name", "number", 2)).thenReturn("Artwork 2");
        }
        if (reason.equals("disabled") || reason.equals("painting-off")) {
            config.set(reason.equals("disabled") ? "painting.empty-map-in-frame" : "painting.enabled", false);
            GalleryTestPlugin.readSwitches(plugin, config);
        }
        PlayerInteractEntityEvent click = reason.equals("probe") ? new Probe(artist, frame)
                : new PlayerInteractEntityEvent(artist, frame, EquipmentSlot.HAND);
        click.setCancelled(reason.equals("cancelled"));
        int before = paint.store.all().size();
        paint.onFrameClick(click);
        assertEquals(java.util.Set.of("permission", "region", "protection", "limit", "cancelled").contains(reason), click.isCancelled());
        assertEquals(before, paint.store.all().size());
        verify(frame, never()).setItem(any());
        verify(held, never()).setAmount(anyInt());
        verify(artist.getInventory(), never()).setItem(eq(EquipmentSlot.HAND), any());
        if (reason.equals("limit")) verify(lang).send(eq(artist), eq("paint.result-limit"), any(Object[].class));
    }

    @Test void pendingMapsRemainRestrictedWhenPaintingIsOff() {
        config.set("painting.require-approval", true);
        config.set("painting.enabled", false);
        assertTrue(paint.approval());
        Artwork work = create("Pending");
        work.approved = false;
        assertEquals(ArtworkMaps.Shown.PENDING, paint.maps.shown(work.id, null));
        assertEquals(ArtworkMaps.Shown.PICTURE, paint.maps.shown(work.id, artist));
    }

    @Test void clearTargetsSelectedWorkAndRetainsUndoAfterQuit() {
        Artwork selected = create("Selected"), last = create("Last");
        selected.canvas().set(0, 0, (byte) 18);
        last.canvas().set(0, 0, (byte) 19);
        paint.painter(artist).current = last;
        paint.clear(artist, selected);
        assertEquals(PaintPalette.WHITE, selected.canvas().get(0, 0));
        assertEquals(19, last.canvas().get(0, 0));
        paint.onQuit(new PlayerQuitEvent(artist, "left"));
        paint.undo(artist, selected, true);
        assertEquals(18, selected.canvas().get(0, 0));
    }

    @Test void failedTargetDoesNotConsumeCooldownAndSecondReportIsAggregated() {
        Player first = reporter(), second = reporter(), staff = reporter();
        when(staff.hasPermission(PaintFeature.MODERATE)).thenReturn(true);
        paint.report(first, "miss");
        assertEquals(Long.MIN_VALUE, paint.painter(first).reportedAt);
        Artwork a = create("Case");
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(java.util.List.of(staff));
            paint.report(first, a, "one");
            paint.report(second, a, "two");
            assertNotEquals(Long.MIN_VALUE, paint.painter(first).reportedAt);
            assertEquals(2, a.reports.size());
            verify(lang, times(1)).send(eq(staff), eq("paint.report-notice"), any(Object[].class));
            paint.report(first, "retry");
            verify(lang).send(eq(first), eq("paint.report-wait"), eq("seconds"), anyLong());
        }
    }

    private Player reporter() {
        Player p = mock(Player.class, RETURNS_DEEP_STUBS);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getName()).thenReturn("Viewer");
        when(p.hasPermission(PaintFeature.PAINT)).thenReturn(true);
        return p;
    }

    @Test void supportLossKeepsMapInFrameForNormalServerDrop() {
        Artwork a = create("Framed");
        var feature = spy(paint);
        var frame = mock(org.bukkit.entity.ItemFrame.class);
        doReturn(a).when(feature).artwork(frame);
        var event = new org.bukkit.event.hanging.HangingBreakEvent(frame, org.bukkit.event.hanging.HangingBreakEvent.RemoveCause.PHYSICS);
        feature.protectBreak(event);
        assertFalse(event.isCancelled());
        verify(frame, never()).setItem(any());
    }

    @Test void reportedDeletionIdentifiesAnotherRemovableWork() {
        Artwork held = create("Held");
        create("Removable");
        paint.store.report(held, UUID.randomUUID(), "Viewer", "review", 1);
        assertEquals(ArtworkStore.Result.REVIEW_HOLD, paint.deleteOwn(artist, held));
        verify(lang).send(artist, "paint.review-hold", "name", "Held", "works", "Removable");
    }

    @Test void anArtworkFrameDeniesStrangersRealClicksAndProbesButOnlyTheClickShowsTheLine() {
        Artwork a = create("Framed");
        paint.store.bind(a, 77);
        ItemFrame frame = mock(ItemFrame.class);
        when(frame.getItem()).thenReturn(mock(ItemStack.class));
        Player stranger = reporter();
        try (var items = mockStatic(PaintItems.class, CALLS_REAL_METHODS)) {
            items.when(() -> PaintItems.mapId(any())).thenReturn(77);
            var click = new PlayerInteractEntityEvent(stranger, frame, EquipmentSlot.HAND);
            paint.protectRotation(click);
            assertTrue(click.isCancelled());
            var probe = new Probe(stranger, frame);
            paint.protectRotation(probe);
            assertTrue(probe.isCancelled(), "another plugin's protection probe gets the same answer");
            var own = new Probe(artist, frame);
            paint.protectRotation(own);
            assertFalse(own.isCancelled(), "the artist may use the frame");
        }
        verify(lang, times(1)).component(eq(stranger), eq("paint.frame-protected"), any(Object[].class));
    }

    /** A protection probe as Core fires it ({@code core.priority().probe()}): a right-click that is no real click. */
    static final class Probe extends PlayerInteractEntityEvent implements Vystorm.vystorm_core._coreMethods.eventRegulator.ProtectionProbe {
        Probe(org.bukkit.entity.Player player, org.bukkit.entity.Entity clicked) { super(player, clicked, EquipmentSlot.HAND); }
        @Override public Kind probeKind() { return Kind.INTERACT_ENTITY; }
        @Override public boolean allowed() { return !isCancelled(); }
    }
}
