package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core.panel.*;
import com.google.gson.JsonObject;
import java.util.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class MotifPanelTest {
    private MotifPanel.Overview overview(boolean controls) {
        return new MotifPanel.Overview(UUID.randomUUID(), List.of(
                new MotifPanel.Row("minecraft:kebab", "Kebab", "1×1", false),
                new MotifPanel.Row("minecraft:pool", "Pool", "2×1", true)), "minecraft:pool", controls, controls, true, "Alex", controls, 30, 5, 3600, 30);
    }
    private JsonObject write(MotifPanel.Overview overview, String selected, int page, String language) throws Exception {
        return PanelTesting.render(MotifPanel.panel(PanelTestSupport.context(mock(Player.class), language), overview, selected, page,
                mock(MotifPanel.Actions.class), (a, v) -> Result.ok(), (a, v) -> Result.ok()));
    }
    @Test void slideshowSettingsKeepTheirReleasedTabPosition() throws Exception {
        var doc = write(overview(true), "minecraft:pool", 0, "en");
        var settings = PanelTesting.find(doc, "motif-tabs").getAsJsonArray("tabs").get(1).getAsJsonObject();
        assertEquals("settings", settings.get("id").getAsString());
        assertFalse(PanelTesting.find(settings, "slideshow").has("confirm"));
    }

    @Test void menuPolish_moreTabHasFilterFirstAndNoSubtitle() throws Exception {
        var doc = write(overview(true), "minecraft:pool", 0, "en");
        var tabs = PanelTesting.find(doc, "motif-tabs").getAsJsonArray("tabs");
        var more = tabs.get(tabs.size() - 1).getAsJsonObject();
        assertEquals("browse-tools", more.get("id").getAsString());
        String text = more.toString();
        assertTrue(text.contains("More"), text);
        assertTrue(text.indexOf("\"filter\"") < text.indexOf("\"hub\""), text);
        assertFalse(doc.toString().contains("Select a motif to see its details"));
    }
    @Test void givenSelectedMotif_whenRendered_thenDetailsCurrentStateAndControlsAreShown() throws Exception {
        JsonObject doc = write(overview(true), "minecraft:pool", 0, "en");
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("motifs", "motif-stats", "current", "apply", "favourite", "lock", "slideshow", "interval", "hub", "filter")));
        assertEquals("minecraft:pool", PanelTesting.find(doc, "motifs").get("selected").getAsString());
        assertTrue(doc.toString().contains("2×1") && doc.toString().contains("Alex"));
        assertEquals("Hang this motif", PanelTesting.plain(PanelTesting.find(doc, "apply").get("label")));
        assertTrue(PanelTesting.find(doc, "favourite").get("value").getAsBoolean());
        JsonObject interval = PanelTesting.find(doc, "interval");
        assertEquals(5, interval.get("min").getAsInt()); assertEquals(3600, interval.get("max").getAsInt());
        assertEquals(30, interval.get("value").getAsInt());
    }
    @Test void givenThePaintingSettings_whenRendered_thenTheyAreAListWithANameAndADescriptionPerRowInEveryLanguage() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            JsonObject doc = write(overview(true), "minecraft:pool", 0, code);
            JsonObject section = section(doc, "lock");
            assertNotNull(section, code);
            assertEquals("list", section.get("layout").getAsString(), code);
            for (String id : List.of("lock", "slideshow")) {
                JsonObject toggle = PanelTesting.find(doc, id);
                assertFalse(PanelTesting.plain(toggle.get("label")).isBlank(), code + " " + id);
                assertFalse(PanelTesting.plain(toggle.get("description")).isBlank(), code + " " + id);
            }
            for (String id : List.of("interval", "next-interval")) {
                JsonObject element = PanelTesting.find(doc, id);
                assertFalse(PanelTesting.plain(element.get("label")).isBlank(), code + " " + id);
                assertFalse(element.getAsJsonArray("tooltip").isEmpty(), code + " " + id);
                assertFalse(PanelTesting.plain(element.getAsJsonArray("tooltip").get(0)).isBlank(), code + " " + id);
            }
            assertFalse(doc.toString().contains("panel."), code);
        }
    }

    /** The section that directly holds the element with the id. */
    private static JsonObject section(com.google.gson.JsonElement node, String childId) {
        if (node instanceof com.google.gson.JsonArray array) {
            for (var item : array) { JsonObject found = section(item, childId); if (found != null) return found; }
        } else if (node instanceof JsonObject object) {
            if (object.has("children") && object.get("children").isJsonArray())
                for (var child : object.getAsJsonArray("children"))
                    if (child.isJsonObject() && child.getAsJsonObject().has("id") && child.getAsJsonObject().get("id").getAsString().endsWith(childId)
                            && object.has("layout")) return object;
            for (var entry : object.entrySet()) { JsonObject found = section(entry.getValue(), childId); if (found != null) return found; }
        }
        return null;
    }

    @Test void givenUnavailableFeatures_whenRendered_thenTheirControlsAreAbsent() throws Exception {
        var ids = PanelTesting.ids(write(overview(false), null, 0, "en"));
        for (String id : List.of("favourite", "lock", "slideshow", "interval")) assertFalse(ids.contains(id));
        assertTrue(ids.contains("apply"));
    }
    @Test void givenManyMotifsAndStaleSelection_whenRendered_thenPageIsBoundedAndSelectionRecovers() throws Exception {
        List<MotifPanel.Row> rows = new ArrayList<>();
        for (int i = 0; i < 23; i++) rows.add(new MotifPanel.Row("custom:motif_" + i, "Motif " + i, "1×1", false));
        var o = new MotifPanel.Overview(UUID.randomUUID(), rows, "custom:motif_0", false, false, false, "", false, 0, 5, 3600, 30);
        var doc = write(o, "removed:key", 100, "en");
        assertEquals(5, PanelTesting.find(doc, "motifs").getAsJsonArray("items").size());
        assertEquals("custom:motif_18", PanelTesting.find(doc, "motifs").get("selected").getAsString());
        assertTrue(PanelTesting.find(doc, "next").get("disabled").getAsBoolean());
        assertFalse(PanelTesting.find(doc, "previous").get("disabled").getAsBoolean());
    }
    @Test void givenNoMotifs_whenRendered_thenNoApplyActionExists() throws Exception {
        var o = new MotifPanel.Overview(UUID.randomUUID(), List.of(), "missing:key", false, false, false, "", false, 0, 5, 3600, 30);
        var doc = write(o, null, -20, "en");
        assertNull(PanelTesting.find(doc, "apply"));
        assertTrue(doc.toString().contains("No other motif fits here."));
    }
    private MotifPanel.Overview withPlaylist(List<MotifPanel.Row> entries, boolean currentListed) {
        var o = overview(true);
        return new MotifPanel.Overview(o.painting(), o.rows(), o.current(), true, true, true, "Alex", true, 30, 5, 3600, 30,
                new MotifPanel.Playlist(entries, currentListed, SlideshowPlaylist.MAX), true, true);
    }
    private static final List<MotifPanel.Row> ENTRIES = List.of(
            new MotifPanel.Row("minecraft:kebab", "Kebab", "1×1", false),
            new MotifPanel.Row("minecraft:pool", "Pool", "2×1", false),
            new MotifPanel.Row("minecraft:sea", "Sea", "2×1", false));
    private JsonObject writeListed(MotifPanel.Overview o, String listed, String language) throws Exception {
        return PanelTesting.render(MotifPanel.panel(PanelTestSupport.context(mock(Player.class), language), o, o.current(), 0,
                mock(MotifPanel.Actions.class), (a, v) -> Result.ok(), (a, v) -> Result.ok(), listed, (a, v) -> Result.ok()));
    }
    private static final List<String> NEW_LABELS = List.of("playlist-first", "playlist-last", "playlist-remove", "playlist-add", "playlist-clear", "random", "undo");

    @Test void givenAPlaylist_whenRendered_thenTheTabListsItInOrderWithMoveRemoveAddClearRandomAndUndo() throws Exception {
        JsonObject doc = writeListed(withPlaylist(ENTRIES, true), "minecraft:sea", "en");
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("playlist", "playlist-stats", "playlist-first", "playlist-last", "playlist-remove",
                "playlist-add", "playlist-clear", "random", "undo")), PanelTesting.ids(doc).toString());
        var items = PanelTesting.find(doc, "playlist").getAsJsonArray("items");
        assertEquals(3, items.size());
        assertTrue(items.get(0).toString().contains("minecraft:kebab") && items.get(2).toString().contains("minecraft:sea"));
        assertEquals("minecraft:sea", PanelTesting.find(doc, "playlist").get("selected").getAsString());
        assertTrue(doc.toString().contains("3 / 3"));
        // the last entry cannot move further back; the current motif is already listed
        assertTrue(PanelTesting.find(doc, "playlist-last").get("disabled").getAsBoolean());
        assertFalse(PanelTesting.find(doc, "playlist-first").has("disabled") && PanelTesting.find(doc, "playlist-first").get("disabled").getAsBoolean());
        assertTrue(PanelTesting.find(doc, "playlist-add").get("disabled").getAsBoolean());
        assertTrue(PanelTesting.find(doc, "playlist-clear").has("confirm"), PanelTesting.find(doc, "playlist-clear").toString());
    }
    @Test void givenAnEmptyPlaylist_whenRendered_thenOnlyAddIsActiveAndNoEntryButtonsExist() throws Exception {
        JsonObject doc = writeListed(withPlaylist(List.of(), false), null, "en");
        assertNull(PanelTesting.find(doc, "playlist-first"));
        assertNull(PanelTesting.find(doc, "playlist-remove"));
        JsonObject add = PanelTesting.find(doc, "playlist-add");
        assertFalse(add.has("disabled") && add.get("disabled").getAsBoolean());
        assertTrue(PanelTesting.find(doc, "playlist-clear").get("disabled").getAsBoolean());
        assertTrue(doc.toString().contains("No playlist yet"));
    }
    @Test void givenNoPlaylistRandomOrUndo_whenRendered_thenTheirPartsAreAbsent() throws Exception {
        var ids = PanelTesting.ids(write(overview(true), "minecraft:pool", 0, "en"));
        for (String id : List.of("playlist", "playlist-add", "playlist-clear", "random", "undo")) assertFalse(ids.contains(id), id);
    }
    @Test void givenAllLanguages_whenThePlaylistIsRendered_thenNewLabelsAreTranslatedAndFitATile() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            var ctx = PanelTestSupport.context(mock(Player.class), code);
            JsonObject doc = writeListed(withPlaylist(ENTRIES, false), "minecraft:pool", code);
            for (String id : NEW_LABELS) {
                String label = PanelTesting.plain(PanelTesting.find(doc, id).get("label"));
                assertEquals(ctx.text("panel." + id), label, code + " " + id);
                assertFalse(label.isBlank(), code + " " + id);
                assertTrue(label.length() <= 14, code + " " + id + " too long: " + label);
            }
            assertTrue(ctx.text("panel.playlist").length() <= 14, code);
            assertFalse(doc.toString().contains("panel."), code);
        }
    }
    @Test void givenAllLanguages_whenRendered_thenLabelsAreTranslatedAndSchemaIsValid() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            var ctx = PanelTestSupport.context(mock(Player.class), code);
            var doc = write(overview(true), "minecraft:pool", 0, code);
            String label = PanelTesting.plain(PanelTesting.find(doc, "apply").get("label"));
            assertEquals(ctx.text("panel.apply"), label);
            if (!code.equals("en")) assertNotEquals("Hang this motif", label);
            assertFalse(doc.toString().contains("panel."), doc.toString());
        }
    }
}
