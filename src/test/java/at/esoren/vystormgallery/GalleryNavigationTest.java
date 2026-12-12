package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static at.esoren.vystormgallery.GallerySafetyTest.field;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.lang.Lang;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;

class GalleryNavigationTest {
    final GalleryPlugin plugin = GalleryTestPlugin.mockFullMode();
    final API core = mock(API.class, RETURNS_DEEP_STUBS);
    final Lang lang = mock(Lang.class);
    final Player player = mock(Player.class);
    final ExhibitionStore store = mock(ExhibitionStore.class);
    final Exhibitions shows = spy(new Exhibitions(plugin, core, store));
    final UUID viewer = UUID.randomUUID(), id = UUID.randomUUID();

    @BeforeEach void setup() throws Exception {
        field(plugin, "core", core);
        field(plugin, "lang", lang);
        field(plugin, "exhibitions", shows);
        when(plugin.lang()).thenReturn(lang);
        when(lang.ref(anyString())).thenAnswer(i -> i.getArgument(0));
        when(lang.component(eq(player), anyString(), any(Object[].class))).thenAnswer(i -> Component.text(i.<String>getArgument(1)));
        when(player.getUniqueId()).thenReturn(viewer);
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission(anyString())).thenReturn(true);
    }

    @Test void rootOpensPickerForPaintingAndHubOtherwise() {
        doCallRealMethod().when(plugin).handle(player, "vgallery");
        plugin.handle(player, "vgallery");
        verify(plugin).hub(player);
        Painting painting = mock(Painting.class);
        when(plugin.lookedAt(player)).thenReturn(painting);
        plugin.handle(player, "vgallery");
        verify(plugin).openMenu(player, painting, -1);
    }

    @Test void hubButtonsUseAlbumShowsArtworksReportAndMainMenu() throws Exception {
        PaintFeature paint = mock(PaintFeature.class);
        PaintMenus menus = mock(PaintMenus.class);
        field(plugin, "paint", paint);
        field(paint, "menus", menus);
        when(paint.on()).thenReturn(true);
        when(plugin.albumEnabled()).thenReturn(true);
        Artwork target = new Artwork(id, UUID.randomUUID(), "Alex", "Lake", 1);
        when(paint.reportable(player)).thenReturn(target);
        doNothing().when(shows).list(player, 0);
        doCallRealMethod().when(plugin).hub(player);
        plugin.hub(player);
        var request = ArgumentCaptor.forClass(DialogRequest.class);
        verify(core.dialogs()).open(eq(plugin.owner), eq(player), request.capture());
        request.getValue().buttons().forEach(b -> b.action().accept(player, null));
        verify(plugin).openAlbum(player);
        verify(shows).list(player, 0);
        verify(menus).openMine(player);
        verify(paint).askReport(player, target);
        verify(player).performCommand("vmenu");
    }

    @Test void removalDefersMutationAndCancelRestoresChestPage() {
        var stop = new ExhibitionStore.PaintingRef(UUID.randomUUID(), UUID.randomUUID(), 1, 2, 3, "custom:lake");
        when(store.painting(viewer, id, stop, false)).thenReturn(ExhibitionStore.Result.SAVED);
        doNothing().when(shows).openChest(player, id, 1);
        shows.confirmRemoval(player, id, stop, 1);
        var confirm = ArgumentCaptor.forClass(Runnable.class);
        var cancel = ArgumentCaptor.forClass(Runnable.class);
        verify(core.dialogs()).confirm(eq(plugin.owner), eq(player), eq("panel.remove"), any(), confirm.capture(), cancel.capture(), any());
        cancel.getValue().run();
        verify(shows).openChest(player, id, 1);
        verify(store, never()).painting(any(), any(), any(), anyBoolean());
        confirm.getValue().run();
        verify(store).painting(viewer, id, stop, false);
    }

    @Test void staffWithdrawalRequiresReasonAndModeratorPermission() {
        var owner = UUID.randomUUID();
        when(store.get(id)).thenReturn(new ExhibitionStore.Exhibition(id, owner, "Show", "Show", "", true, List.of(), Set.of()));
        when(store.publish(owner, id, false)).thenReturn(ExhibitionStore.Result.SAVED);
        when(plugin.owner.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        shows.command(player, "unpublish " + id);
        verify(store, never()).publish(any(), any(), anyBoolean());
        when(player.hasPermission("vystormgallery.paint.moderate")).thenReturn(false);
        shows.command(player, "unpublish " + id + " inappropriate title");
        verify(store, never()).publish(any(), any(), anyBoolean());
        when(player.hasPermission("vystormgallery.paint.moderate")).thenReturn(true);
        shows.command(player, "unpublish " + id + " inappropriate title");
        verify(store).publish(owner, id, false);
    }

    @Test void createWithASpaceInTheNameExplainsTheNameRuleInsteadOfNotFound() {
        doNothing().when(shows).list(player, 0);
        when(store.create(viewer, "My Show")).thenReturn(ExhibitionStore.Result.INVALID);
        when(store.create(viewer, "Lake")).thenReturn(ExhibitionStore.Result.SAVED);
        shows.command(player, "create  My Show ");
        verify(store).create(viewer, "My Show");
        verify(store, never()).own(any(), any());
        verify(lang).send(eq(player), eq("exhibitions.result-invalid"), any(Object[].class));
        verify(lang, never()).send(eq(player), eq("exhibitions.result-missing"), any(Object[].class));
        verify(lang).send(player, "exhibitions.name-prompt");
        shows.command(player, "create Lake");
        verify(store).create(viewer, "Lake");
        verify(lang).send(eq(player), eq("exhibitions.result-saved"), any(Object[].class));
        verify(lang, times(1)).send(player, "exhibitions.name-prompt");
    }

    @Test void theRealNameRuleRefusesSpacesButAcceptsLettersOfEveryScript(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        var real = new ExhibitionStore(dir.resolve("exhibitions.yml"), java.util.logging.Logger.getAnonymousLogger(),
                Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        assertEquals(ExhibitionStore.Result.INVALID, real.create(viewer, "My Show"));
        assertEquals(ExhibitionStore.Result.SAVED, real.create(viewer, "Выставка"));
        assertEquals(ExhibitionStore.Result.SAVED, real.create(viewer, "画展"));
    }

    @Test void selectedStopCaptionRechecksMembershipAndOwnershipOnSubmit() {
        GuidedTours tours = mock(GuidedTours.class);
        when(plugin.tours()).thenReturn(tours);
        var stop = new ExhibitionStore.PaintingRef(UUID.randomUUID(), UUID.randomUUID(), 1, 2, 3, "custom:lake");
        when(store.get(id)).thenReturn(new ExhibitionStore.Exhibition(id, viewer, "lake", "Lake", "", false, List.of(stop), Set.of()));
        doNothing().when(shows).open(player, id, 0);
        shows.editCaption(player, id, stop.entity(), 0);
        var submit = ArgumentCaptor.forClass(Consumer.class);
        verify(core.dialogs()).prompt(any(), eq(player), any(), eq("exhibitions.edit-caption"), eq(""), submit.capture(), any(), any());
        submit.getValue().accept("Blue water");
        verify(tours).caption(id, stop.entity(), "Blue water");
        when(store.get(id)).thenReturn(null);
        submit.getValue().accept("Stale edit");
        verify(tours, never()).caption(id, stop.entity(), "Stale edit");
    }

    @Test void filterSearchesBeyondFirstPageAndClearingRestoresEntries() {
        List<ExhibitionStore.Exhibition> entries = new ArrayList<>();
        for (int i = 0; i < 60; i++) entries.add(new ExhibitionStore.Exhibition(UUID.randomUUID(), viewer, "show" + i,
                i == 59 ? "Hidden Lake" : "Mountains", "", true, List.of(), Set.of()));
        when(store.visible(viewer)).thenReturn(entries);
        doNothing().when(shows).list(player, 0);
        shows.filter(player);
        var submit = ArgumentCaptor.forClass(Consumer.class);
        verify(core.dialogs()).prompt(any(), eq(player), eq("qol.filter"), any(), any(), submit.capture(), any(), any());
        submit.getValue().accept(" LAKE ");
        assertEquals(List.of(entries.getLast()), shows.filtered(player));
        assertEquals("qol.clear-filter", shows.filter.label(player));
        shows.filter(player);
        assertEquals(entries, shows.filtered(player));
    }

    @Test void publicShowCommandsUseSameOpenAndTourAsTheMenu() {
        GuidedTours tours = mock(GuidedTours.class);
        when(plugin.tours()).thenReturn(tours);
        when(store.visible(viewer)).thenReturn(List.of(new ExhibitionStore.Exhibition(id, UUID.randomUUID(), "lake", "Lake", "", true, List.of(), Set.of())));
        doNothing().when(shows).open(player, id, 0);
        shows.command(player, "open LaKe");
        verify(shows).open(player, id, 0);
        shows.command(player, "tour LAKE");
        verify(tours).start(player, id);
        shows.command(player, "add lake");
        verify(plugin, never()).lookedAt(player);
    }

    @Test void sameNameShowsOfferOwnerChoicesBeforeStartingATour() {
        var tours = mock(GuidedTours.class);
        when(plugin.tours()).thenReturn(tours);
        var first = new ExhibitionStore.Exhibition(id, viewer, "lake", "Lake", "", false, List.of(), Set.of());
        var second = new ExhibitionStore.Exhibition(UUID.randomUUID(), UUID.randomUUID(), "lake", "Lake", "", true, List.of(), Set.of());
        when(store.visible(viewer)).thenReturn(List.of(first, second));
        when(plugin.rankingName(first.owner())).thenReturn("Alex");
        when(plugin.rankingName(second.owner())).thenReturn("Robin");
        var platform = core.compat().platform();
        var inventory = mock(org.bukkit.inventory.Inventory.class);
        when(platform.createInventory(any(), eq(54), eq(Component.text("lake")))).thenReturn(inventory);
        var meta = mock(org.bukkit.inventory.meta.ItemMeta.class);
        doAnswer(i -> { i.<Consumer<org.bukkit.inventory.meta.ItemMeta>>getArgument(1).accept(meta); return true; })
                .when(platform).editMeta(any(), any());
        try (var items = mockConstruction(org.bukkit.inventory.ItemStack.class)) {
            shows.command(player, "tour lake");
            verify(player).openInventory(inventory);
            verifyNoInteractions(tours);
            verify(platform).displayName(eq(meta), argThat(c -> c instanceof net.kyori.adventure.text.TextComponent t && t.content().equals("Lake — Alex")));
            verify(platform).displayName(eq(meta), argThat(c -> c instanceof net.kyori.adventure.text.TextComponent t && t.content().equals("Lake — Robin")));
        }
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

    @Test void motifCompletionUsesPickerCandidatesAndHonoursTheFeatureSwitch() throws Exception {
        Painting painting = mock(Painting.class);
        when(plugin.lookedAt(player)).thenReturn(painting);
        when(plugin.motifCandidates(player, painting)).thenReturn(List.of(new Cycle.Variant("minecraft:pool", 2, 1), new Cycle.Variant("custom:lake", 2, 1)));
        doCallRealMethod().when(plugin).motifs(player);
        assertEquals(List.of("pool", "custom:lake"), plugin.motifs(player));
        field(plugin, "switches", Feature.Switches.without(Feature.MOTIF_MENU));
        assertEquals(List.of(), plugin.motifs(player));
    }

    @Test void reportPromptKeepsTheOriginalTargetAndOptionalReason() throws Exception {
        PaintFeature paint = mock(PaintFeature.class);
        field(paint, "core", core);
        field(paint, "plugin", plugin);
        field(paint, "lang", lang);
        Artwork art = new Artwork(id, UUID.randomUUID(), "Alex", "Lake", 1);
        doCallRealMethod().when(paint).askReport(player, art);
        paint.askReport(player, art);
        var submit = ArgumentCaptor.forClass(Consumer.class);
        verify(core.dialogs()).prompt(any(), eq(player), any(), eq("qol.reason"), eq(""), submit.capture(), any(), any());
        when(paint.reportable(player)).thenReturn(art);
        submit.getValue().accept("");
        verify(paint).report(player, "");
        when(paint.reportable(player)).thenReturn(null);
        submit.getValue().accept("other");
        verify(paint, never()).report(player, "other");
    }

    @Test void commandAndChestClearWaitForTheSameConfirmation() throws Exception {
        SlideshowPlaylist playlist = mock(SlideshowPlaylist.class);
        field(plugin, "playlist", playlist);
        Painting painting = mock(Painting.class);
        when(painting.getUniqueId()).thenReturn(id);
        when(plugin.lookedAt(player)).thenReturn(painting);
        when(plugin.panelPainting(player, id)).thenReturn(painting);
        when(plugin.playlistsAvailable(player)).thenReturn(true);
        when(playlist.read(painting)).thenReturn(List.of("a", "b"));
        doCallRealMethod().when(plugin).handle(player, "vgallery", "playlist", "clear");
        doCallRealMethod().when(plugin).confirmPlaylistClear(player, painting, 0);
        plugin.handle(player, "vgallery", "playlist", "clear");
        verify(lang).plain(player, "panel.playlist-clear-confirm", "count", 2);
        var confirm = ArgumentCaptor.forClass(Runnable.class);
        verify(core.dialogs()).confirm(any(), eq(player), any(), any(), confirm.capture(), any(), any());
        verify(playlist, never()).change(any(), any(), any(), any());
        confirm.getValue().run();
        verify(plugin).playlistClick(player, id, "clear", null, 0);
    }
}
