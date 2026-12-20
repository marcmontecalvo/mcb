package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LobbyStationsTest {
    @Test
    void sixStationsInTheirFixedOrder() {
        assertEquals(
                List.of("join_red", "join_blue", "join_green", "join_yellow", "ready", "help"),
                LobbyStations.ALL.stream().map(LobbyStations.Station::id).toList());
    }

    @Test
    void onlyTheHelpSignHasNoButtonAndNoPayload() {
        for (LobbyStations.Station station : LobbyStations.ALL) {
            boolean help = station.id().equals("help");
            assertEquals(help, station.help(), station.id());
            assertEquals(!help, station.hasButton(), station.id());
        }
    }

    @Test
    void aClickIsThePayloadPlusTheStationId() {
        assertEquals(
                Map.of("action", "join", "team", "blue", "station", "join_blue"),
                LobbyStations.byId("join_blue").click());
        assertEquals(Map.of("action", "ready_toggle", "station", "ready"), LobbyStations.byId("ready").click());
        assertEquals(Map.of("station", "help"), LobbyStations.byId("help").click());
    }

    @Test
    void signsAndButtonsAreFoundByWorldCell() {
        Cell origin = new Cell(-12, 100, -12);
        assertEquals("join_red", LobbyStations.at(origin, -10, 103, -5).id()); // sign (2,3,7)
        assertEquals("join_red", LobbyStations.at(origin, -10, 102, -5).id()); // button (2,2,7)
        assertEquals("help", LobbyStations.at(origin, 0, 103, 10).id()); // sign (12,3,22)
        assertNull(LobbyStations.at(origin, 0, 102, 10), "the help sign has no button");
        assertNull(LobbyStations.at(origin, 0, 0, 0));
        assertNull(LobbyStations.at(null, -10, 103, -5));
    }

    @Test
    void cellPredicatesAreExact() {
        LobbyStations.Station ready = LobbyStations.byId("ready");
        assertTrue(ready.isSign(22, 3, 12));
        assertFalse(ready.isSign(22, 2, 12));
        assertTrue(ready.isButton(22, 2, 12));
        assertFalse(ready.isButton(22, 3, 12));
        assertFalse(LobbyStations.byId("help").isButton(-1, -1, -1));
    }

    @Test
    void byIdFindsTheTableEntryOrNull() {
        assertSame(LobbyStations.ALL.get(4), LobbyStations.byId("ready"));
        assertNull(LobbyStations.byId("nope"));
    }
}
