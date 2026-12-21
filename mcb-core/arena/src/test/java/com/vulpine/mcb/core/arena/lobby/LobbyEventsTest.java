package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;

class LobbyEventsTest {
    /** Ann on red and Bob on blue with Cy watching; those in {@code ready} are ready. */
    static JsonObject snapshot(int revision, String phase, String reason, String... ready) {
        var o = JsonParser.parseString("""
                {"host": "Ann", "map": "crossroads", "mode": "teams", "compatible_modes": ["teams"], "maps": {},
                 "hazards_enabled": false, "kit": "default", "kit_mode": "uniform", "kit_pool": [], "team_kits": {},
                 "player_kits": {}, "kit_overrides": {}, "reroll_on_respawn": false, "respawn_mode": "elimination",
                 "respawn_count": 0, "allow_uneven": false, "bots": {}, "mob_groups": [], "spectators": ["Cy"],
                 "queued_next": [], "blocking_reasons": [], "teams": {
                  "red": {"humans": ["Ann"], "bots": [], "mob_groups": [], "active": true, "player_count": 1, "capacity": 4},
                  "blue": {"humans": ["Bob"], "bots": [], "mob_groups": [], "active": true, "player_count": 1, "capacity": 4}}}
                """).getAsJsonObject();
        o.addProperty("revision", revision);
        o.addProperty("phase", phase);
        o.addProperty("last_change_reason", reason);
        var marks = new JsonObject();
        for (var name : ready) marks.addProperty(name, revision);
        o.add("ready_revisions", marks);
        return o;
    }

    private static LobbyState state(int revision, String phase, String reason, String... ready) {
        return LobbyState.parse(snapshot(revision, phase, reason, ready));
    }

    @Test
    void theFirstStateSeenIsNotAnEvent() {
        assertSame(LobbyEvents.NONE, LobbyEvents.between(null, state(4, "recap", "")));
        assertSame(LobbyEvents.NONE, LobbyEvents.between(null, state(4, "countdown", "")));
    }

    @Test
    void theSameStateAgainDoesNothing() {
        for (var phase : List.of("open", "countdown", "running", "recap"))
            assertEquals(LobbyEvents.NONE, LobbyEvents.between(state(4, phase, "x", "Ann"), state(4, phase, "x", "Ann")), phase);
    }

    @Test
    void aCountdownAndAMatchCloseTheMenus() {
        assertTrue(LobbyEvents.between(state(1, "open", ""), state(1, "countdown", "")).closeMenus());
        assertTrue(LobbyEvents.between(state(1, "countdown", ""), state(1, "running", "")).closeMenus());
        assertFalse(LobbyEvents.between(state(1, "countdown", ""), state(1, "open", "")).closeMenus());
        assertFalse(LobbyEvents.between(state(1, "running", ""), state(1, "recap", "")).closeMenus());
    }

    @Test
    void theEndOfAMatchShowsEveryoneTheResultsAndTakesTheGearBack() {
        var end = LobbyEvents.between(state(1, "running", ""), state(2, "recap", ""));
        assertEquals(List.of("Ann", "Bob", "Cy"), end.results());
        assertTrue(end.stripGear());
        assertTrue(end.readyAgain().isEmpty());
        assertEquals(List.of(), LobbyEvents.between(state(2, "recap", ""), state(3, "open", "")).results());
    }

    @Test
    void aStartThatFailedTakesTheGearBackAndTellsNobodyTheyLostTheirReady() {
        var failed = LobbyEvents.between(state(1, "running", "", "Ann", "Bob"), state(2, "open", "The start failed."));
        assertTrue(failed.stripGear());
        assertEquals(List.of(), failed.readyAgain());
        assertFalse(LobbyEvents.between(state(1, "countdown", ""), state(1, "open", "")).stripGear(), "no gear was given yet");
    }

    @Test
    void playersWhoLoseTheirReadyAreToldWhy() {
        var lost = LobbyEvents.between(state(1, "open", "", "Ann"), state(2, "open", "Ann changed the map. Ready up again."));
        assertEquals(List.of("Ann"), lost.readyAgain(), "Bob was not ready");
        assertEquals("Ann changed the map.", lost.reason());
        assertEquals("The lobby changed.", LobbyEvents.between(state(1, "open", "", "Ann"), state(2, "open", " Ready up again. ")).reason());
        assertEquals(80, LobbyEvents.between(state(1, "open", "", "Ann"), state(2, "open", "x".repeat(300))).reason().length());
        assertEquals(List.of("Ann", "Bob"),
                LobbyEvents.between(state(1, "countdown", "", "Ann", "Bob"), state(2, "open", "Bob switched team.")).readyAgain());
    }

    @Test
    void anUnreadyOfTheirOwnIsNotNews() {
        assertEquals(LobbyEvents.NONE, LobbyEvents.between(state(1, "open", "", "Ann"), state(1, "open", "")));
        var stillReady = LobbyEvents.between(state(1, "open", "", "Ann"), state(2, "open", "Bob joined.", "Ann"));
        assertEquals(List.of(), stillReady.readyAgain());
        assertEquals("", stillReady.reason());
    }

    @Test
    void someoneWhoLeftIsNotTold() {
        var after = snapshot(2, "open", "Ann left.");
        after.getAsJsonObject("teams").getAsJsonObject("red").add("humans", new JsonArray());
        assertEquals(List.of(), LobbyEvents.between(state(1, "open", "", "Ann"), LobbyState.parse(after)).readyAgain());
    }
}
