package com.vulpine.mcb.core.build.testing;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.Map;

/**
 * Turns the world forms recorded in golden/README.md ("World forms") into a {@link WorldView}.
 * A recorded {@code null} state and a cell nobody listed both read as null (not loaded), the
 * way Python's {@code dict.get} did.
 */
public final class GoldenWorlds {
    private GoldenWorlds() {}

    /** Any of the three forms: a cell list, a flat form with overrides, or an order-oracle flat_ground. */
    public static WorldView of(JsonElement form) {
        if (form.isJsonArray()) return cells(form.getAsJsonArray());
        JsonObject o = form.getAsJsonObject();
        if (o.has("flat")) return flat(o);
        if (o.has("kind") && o.get("kind").getAsString().equals("flat_ground")) return flatGround(o);
        throw new IllegalArgumentException("unknown world form: " + form);
    }

    /** {@code [[x,y,z,state|null], ...]}: cells not listed are unknown. */
    public static WorldView cells(JsonArray list) {
        Map<Cell, String> map = new HashMap<>();
        for (JsonElement e : list) put(map, e.getAsJsonArray());
        return map::get;
    }

    /**
     * {@code {"flat": {lo, hi, floor_y, floor, fill}, "overrides": [...]}}: x and z in [lo, hi),
     * y from floor_y up to hi (exclusive); the floor layer is {@code floor}, the rest {@code fill};
     * everything outside the box is unknown until an override lists it.
     */
    public static WorldView flat(JsonObject form) {
        JsonObject f = form.getAsJsonObject("flat");
        int lo = f.get("lo").getAsInt(), hi = f.get("hi").getAsInt(), floorY = f.get("floor_y").getAsInt();
        String floor = f.get("floor").getAsString(), fill = f.get("fill").getAsString();
        Map<Cell, String> map = new HashMap<>();
        for (int x = lo; x < hi; x++) {
            for (int z = lo; z < hi; z++) {
                for (int y = floorY; y < hi; y++) map.put(new Cell(x, y, z), y == floorY ? floor : fill);
            }
        }
        overrides(map, form);
        return map::get;
    }

    /** {@code {"kind":"flat_ground","ground_y","ground","overrides"}}: ground at and below ground_y, air above. */
    public static WorldView flatGround(JsonObject form) {
        int groundY = form.get("ground_y").getAsInt();
        String ground = form.get("ground").getAsString();
        Map<Cell, String> map = new HashMap<>();
        overrides(map, form);
        return c -> map.containsKey(c) ? map.get(c) : c.y() <= groundY ? ground : BlockState.AIR;
    }

    /** {@code [x,y,z,...]} as a cell. */
    public static Cell cell(JsonElement e) {
        JsonArray a = e.getAsJsonArray();
        return new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    private static void overrides(Map<Cell, String> map, JsonObject form) {
        if (form.has("overrides")) for (JsonElement e : form.getAsJsonArray("overrides")) put(map, e.getAsJsonArray());
    }

    private static void put(Map<Cell, String> map, JsonArray row) {
        JsonElement s = row.get(3);
        map.put(cell(row), s.isJsonNull() ? null : s.getAsString());
    }
}
