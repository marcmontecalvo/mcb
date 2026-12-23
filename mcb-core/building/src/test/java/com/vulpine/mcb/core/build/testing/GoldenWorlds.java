package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.Golden;
import java.nio.file.Files;
import java.nio.file.Path;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;

/**
 * Turns the world forms recorded in golden/README.md ("World forms") into a {@link WorldView},
 * delegating world construction to {@link com.vulpine.mcb.core.sim.GoldenWorlds}.
 */
public final class GoldenWorlds {
    /**
     * The build file goldens and saved stages were recorded from: the copy in {@code golden/fixtures} where the one in
     * {@code tests/fixtures/schematics} has changed since.
     */
    public static Path buildFile(String name) {
        Path kept = Golden.dir().resolve("fixtures").resolve(name);
        return Files.exists(kept) ? kept : Golden.dir().resolve("../../tests/fixtures/schematics").resolve(name);
    }

    private GoldenWorlds() {}

    /** Any of the three forms: a cell list, a flat form with overrides, or an order-oracle flat_ground. */
    public static WorldView of(JsonElement form) {
        return com.vulpine.mcb.core.sim.GoldenWorlds.fromJson(form);
    }

    /** {@code [x,y,z,...]} as a cell. */
    public static Cell cell(JsonElement e) {
        JsonArray a = e.getAsJsonArray();
        return new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }
}
