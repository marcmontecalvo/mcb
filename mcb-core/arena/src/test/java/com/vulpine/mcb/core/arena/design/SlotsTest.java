package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

class SlotsTest {
    @Test
    void slotsRunEastOfTheLobbyOneStrideApart() {
        assertEquals(new Cell(308, 100, -12), Slots.slotOrigin(0));
        assertEquals(new Cell(628, 100, -12), Slots.slotOrigin(1));
        assertEquals(320, Slots.STRIDE);
    }

    @Test
    void theLobbySpawnIsItsEntryInWorldCoordinates() {
        assertEquals(new Cell(0, 102, 0), Slots.LOBBY_SPAWN);
        assertEquals(Slots.LOBBY_SPAWN, Slots.spawnOf(Designs.lobby()));
    }

    @Test
    void aRegisteredArenaKeepsItsOrigin() {
        List<Slots.Listed> listed = List.of(new Slots.Listed("vault", new Cell(5, 6, 7), new Cell(41, 15, 47)));
        assertEquals(new Cell(5, 6, 7), Slots.originFor("vault", listed));
    }

    @Test
    void aNewArenaTakesTheFirstSlotNothingTouches() {
        Slots.Listed lobby = new Slots.Listed("lobby", Slots.LOBBY_ORIGIN, new Cell(25, 12, 25));
        Slots.Listed first = new Slots.Listed("vault", Slots.slotOrigin(0), new Cell(41, 15, 47));
        assertEquals(Slots.slotOrigin(0), Slots.originFor("duel", List.of(lobby)));
        assertEquals(Slots.slotOrigin(1), Slots.originFor("duel", List.of(lobby, first)));
    }
}
