package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonObject;
import java.util.List;

/**
 * One player's kit for the match: which kit, what was asked for, whether a roll chose it, and the give list (already
 * compiled to stacks a body takes).
 */
public record Assignment(String kitId, String kitName, String requested, boolean randomRolled, String powerTier,
        int powerScore, List<GiveEntry> compiled) {
    public Assignment {
        compiled = List.copyOf(compiled);
    }

    static Assignment of(StoredKit kit, String requested, boolean randomRolled) {
        var power = PowerScore.of(kit.items());
        return new Assignment(kit.id(), kit.name(), requested, randomRolled, power.tier(), power.score(),
                KitCompiler.compile(kit.items()));
    }

    /** The shape the status and events carry; {@code withCompiled} adds the give list a body takes. */
    public JsonObject toJson(boolean withCompiled) {
        var o = new JsonObject();
        o.addProperty("kit_id", kitId);
        o.addProperty("kit_name", kitName);
        o.addProperty("requested", requested);
        o.addProperty("random_rolled", randomRolled);
        o.addProperty("power_tier", powerTier);
        o.addProperty("power_score", powerScore);
        if (withCompiled) {
            var give = new JsonObject();
            give.add("give", KitJson.give(compiled));
            give.addProperty("clear_inventory", true);
            give.addProperty("heal", true);
            give.addProperty("wear", true);
            o.add("compiled", give);
        }
        return o;
    }
}
