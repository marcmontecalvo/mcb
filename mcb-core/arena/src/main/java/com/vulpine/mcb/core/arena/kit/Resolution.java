package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** What the resolver decided at match start: every participant's kit, the seed that rolled them, and the pool. */
public record Resolution(String mode, long seed, List<String> pool, boolean rerollOnRespawn, String sharedKit,
        String sharedKitName, LinkedHashMap<String, Assignment> assignments) {
    public Resolution {
        pool = List.copyOf(pool);
    }

    /** The one-line recap the lobby shows. */
    public String recapText() {
        if (sharedKit != null) return "Shared kit: " + sharedKitName + " (" + mode + ", seed " + seed + ")";
        var parts = assignments.entrySet().stream()
                .map(e -> e.getKey() + ": " + e.getValue().kitName() + (e.getValue().randomRolled() ? " [Random]" : ""))
                .collect(Collectors.joining(", "));
        return "Kits (" + mode + ", seed " + seed + "): " + parts;
    }

    public JsonObject toJson() {
        return toJson(true);
    }

    public JsonObject toJson(boolean withCompiled) {
        var o = new JsonObject();
        o.addProperty("mode", mode);
        o.addProperty("seed", seed);
        o.add("pool", KitJson.strings(pool));
        o.addProperty("reroll_on_respawn", rerollOnRespawn);
        o.add("shared_kit", sharedKit == null ? JsonNull.INSTANCE : new JsonPrimitive(sharedKit));
        var all = new JsonObject();
        var players = new JsonObject();
        for (Map.Entry<String, Assignment> e : assignments.entrySet()) {
            all.add(e.getKey(), e.getValue().toJson(withCompiled));
            var p = new JsonObject();
            p.addProperty("kit_id", e.getValue().kitId());
            p.addProperty("kit_name", e.getValue().kitName());
            p.addProperty("random_rolled", e.getValue().randomRolled());
            p.addProperty("power_tier", e.getValue().powerTier());
            players.add(e.getKey(), p);
        }
        o.add("assignments", all);
        var recap = new JsonObject();
        recap.addProperty("mode", mode);
        recap.addProperty("seed", seed);
        recap.add("shared_kit", sharedKit == null ? JsonNull.INSTANCE : new JsonPrimitive(sharedKit));
        recap.addProperty("reroll_on_respawn", rerollOnRespawn);
        recap.add("players", players);
        recap.addProperty("text", recapText());
        o.add("recap_summary", recap);
        return o;
    }
}
