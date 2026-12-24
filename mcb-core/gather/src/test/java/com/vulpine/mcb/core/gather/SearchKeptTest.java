package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A place whose walk was cut short was never looked from: it goes back to be tried, where it was taken from. */
class SearchKeptTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final Searched searched = new Searched();
    private final Search search = new Search(bot, searched, new Cell(0, 64, 0), 32, 32);

    @Test
    void aPlaceKeptIsTheNextOneAgain() {
        search.missed("logs", "no_source_in_view");
        Cell first = search.next(List.of("logs")).orElseThrow();
        search.kept();
        assertEquals(first, search.next(List.of("logs")).orElseThrow());
    }

    @Test
    void aPlaceNotKeptIsNotTheNextOne() {
        search.missed("logs", "no_source_in_view");
        Cell first = search.next(List.of("logs")).orElseThrow();
        assertNotEquals(first, search.next(List.of("logs")).orElseThrow());
    }

    @Test
    void aKeptPlaceGoesBackOnlyToTheSourcesItWasTakenFrom() {
        search.missed("logs", "no_source_in_view");
        Cell first = search.next(List.of("logs")).orElseThrow();
        search.missed("stone", "no_source_in_view");
        search.kept();
        // stone's ring never held it back: its first place is the first place of its ring, not a copy of the kept one
        Cell next = search.next(List.of("stone")).orElseThrow();
        assertEquals(first, next, "the ring starts with the same place, and kept left no second copy");
        assertTrue(search.next(List.of("stone")).isPresent());
    }

    @Test
    void keptWithNothingGivenChangesNothing() {
        search.missed("logs", "no_source_in_view");
        search.kept();
        assertTrue(search.next(List.of("logs")).isPresent());
    }

    @Test
    void thePlaceIsFreeForOtherBodiesAgain() {
        search.missed("logs", "no_source_in_view");
        Cell first = search.next(List.of("logs")).orElseThrow();
        assertTrue(searched.another("other", first));
        search.kept();
        assertFalse(searched.another("other", first));
    }
}
