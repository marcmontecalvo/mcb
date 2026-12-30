package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The big piston doors, built on foot with what chests beside them hold and a stack of scaffolding or less. They are tall,
 * thin and full of holes, so nearly everything in them needs a tower, and there is not enough for all of those at once.
 */
class BigDoorSimTest {
    private static final Path DEVICES = Path.of("../redstone/src/main/resources/mcb/devices");
    private static final int STACK = 64, SLOTS = 27;
    /** A block taken out for another may come down where nobody gets to it: whoever gathers for a machine takes a few more. */
    private static final int SPARE = 2, SPARE_SHARE = 20;

    @ParameterizedTest
    @CsvSource({"piston_door_3x3, 32, 1, 5000", "piston_door_5x5, 32, 1, 20000", "piston_door_5x5, 34, 1, 20000", "piston_door_5x5, 64, 1, 20000", "piston_door_6x6, 64, 1, 50000"})
    void standsAsItIsDrawn(String device, int scaffolding, int bodies, int within) throws IOException {
        Map<Cell, String> cells = drawing(device);
        SimWorld w = new SimWorld().drops(SimWorld.DropMode.ENTITIES);
        w.fill(Box.of(new Cell(-16, 60, -16), new Cell(60, 64, 45)), "minecraft:stone");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), store(w, materials(cells)));
        for (int i = 0; i < bodies; i++) {
            b.add("b" + i, new Cell(-3, 65, i), Map.of("minecraft:scaffolding", scaffolding, "minecraft:iron_pickaxe", 1, "minecraft:iron_axe", 1,
                "minecraft:iron_shovel", 1, "minecraft:bread", STACK));
        }
        b.start();
        b.run(within);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(cells.values().stream().filter(s -> !s.equals("minecraft:air")).count(), ((Number) b.job.snapshot().get("done")).longValue());
    }

    /** Some two thousand blocks: a minute and more for each, so not in the gate. */
    @Tag("bench")
    @ParameterizedTest
    @CsvSource({"1, 80000", "4, 40000"})
    void theBiggestStandsToo(int bodies, int within) throws IOException {
        standsAsItIsDrawn("piston_door_8x8", STACK, bodies, within);
    }

    /** Chests beside the site with all of it. */
    private static List<Cell> store(SimWorld w, Map<String, Integer> items) {
        List<Cell> chests = new ArrayList<>();
        Map<String, Integer> in = new TreeMap<>();
        int slots = 0;
        for (Map.Entry<String, Integer> e : items.entrySet()) {
            int spare = Math.max(SPARE, e.getValue() / SPARE_SHARE);
            for (int left = e.getValue() + spare; left > 0; left -= STACK) {
                in.merge(e.getKey(), Math.min(left, STACK), Integer::sum);
                if (++slots % SLOTS == 0) in = chest(w, chests, in);
            }
        }
        if (!in.isEmpty()) chest(w, chests, in);
        return chests;
    }

    private static Map<String, Integer> chest(SimWorld w, List<Cell> chests, Map<String, Integer> in) {
        Cell at = new Cell(-5, 65, -2 * chests.size());
        w.putContainer(at, "minecraft:chest", in);
        chests.add(at);
        return new TreeMap<>();
    }

    private static Map<String, Integer> materials(Map<Cell, String> cells) {
        Map<String, Integer> out = new TreeMap<>();
        for (String state : cells.values()) {
            String block = state.replaceFirst("\\[.*", "");
            if (block.equals("minecraft:air")) continue;
            String item = block.equals("minecraft:redstone_wire") ? "minecraft:redstone" : block.replace("wall_torch", "torch");
            out.merge(item, 1, Integer::sum);
        }
        return out;
    }

    /** What the drawing says of each cell, its lowest layer on the ground. */
    private static Map<Cell, String> drawing(String device) throws IOException {
        JsonObject file = JsonParser.parseString(Files.readString(DEVICES.resolve(device + ".json"))).getAsJsonObject();
        JsonObject key = file.getAsJsonObject("key");
        JsonArray layers = file.getAsJsonArray("layers");
        Map<Cell, String> out = new LinkedHashMap<>();
        for (int y = 0; y < layers.size(); y++) {
            JsonArray rows = layers.get(y).getAsJsonArray();
            for (int z = 0; z < rows.size(); z++) {
                String row = rows.get(z).getAsString();
                for (int x = 0; x < row.length(); x++) {
                    char mark = row.charAt(x);
                    if (mark != ' ') out.put(new Cell(x, 65 + y, z), mark == '.' ? "minecraft:air" : key.get(String.valueOf(mark)).getAsString());
                }
            }
        }
        return out;
    }
}
