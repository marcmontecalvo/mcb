package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What the companion host and the dashboard ask of the lobby over the arena's op. */
class LobbyCallsTest {
    private final double now = 1000;
    private final FakeStage stage = new FakeStage();
    private final LobbyHost host = new LobbyHost("L1", List.of(new LobbyMap("crossroads", List.of("red", "blue"), 4, 16)),
        FakeStage.presets(), new FakeShelf(new LinkedHashMap<>()), stage, () -> "g1", () -> now);

    private static JsonObject json(String text) { return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject(); }

    private JsonObject call(String text) { return LobbyCalls.answer(host, json(text)); }

    @Test void theHostReportsAndGetsItsWork() {
        assertEquals(json("{'lobby':'L1','orders':[]}"), call("{'do':'fleet','bots':[]}"));
        call("{'do':'act','player':'Ann','operator':true,'payload':{'action':'bot_add','team':'red'}}");
        assertEquals(1, call("{'do':'fleet','lobby':'L1','bots':[]}").getAsJsonArray("orders").size());
    }

    @Test void theStateIsTheWholeLobby() {
        assertEquals(host.lobby().snapshot(), call("{'do':'state'}").getAsJsonObject("lobby"));
    }

    @Test void anActionSaysWhatHappened() {
        var done = call("{'do':'act','player':'Ann','payload':{'action':'join','team':'red'}}");
        assertTrue(done.get("ok").getAsBoolean());
        assertEquals("Ann joined the Red Team.", done.get("message").getAsString());
    }

    @Test void aRefusedActionIsAnAnswerWithItsCode() {
        var no = call("{'do':'act','player':'Ann','payload':{'action':'map','map':'crossroads'}}");
        assertEquals(json("{'ok':false,'code':'permission_denied','revision':" + host.lobby().revision() + "}"),
            without(no, "message"));
        assertFalse(no.get("message").getAsString().isEmpty());
        assertTrue(call("{'do':'act','player':'Ann','operator':true,'payload':{'action':'map','map':'crossroads'}}")
            .get("ok").getAsBoolean());
    }

    @Test void aNumberThatIsNoneIsRefusedInWords() {
        call("{'do':'act','player':'Ann','payload':{'action':'join','team':'red'}}");
        for (var bad : List.of("{'action':'respawns','respawn_mode':'limited','respawn_count':'many'}",
                "{'action':'mob_add','team':'red','mob':'zombie','count':'many'}")) {
            var asked = json("{'do':'act','player':'Ann','operator':true}");
            asked.add("payload", json(bad));
            var no = LobbyCalls.answer(host, asked);
            assertFalse(no.get("ok").getAsBoolean(), bad);
            assertEquals("invalid_action", no.get("code").getAsString());
            assertFalse(no.get("message").getAsString().contains("Exception"), bad);
        }
    }

    @Test void aCallThatMakesNoSenseIsRefused() {
        for (var bad : List.of("{}", "{'do':'dance'}", "{'do':'fleet'}", "{'do':'complete','match':'g1','recap':{}}", "{'do':'act','player':'Ann'}",
                "{'do':'act','payload':{'action':'status'}}"))
            assertThrows(LobbyRefusal.class, () -> call(bad), bad);
    }

    private static JsonObject without(JsonObject o, String field) {
        var out = o.deepCopy();
        out.remove(field);
        return out;
    }
}
