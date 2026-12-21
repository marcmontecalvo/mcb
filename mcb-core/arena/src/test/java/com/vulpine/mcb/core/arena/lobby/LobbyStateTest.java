package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class LobbyStateTest {
    private static LobbyState with(Consumer<JsonObject> change) {
        var o = LobbyEventsTest.snapshot(3, "open", "", "Ann");
        change.accept(o);
        return LobbyState.parse(o);
    }

    private static void refused(String message, Consumer<JsonObject> change) {
        assertEquals(message, assertThrows(LobbyStateException.class, () -> with(change)).getMessage());
    }

    @Test
    void aFieldTheScreensNeedMustBeThereAndOfItsKind() {
        refused("revision must be a whole number", o -> o.remove("revision"));
        refused("revision must be a whole number", o -> o.addProperty("revision", 1.5));
        refused("phase must be open, countdown, running or recap, not OPEN", o -> o.addProperty("phase", "OPEN"));
        refused("map must be text", o -> o.add("map", JsonNull.INSTANCE));
        refused("map must be text", o -> o.addProperty("map", 3));
        refused("teams must be an object", o -> o.add("teams", JsonNull.INSTANCE));
        refused("teams.red must be an object", o -> o.getAsJsonObject("teams").addProperty("red", 1));
        refused("spectators must be a list", o -> o.remove("spectators"));
        refused("spectators must hold text", o -> o.add("spectators", JsonParser.parseString("[1]")));
        refused("allow_uneven must be true or false", o -> o.addProperty("allow_uneven", "yes"));
        refused("respawn_count must be a whole number", o -> o.addProperty("respawn_count", "3"));
        refused("last_recap must be an object", o -> o.addProperty("last_recap", "won"));
    }

    @Test
    void whatNothingDrawsAndWhatIsAbsentAreFine() {
        var state = with(o -> {
            o.addProperty("a_field_from_later", true);
            o.remove("host");
        });
        assertFalse(state.hosted());
        assertEquals("nobody yet", state.hostName());
        assertFalse(state.hostedBy("Ann"));
        assertNull(state.countdownRemaining());
        assertNull(state.lastRecap());
        assertEquals(List.of("red", "blue"), state.mapTeams(), "a map the lobby does not list has the teams people sit on");
        assertEquals(List.of("teams"), state.modes());
    }

    @Test
    void readyCountsOnlyForTheCurrentRevision() {
        var state = with(o -> o.getAsJsonObject("ready_revisions").addProperty("Bob", 2));
        assertTrue(state.isReady("ANN"));
        assertFalse(state.isReady("Bob"));
    }

    @Test
    void namesMatchInAnyCase() {
        var state = with(o -> { });
        assertTrue(state.hostedBy("ann"));
        assertEquals("blue", state.seat("BOB").team());
        assertTrue(state.seat("cy").watching());
        assertFalse(state.seat("Dee").watching() || state.seat("Dee").seated());
        assertEquals(List.of("Bob", "Cy"), state.others("aNN"));
    }

    @Test
    void theCountdownRoundsUpAndNeverGoesBelowZero() {
        for (var c : List.of(new double[] {4.01, 5}, new double[] {4, 4}, new double[] {0.2, 1}, new double[] {-1, 0}))
            assertEquals((int) c[1], with(o -> {
                o.addProperty("phase", "countdown");
                o.addProperty("countdown_remaining_s", c[0]);
            }).countdown());
        assertNull(with(o -> o.addProperty("countdown_remaining_s", 3)).countdown(), "only a countdown counts");
    }

    @Test
    void aRecapKeepsWhatItCanRead() {
        var recap = with(o -> o.add("last_recap", JsonParser.parseString("""
                {"winner": null, "outcome": "won", "seconds": "long", "kit_assignment": "x",
                 "players": [{"name": "Ann", "player_kills": 2, "kills": 9, "deaths": "none"}, 7, {"kills": 1}]}"""))).lastRecap();
        assertNull(recap.winner());
        assertNull(recap.seconds());
        assertNull(recap.kits());
        assertEquals(List.of(new LobbyState.Score("Ann", 2, null)), recap.scores());
    }
}
