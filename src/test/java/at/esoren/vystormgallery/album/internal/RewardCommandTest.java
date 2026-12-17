package at.esoren.vystormgallery.album.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class RewardCommandTest {
    @Test void givenPlaceholders_whenLineBuilt_thenPlayerAndSizeFilledIn() {
        assertEquals("give Alex diamond 1", RewardCommand.line("give {player} diamond 1", "Alex", "2x2"));
        assertEquals("say Alex finished 4x3", RewardCommand.line("say {player} finished {size}", "Alex", "4x3"));
    }

    @Test void givenLeadingSlashAndSpaces_whenLineBuilt_thenOneSlashAndOuterSpacesRemoved() {
        assertEquals("xp add Alex 5", RewardCommand.line("  /xp add {player} 5  ", "Alex", "1x1"));
        assertEquals("/say twice", RewardCommand.line("//say twice", "Alex", "1x1"));
        assertEquals(" say", RewardCommand.line("/ say", "Alex", "1x1")); // only the slash goes, as before
    }

    @Test void givenBlankOrSlashOnly_whenLineBuilt_thenNothingToRun() {
        assertNull(RewardCommand.line("   ", "Alex", "1x1"));
        assertNull(RewardCommand.line(" / ", "Alex", "1x1"));
    }
}
