package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** What a bot's model is told of the bot: short, and what it is doing first (the text is cut at its end). */
public final class ServerChatTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        var body = Map.<String, Object>of("position", List.of(1.26, 64.0, -3.99), "health", 20.0f, "food", 18, "inventory", List.of(
                Map.of("slot", 0, "item", "minecraft:oak_log", "count", 64), Map.of("slot", 1, "item", "minecraft:oak_log", "count", 3),
                Map.of("slot", 2, "item", "minecraft:bread", "count", 5)));
        var job = Map.<String, Object>of("id", "j", "kind", "gather", "status", "running", "bodies", List.of("b"), "state", Map.of("done", 3));
        var status = ServerChat.status(Map.of("state", "ready", "body", body, "visible_entities", List.of("cow")), job, true, false, "zombie");
        check(new ArrayList<>(status.keySet()).equals(List.of("state", "job", "sleeping", "defending", "position", "health", "food",
                "inventory", "visible_entities")), "in order: " + status.keySet());
        check(status.get("job").equals(Map.of("kind", "gather", "status", "running", "state", Map.of("done", 3))), "its job");
        check(status.get("position").equals(List.of(1.3, 64.0, -4.0)), "position " + status.get("position"));
        check(status.get("inventory").equals(Map.of("oak_log", 67, "bread", 5)), "inventory by item");
        var gone = ServerChat.status(Map.of("state", "dead", "body", Map.of()), null, false, false, null);
        check(gone.equals(Map.of("state", "dead", "job", "idle")), "a body without a player: " + gone);
        var busy = ServerChat.status(Map.of("state", "ready", "body", Map.of()), null, false, true, null);
        check(busy.containsKey("chore"), "what it does unasked: " + busy);
        check(ServerChat.words("diamond_sword", List.of("diamond_sword")).equals(List.of("diamond sword", "sword")), "a swordsman");
        check(ServerChat.words("air", List.of("bow")).contains("archer"), "an archer, whatever is in hand");
        System.out.println("ServerChatTest ok");
    }
}
