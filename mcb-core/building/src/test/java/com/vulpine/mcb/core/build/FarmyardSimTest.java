package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The small farm of {@code scripts/make-farmyard.py}, as it is built live: pens, a glass house for bees and a pool of squid. */
class FarmyardSimTest {
    private static final Cell ORIGIN = new Cell(3, 64, 2);

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void theFarmIsBuiltAndItsAnimalsAreBrought(int bodies) {
        SimWorld world = new SimWorld();
        world.fill(Box.of(new Cell(-40, 60, -40), new Cell(60, 63, 60)), "minecraft:grass_block[snowy=false]");
        Template farm = Template.load(Path.of("../../tests/fixtures/schematics/farmyard.build.json"), ORIGIN);
        Map<String, Integer> all = new LinkedHashMap<>(farm.materials());
        all.putAll(Map.of("minecraft:bread", 32, "minecraft:wheat", 8, "minecraft:wheat_seeds", 8, "minecraft:scaffolding", 32));
        List<Cell> chests = new ArrayList<>();
        Map<String, Integer> load = new HashMap<>();
        int slots = 0;
        for (var e : all.entrySet()) {
            int stack = e.getKey().endsWith("bucket") ? 1 : 64;
            for (int left = e.getValue(); left > 0; left -= stack) {
                load.merge(e.getKey(), Math.min(stack, left), Integer::sum);
                if (++slots % 27 == 0) load = store(world, chests, load);
            }
        }
        store(world, chests, load);
        SimBuild b = new SimBuild(world, farm, BuildOptions.defaults(), chests);
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(i, 64, 0), Map.of("minecraft:diamond_shovel", 1, "minecraft:diamond_pickaxe", 1, "minecraft:diamond_axe", 1));
        String[] kinds = {"cow", "cow", "sheep", "sheep", "chicken", "chicken", "horse", "wolf", "bee", "bee"};
        for (int i = 0; i < kinds.length; i++) if (!kinds[i].equals("bee")) b.sim.addAnimal(kinds[i] + i, "minecraft:" + kinds[i], new Cell(-8 - 3 * (i % 4), 64, 8 + 3 * (i / 4)), i);
        b.start();
        b.run(30000);
        assertEquals(JobStatus.DONE, b.job.status(), () -> "after " + b.sim.tick() + ": " + b.job.snapshot());
        List<String> left = ((List<?>) b.job.snapshot().get("animals_left")).stream().map(o -> ((Map<?, ?>) o).get("type") + " " + ((Map<?, ?>) o).get("reason")).toList();
        // the glass house has no door, and nobody leads a squid
        assertEquals(List.of("minecraft:bee no_gate", "minecraft:bee no_gate", "minecraft:squid comes_by_itself_or_in_a_bucket", "minecraft:squid comes_by_itself_or_in_a_bucket"), left);
        assertEquals(13, b.job.snapshot().get("animals"));
    }

    private static Map<String, Integer> store(SimWorld world, List<Cell> chests, Map<String, Integer> load) {
        chests.add(new Cell(-3, 64, 2 * chests.size() - 4));
        world.putContainer(chests.getLast(), "minecraft:chest", load);
        return new HashMap<>();
    }
}
