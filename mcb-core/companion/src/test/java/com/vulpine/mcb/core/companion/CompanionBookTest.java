package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What the world remembers of each companion between runs: where it last stood well, and the guard settings it was given. */
class CompanionBookTest {
    private final CompanionBook book = new CompanionBook();

    @Test
    void aCompanionNobodyKnowsHasNoSpotAndNoSettings() {
        assertNull(book.position("Rex"));
        assertTrue(book.defense("Rex").isEmpty());
    }

    @Test
    void thePositionIsKeptPerCompanion() {
        book.position("Rex", new Cell(1, 64, 2));
        book.position("Ace", new Cell(5, 70, 6));
        assertEquals(new Cell(1, 64, 2), book.position("Rex"));
        assertEquals(new Cell(5, 70, 6), book.position("Ace"));
    }

    @Test
    void forgettingAPositionLeavesTheSettings() {
        book.position("Rex", new Cell(1, 64, 2));
        book.defense("Rex", Map.of("floor_health", 8.0));
        book.position("Rex", null);
        assertNull(book.position("Rex"));
        assertEquals(Map.of("floor_health", 8.0), book.defense("Rex"));
    }

    @Test
    void settingsMergeOverWhatWasKept() {
        book.defense("Rex", Map.of("floor_health", 8.0, "threat_radius", 16.0));
        book.defense("Rex", Map.of("floor_health", 12.0));
        assertEquals(Map.of("floor_health", 12.0, "threat_radius", 16.0), book.defense("Rex"));
    }

    @Test
    void everyChangeTellsTheListenerButALoadDoesNot() {
        var heard = new ArrayList<String>();
        book.onChange(() -> heard.add("changed"));
        book.position("Rex", new Cell(1, 64, 2));
        book.defense("Rex", Map.of("floor_health", 8.0));
        book.position("Rex", null);
        assertEquals(3, heard.size());
        book.load(book.save());
        assertEquals(3, heard.size());
    }

    @Test
    void anUnchangedValueIsNotAChange() {
        var heard = new ArrayList<String>();
        book.position("Rex", new Cell(1, 64, 2));
        book.defense("Rex", Map.of("floor_health", 8.0));
        book.onChange(() -> heard.add("changed"));
        book.position("Rex", new Cell(1, 64, 2));
        book.defense("Rex", Map.of("floor_health", 8.0));
        book.defense("Rex", Map.of());
        assertTrue(heard.isEmpty());
    }

    @Test
    void theBookSavesAndLoadsAsPlainData() {
        book.position("Rex", new Cell(1, 64, -2));
        book.defense("Rex", Map.of("floor_health", 8.0));
        book.position("Ace", new Cell(3, 4, 5));

        var copy = new CompanionBook();
        copy.load(book.save());

        assertEquals(new Cell(1, 64, -2), copy.position("Rex"));
        assertEquals(Map.of("floor_health", 8.0), copy.defense("Rex"));
        assertEquals(new Cell(3, 4, 5), copy.position("Ace"));
        assertTrue(copy.defense("Ace").isEmpty());
    }

    @Test
    void aLoadReadsNumbersFromJsonWhateverTheirType() {
        // Gson hands plain data back with doubles for every number
        var saved = Map.<String, Object>of("version", 1.0, "companions", Map.of(
            "Rex", Map.of("position", List.of(1.0, 64.0, -2.0), "defense", Map.of("floor_health", 8.0))));
        book.load(saved);
        assertEquals(new Cell(1, 64, -2), book.position("Rex"));
        assertEquals(Map.of("floor_health", 8.0), book.defense("Rex"));
    }

    @Test
    void aLoadIgnoresWhatIsUnknownOrNotANumberAndKeepsTheRest() {
        // the guard's only settings are its four numbers; anything else a file holds is not a setting
        var saved = Map.<String, Object>of("version", 1.0, "companions", Map.of(
            "Rex", Map.of("position", List.of(1.0, 64.0, -2.0),
                "defense", Map.of("floor_health", 8.0, "threat_radius", "far", "colour", 3.0, "enabled", true))));
        book.load(saved);
        assertEquals(Map.of("floor_health", 8.0), book.defense("Rex"));
        assertEquals(new Cell(1, 64, -2), book.position("Rex"));
    }

    @Test
    void aLoadOfABrokenPositionKeepsNoPositionButTheCompanionStaysKnown() {
        var saved = Map.<String, Object>of("version", 1.0, "companions", Map.of(
            "Rex", Map.of("position", List.of(1.0, "x"), "defense", Map.of("floor_health", 8.0))));
        book.load(saved);
        assertNull(book.position("Rex"));
        assertEquals(Map.of("floor_health", 8.0), book.defense("Rex"));
    }

    @Test
    void aLoadReplacesWhatWasThere() {
        book.position("Rex", new Cell(9, 9, 9));
        book.load(Map.of("version", 1.0, "companions", Map.of()));
        assertNull(book.position("Rex"));
    }

    @Test
    void aFileOfAnotherVersionIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> book.load(Map.of("version", 2.0, "companions", Map.of())));
        assertThrows(IllegalArgumentException.class, () -> book.load(Map.of("companions", Map.of())));
    }

    @Test
    void aPositionPastTheWorldIsRefusedNotKept() {
        assertThrows(IllegalArgumentException.class, () -> book.position("Rex", new Cell(40_000_000, 64, 0)));
        assertFalse(book.known("Rex"));
    }

    /** A place in the nether is no place in the overworld. */
    @Test
    void thePlaceHasItsDimension() {
        var book = new CompanionBook();
        assertEquals(CompanionBook.OVERWORLD, book.dimension("Ada"));
        var changes = new int[1];
        book.onChange(() -> changes[0]++);
        book.position("Ada", new Cell(1, 80, 2), "minecraft:the_nether");
        book.position("Ada", new Cell(1, 80, 2), "minecraft:the_nether");
        assertEquals(1, changes[0]);
        var again = new CompanionBook();
        again.load(book.save());
        assertEquals("minecraft:the_nether", again.dimension("Ada"));
        assertEquals(new Cell(1, 80, 2), again.position("Ada"));
        book.position("Ada", new Cell(1, 80, 2));
        assertEquals(2, changes[0], "the same numbers in another world");
        assertEquals(CompanionBook.OVERWORLD, book.dimension("Ada"));
    }

    @org.junit.jupiter.api.Test
    void theOrderItGoesOnWithIsKeptAndDropped() {
        var book = new CompanionBook();
        int[] changes = {0};
        book.onChange(() -> changes[0]++);
        java.util.Map<String, Object> order = java.util.Map.of("intent", "follow", "args", java.util.Map.of("player", "Marc"));
        book.order("MCBot", order);
        book.order("MCBot", order);
        org.junit.jupiter.api.Assertions.assertEquals(1, changes[0], "the same order is written once");
        var back = new CompanionBook();
        back.load(book.save());
        org.junit.jupiter.api.Assertions.assertEquals(order, back.order("MCBot"));
        back.order("MCBot", null);
        org.junit.jupiter.api.Assertions.assertNull(back.order("MCBot"));
        back.order("Nobody", null);
        org.junit.jupiter.api.Assertions.assertFalse(back.known("Nobody"));
    }
}
