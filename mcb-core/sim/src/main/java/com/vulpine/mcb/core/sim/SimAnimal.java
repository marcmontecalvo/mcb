package com.vulpine.mcb.core.sim;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Random;

/** A passive animal fixture. Wandering is seeded and stays on walkable ground. */
public final class SimAnimal {
    private static final Face[] DIRECTIONS = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};
    private static final String WOOL = "minecraft:white_wool";
    private final String id;
    private final String type;
    private final JsonObject facts;
    private final Random random;
    private Cell feet;
    private boolean sheared;

    SimAnimal(String id, String type, Cell feet, long seed) {
        this.id = id;
        this.type = ItemIds.namespaced(type);
        this.feet = feet;
        facts = PackLoot.animal(this.type);
        if (facts == null || !facts.get("passive").getAsBoolean()) {
            throw new IllegalArgumentException("not a passive animal: " + type);
        }
        random = new Random(seed);
    }

    public String id() { return id; }
    public String type() { return type; }
    public Cell feet() { return feet; }
    public boolean sheared() { return sheared; }

    void tick(Simulation sim, long tick) {
        if (tick % 20 != 0) return;
        Cell next = DIRECTIONS[random.nextInt(DIRECTIONS.length)].step(feet);
        if (sim.occupant(next).isEmpty() && sim.rules().standable(sim.world(), next)) feet = next;
    }

    Entity entity() {
        return new Entity(id, type, feet.x() + .5, feet.y(), feet.z() + .5, .8, 1.3, null, false, false);
    }

    Map<String, Integer> killed() {
        var drops = PackLoot.roll(facts.getAsJsonArray("killed_by_player"), random);
        if (sheared) drops.remove(WOOL);
        return drops;
    }

    Map<String, Integer> wool() {
        for (var row : facts.getAsJsonArray("interactions")) {
            var interaction = row.getAsJsonObject();
            if (!"minecraft:shears".equals(interaction.get("item").getAsString())) continue;
            var rows = new JsonArray();
            rows.add(interaction);
            sheared = true;
            return PackLoot.roll(rows, random);
        }
        return Map.of();
    }
}
