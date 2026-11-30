package com.vulpine.mcb.core.sim;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;

/**
 * Builds a {@link SimWorld} from the world forms recorded in mcb-core/golden (see its README,
 * "World forms"): a {@code {"flat": {lo, hi, floor_y, floor, fill}, "overrides": [...]}} object,
 * an order-oracle {@code {"kind": "flat_ground", ...}} object, or a cell list
 * {@code [[x,y,z,state|null], ...]}. A null state means unknown: the cell reads null.
 */
public final class GoldenWorlds {
    private GoldenWorlds() {}

    public static SimWorld fromJson(JsonElement world) {
        if (world.isJsonArray()) {
            return withOverrides(SimWorld.sparse(), world.getAsJsonArray());
        }
        if (world.isJsonObject()) {
            JsonObject o = world.getAsJsonObject();
            if (o.has("flat")) return flat(o);
            if (o.has("kind") && "flat_ground".equals(o.get("kind").getAsString())) return flatGround(o);
        }
        throw new IllegalArgumentException("unknown golden world form: " + abbreviate(world));
    }

    /**
     * The tests' {@code flat_world}: for x and z in [lo, hi) and y in [floor_y, hi) the floor at
     * y == floor_y and fill above; everything else unknown. Missing fields take that helper's
     * defaults (lo -2, hi 8, floor_y -1, stone floor, air fill).
     */
    private static SimWorld flat(JsonObject o) {
        JsonObject f = o.getAsJsonObject("flat");
        int lo = intOr(f, "lo", -2);
        int hi = intOr(f, "hi", 8);
        int floorY = intOr(f, "floor_y", -1);
        String floor = BlockState.canonical(stringOr(f, "floor", "minecraft:stone"));
        String fill = BlockState.canonical(stringOr(f, "fill", BlockState.AIR));
        SimWorld w = new SimWorld(c -> {
            boolean inside = c.x() >= lo && c.x() < hi && c.z() >= lo && c.z() < hi && c.y() >= floorY && c.y() < hi;
            if (!inside) return null;
            return c.y() == floorY ? floor : fill;
        });
        return withOverrides(w, o.has("overrides") ? o.getAsJsonArray("overrides") : new JsonArray());
    }

    /** Ground state at and below {@code ground_y}, air above, in every column. */
    private static SimWorld flatGround(JsonObject o) {
        int groundY = o.get("ground_y").getAsInt();
        String ground = BlockState.canonical(o.get("ground").getAsString());
        SimWorld w = new SimWorld(c -> c.y() <= groundY ? ground : BlockState.AIR);
        return withOverrides(w, o.has("overrides") ? o.getAsJsonArray("overrides") : new JsonArray());
    }

    private static SimWorld withOverrides(SimWorld w, JsonArray rows) {
        for (JsonElement e : rows) {
            if (!e.isJsonArray() || e.getAsJsonArray().size() != 4) {
                throw new IllegalArgumentException("world cell must be [x,y,z,state|null]: " + abbreviate(e));
            }
            JsonArray row = e.getAsJsonArray();
            Cell c = new Cell(row.get(0).getAsInt(), row.get(1).getAsInt(), row.get(2).getAsInt());
            if (row.get(3).isJsonNull()) w.unload(c);
            else w.set(c, row.get(3).getAsString());
        }
        return w;
    }

    private static int intOr(JsonObject o, String key, int fallback) {
        return o.has(key) ? o.get(key).getAsInt() : fallback;
    }

    private static String stringOr(JsonObject o, String key, String fallback) {
        return o.has(key) ? o.get(key).getAsString() : fallback;
    }

    private static String abbreviate(JsonElement e) {
        String s = e.toString();
        return s.length() <= 80 ? s : s.substring(0, 80) + "...";
    }
}
