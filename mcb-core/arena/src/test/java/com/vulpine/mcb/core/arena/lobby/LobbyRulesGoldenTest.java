package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The lobby answers, refuses, changes and starts matches as the Python lobby did, over 4500 recorded steps: seven written
 * games and sixty random ones. A player's kit pick now goes by the kit's name in the reason, not its id.
 */
class LobbyRulesGoldenTest {
    private final JsonObject golden = Golden.files().json("arena/lobby_rules.json.gz").getAsJsonObject();
    private final Map<String, String> kitNames = new LinkedHashMap<>();
    private double now;

    @Test
    void everyStepGoesTheSame() {
        for (var kit : golden.getAsJsonArray("kits"))
            kitNames.put(kit.getAsJsonObject().get("id").getAsString(), kit.getAsJsonObject().get("name").getAsString());
        assertEquals(golden.get("countdown_seconds").getAsDouble(), LobbyRounds.COUNTDOWN);
        int steps = 0;
        var wrong = new ArrayList<String>();
        for (var run : golden.getAsJsonArray("runs")) {
            try {
                steps += replay(run.getAsJsonObject());
            } catch (AssertionError error) {
                wrong.add(error.getMessage());
            }
        }
        assertEquals(List.of(), wrong.stream().limit(8).toList(), wrong.size() + " games went another way");
        assertTrue(steps > 4500, steps + " steps");
    }

    private int replay(JsonObject run) {
        now = 1000;
        var fleet = new FakeFleet();
        var launched = new JsonArray();
        var maps = new ArrayList<LobbyMap>();
        for (var entry : golden.getAsJsonObject("maps").entrySet()) {
            var m = entry.getValue().getAsJsonObject();
            var teams = m.getAsJsonArray("teams").asList().stream().map(JsonElement::getAsString).toList();
            maps.add(new LobbyMap(entry.getKey(), teams, m.get("per_team").getAsInt(), m.get("max_mobs").getAsInt()));
        }
        var lobby = new Lobby(maps, List.of("mixed-10", "raid-gauntlet", "raid-ladder", "raid-siege", "vault-raid"),
            new FakeShelf(kitNames), fleet, launched::add, () -> now);
        assertEquals(golden.get("maps"), lobby.snapshot().get("maps"));
        var want = run.getAsJsonObject("first").deepCopy();
        same(want, lobby, run.get("name").getAsString() + " at first");
        int i = 0;
        for (var entry : run.getAsJsonArray("steps")) {
            var step = entry.getAsJsonObject();
            var where = run.get("name").getAsString() + " step " + i++ + " " + brief(step);
            var got = take(step, lobby, fleet);
            for (var key : List.of("reply", "error")) assertEquals(recorded(step, key), got.get(key), where + " " + key);
            step.getAsJsonObject("changed").entrySet().forEach(e -> want.add(e.getKey(), byName(e.getKey(), e.getValue())));
            same(want, lobby, where);
            assertEquals(step.get("status").getAsString(), lobby.statusText(), where);
            assertEquals(step.has("launched") ? step.get("launched") : new JsonArray(), launched, where);
            while (!launched.isEmpty()) launched.remove(0);
        }
        return i;
    }

    private static String brief(JsonObject step) {
        var out = step.deepCopy();
        for (var key : List.of("reply", "error", "changed", "status", "launched")) out.remove(key);
        return out.toString();
    }

    private void same(JsonObject want, Lobby lobby, String where) {
        var got = lobby.snapshot();
        got.remove("maps");
        assertEquals(want.keySet(), got.keySet(), where);
        for (var key : want.keySet()) assertEquals(want.get(key), got.get(key), where + " " + key);
    }

    private JsonObject take(JsonObject step, Lobby lobby, FakeFleet fleet) {
        var out = new JsonObject();
        try {
            switch (step.get("op").getAsString()) {
                case "do" -> {
                    var reply = lobby.act(step.get("actor").getAsString(), step.getAsJsonObject("payload"), step.has("operator"));
                    if (reply.has("kit")) kitNames.put(text(reply, "id"), text(reply, "name"));
                    out.add("reply", plain(reply));
                }
                case "tick" -> {
                    now += step.get("dt").getAsDouble();
                    lobby.tick();
                }
                case "fleet" -> {
                    if (step.has("fail")) fleet.refused.clear();
                    each(step, "fail", fleet.refused::add);
                    if (step.has("instant")) fleet.instant = step.get("instant").getAsBoolean();
                    each(step, "ready", id -> fleet.running.computeIfPresent(id, (k, v) -> true));
                    each(step, "drop", fleet.running::remove);
                }
                case "complete" -> lobby.complete(step.getAsJsonObject("recap"));
                case "fail" -> lobby.fail(step.get("detail").getAsString());
                default -> throw new IllegalStateException(step.toString());
            }
        } catch (LobbyRefusal refusal) {
            var error = new JsonObject();
            error.addProperty("code", refusal.code());
            error.addProperty("message", refusal.getMessage());
            out.add("error", error);
        }
        return out;
    }

    private static String text(JsonObject reply, String key) { return reply.getAsJsonObject("kit").get(key).getAsString(); }

    private static void each(JsonObject step, String key, java.util.function.Consumer<String> use) {
        if (step.has(key)) for (var id : step.getAsJsonArray(key)) use.accept(id.getAsString());
    }

    /** A reply without the parts of a kit the recording's fake kits don't have. */
    private static JsonElement plain(JsonObject reply) {
        var out = reply.deepCopy();
        if (out.has("kit")) {
            var kit = out.getAsJsonObject("kit");
            for (var key : List.copyOf(kit.keySet())) if (!key.equals("id") && !key.equals("name")) kit.remove(key);
        }
        return out;
    }

    /** What the recording says of a reply or a refusal, in today's words. */
    private JsonElement recorded(JsonObject step, String key) {
        if (!step.has(key)) return null;
        var out = plain(step.getAsJsonObject(key)).getAsJsonObject();
        out.remove("revision");
        out.add("message", byName("message", new com.google.gson.JsonPrimitive(out.get("message").getAsString().replaceFirst("^bad_waves: ", ""))));
        return out;
    }

    /** "Ann picked kit tank.", as recorded, by the kit's name. */
    private JsonElement byName(String key, JsonElement value) {
        if (!(key.equals("message") || key.equals("last_change_reason")) || value instanceof JsonNull) return value;
        var picked = java.util.regex.Pattern.compile("(?<= picked kit )(.+?)(?=\\.( Ready up again\\.)?$)").matcher(value.getAsString());
        return new com.google.gson.JsonPrimitive(picked.replaceAll(m -> kitNames.getOrDefault(m.group(), m.group())));
    }
}
