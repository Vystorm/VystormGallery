package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The chest form of the Playlist tab (1.21.0): click mapping and sizes. */
class PlaylistMenuTest {
    @SuppressWarnings("unchecked")
    private static PlaylistMenu menu(List<String> entries, Map<Integer, String> buttons) throws Exception {
        var constructor = PlaylistMenu.class.getDeclaredConstructor(UUID.class, int.class, int.class, int.class, boolean.class);
        constructor.setAccessible(true);
        PlaylistMenu menu = constructor.newInstance(UUID.randomUUID(), 0, 1, 18, false);
        var keys = PlaylistMenu.class.getDeclaredField("keys"); keys.setAccessible(true);
        ((List<String>) keys.get(menu)).addAll(entries);
        var map = PlaylistMenu.class.getDeclaredField("buttons"); map.setAccessible(true);
        ((Map<Integer, String>) map.get(menu)).putAll(buttons);
        return menu;
    }

    @Test
    void givenEntryClicks_whenMapped_thenLeftMovesFirstRightMovesLastShiftRemoves() throws Exception {
        PlaylistMenu menu = menu(List.of("pack:a", "pack:b"), Map.of(18 + PlaylistMenu.CLEAR, "ask-clear", 18 + PlaylistMenu.ADD, "add"));
        assertArrayEquals(new String[] {"first", "pack:b"}, menu.action(1, false, false));
        assertArrayEquals(new String[] {"last", "pack:a"}, menu.action(0, false, true));
        assertArrayEquals(new String[] {"remove", "pack:a"}, menu.action(0, true, true));
        assertArrayEquals(new String[] {"ask-clear", null}, menu.action(18 + PlaylistMenu.CLEAR, false, false));
        assertArrayEquals(new String[] {"add", null}, menu.action(18 + PlaylistMenu.ADD, true, false));
        assertNull(menu.action(5, false, false), "an empty slot does nothing");
        assertNull(menu.action(-999, false, false));
    }

    @Test
    void givenEntryCounts_whenSized_thenEntriesAndTheBottomRowFitAndFullListsArePaged() {
        assertEquals(18, PlaylistMenu.size(0));
        assertEquals(18, PlaylistMenu.size(9));
        assertEquals(27, PlaylistMenu.size(10));
        assertEquals(54, PlaylistMenu.size(45));
        assertEquals(1, PlaylistMenu.pages(0));
        assertEquals(1, PlaylistMenu.pages(45));
        assertEquals(2, PlaylistMenu.pages(SlideshowPlaylist.MAX));
    }
}
