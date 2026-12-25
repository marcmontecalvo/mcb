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
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The big piston doors, built by one body on foot with what a chest beside them holds and half a stack of scaffolding. They are
 * tall, thin and full of holes, so nearly everything in them needs a tower, and there is not enough for all of those at once.
 */
class BigDoorSimTest {
    private static final Path DEVICES = Path.of("../redstone/src/main/resources/mcb/devices");
    private static final int STACK = 64, SLOTS = 27;

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"piston_door_6x6,64","piston_door_6x6,32","piston_door_5x5,64"})
    void standsAsItIsDrawn(String device, int scaffolding) throws IOException {
        Map<Cell, String> cells = drawing(device);
        SimWorld w = new SimWorld().drops(SimWorld.DropMode.ENTITIES);
        w.fill(Box.of(new Cell(-16, 60, -16), new Cell(60, 64, 45)), "minecraft:stone");
        List<Cell> chests = new ArrayList<>();
        Map<String, Integer> in = new TreeMap<>();
        int slots = 0;
        for (Map.Entry<String, Integer> e : materials(cells).entrySet()) {
            for (int left = e.getValue(); left > 0; left -= STACK) {
                in.merge(e.getKey(), Math.min(left, STACK), Integer::sum);
                if (++slots % SLOTS == 0) in = chest(w, chests, in);
            }
        }
        if (!in.isEmpty()) chest(w, chests, in);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), chests);
        b.add("b0", new Cell(-3, 65, 0), Map.of("minecraft:scaffolding", scaffolding, "minecraft:iron_pickaxe", 1, "minecraft:iron_axe", 1, "minecraft:iron_shovel", 1, "minecraft:bread", 64));
        w.listen((c, was, now) -> { if (!was.contains("scaffolding") && !was.contains("air") && !now.split("\\[")[0].equals(was.split("\\[")[0]) && cells.containsKey(c)) {
            System.out.println("CH " + c.text() + " " + was + " -> " + now + " want " + cells.get(c)); } });
        b.start();
        long begun = System.nanoTime();
        for (int t = 2000; t <= 60000 && !b.job.status().terminal(); t += 2000) {
            b.run(2000);
            System.out.println(device + "/" + scaffolding + " " + t + " " + b.job.snapshot().get("done") + " " + b.job.snapshot().get("phase") + " " + (System.nanoTime() - begun) / 1_000_000 + " ms");
        }
        System.out.println(device + "/" + scaffolding + " " + b.job.snapshot());
        List<String> missing = new ArrayList<>();
        for (Map.Entry<Cell, String> e : cells.entrySet()) if (!e.getValue().split("\\[")[0].equals(String.valueOf(w.state(e.getKey())).split("\\[")[0]) && missing.size() < 12) missing.add(e.getKey().text() + " " + e.getValue() + " is " + w.state(e.getKey()));
        System.out.println("MISSING " + missing);
        System.out.println("LYING " + w.drops().near(8, 70, 5, 60));
        System.out.println("HAS " + b.sim.bodies().iterator().next().inventory().counts() + " " + b.sim.bodies().iterator().next().feet());
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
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
