package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What whoever asks after a bot is shown: where it is, how it is, what it holds and whom it sees. */
public final class BodyLookTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        var body = Map.<String, Object>of("position", List.of(1.257, 64.0, -3.0), "health", 20.0f, "food", 18, "inventory", List.of(
                Map.of("item", "minecraft:oak_log", "count", 64), Map.of("item", "minecraft:oak_log", "count", 3)));
        var seen = List.of(Map.of("type", "minecraft:player", "name", "Marc", "position", List.of(4.257, 68.0, -3.0)),
                Map.of("type", "minecraft:cow", "position", List.of(0.0, 0.0, 0.0)), Map.of("type", "minecraft:player", "name", "Far"));
        var look = BodyLook.of(Map.of("tick", 7, "state", "ready", "body", body, "visible_entities", seen));
        check(look.get("position").equals(List.of(1.26, 64.0, -3.0)), "position " + look);
        check(look.get("inventory").equals(Map.of("minecraft:oak_log", 67)), "inventory " + look);
        check(look.get("players").equals(List.of(Map.of("name", "Marc", "position", List.of(4.3, 68.0, -3.0), "distance", 5.0))), "players " + look);
        check(look.get("body_state").equals("ready") && look.get("tick").equals(7), "state " + look);
        var dead = new HashMap<String, Object>(Map.of("state", "dead", "body", Map.of(), "visible_entities", seen.subList(0, 1)));
        var gone = BodyLook.of(dead);
        check(gone.get("position") == null && gone.get("inventory").equals(Map.of()), "a body without a player " + gone);
        check(((Map<?, ?>) ((List<?>) gone.get("players")).getFirst()).get("distance") == null, "no distance from nowhere");
        System.out.println("BodyLookTest ok");
    }
}
