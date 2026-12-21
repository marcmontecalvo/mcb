package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class LobbyPadsTest {
    @Test
    void thePadsAreTheLobbysOwnInWorldCoordinates() {
        assertEquals(16, LobbyPads.ALL.size());
        assertEquals(new Cell(-7, 102, 4), LobbyPads.ALL.getFirst());
        assertEquals(new Cell(7, 102, 7), LobbyPads.ALL.getLast());
        assertFalse(LobbyPads.ALL.contains(Slots.LOBBY_SPAWN), "nobody waits where players arrive");
    }

    @Test
    void aFullRosterGetsAPadEach() {
        var standing = new ArrayList<Cell>();
        for (int i = 0; i < 16; i++) standing.add(LobbyPads.free(standing));
        assertEquals(new HashSet<>(LobbyPads.ALL), new HashSet<>(standing));
    }

    @Test
    void aPadSomeoneStandsOnIsSkipped() {
        assertEquals(LobbyPads.ALL.get(1), LobbyPads.free(List.of(Slots.LOBBY_SPAWN, LobbyPads.ALL.getFirst())));
    }

    @Test
    void moreBotsThanPadsShareTheEmptiest() {
        var standing = new ArrayList<>(LobbyPads.ALL);
        standing.add(LobbyPads.ALL.getFirst());
        assertEquals(LobbyPads.ALL.get(1), LobbyPads.free(standing));
    }

    @Test
    void aBotAlreadyAloneOnAPadStays() {
        var pad = LobbyPads.ALL.get(3);
        assertTrue(LobbyPads.settled(pad, List.of(Slots.LOBBY_SPAWN)));
        assertFalse(LobbyPads.settled(pad, List.of(pad)), "someone else is on it");
        assertFalse(LobbyPads.settled(Slots.LOBBY_SPAWN, List.of()));
    }
}
