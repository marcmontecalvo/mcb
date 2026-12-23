package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** One creative body building the lab's own houses on flat ground, every cell checked at the end. */
class HouseTest {
    private static final Cell ORIGIN = new Cell(0, 64, 0);
    private static final Cell HOME = new Cell(-4, 64, 0);

    @Test
    void theSmallHouse() {
        build("small-house", 1_000);
    }

    /** About 2960 ticks: two and a half minutes in the game. The patched survival builder took 2761 with one body. */
    @Test
    void theLargeHouse() {
        build("house-large", 3_200);
    }

    private static void build(String house, int maxTicks) {
        Template template = Template.load(schematics().resolve(house + ".build.json"), ORIGIN);
        Map<Cell, String> targets = template.cells();
        Map<Cell, List<SlotItem>> books = new TreeMap<>();
        template.data().forEach((cell, data) -> books.put(cell, data.slots()));
        SimWorld world = SimWorld.sparse().rest(c -> c.y() < 63 ? "minecraft:dirt"
                : c.y() == 63 ? "minecraft:grass_block[snowy=false]" : "minecraft:air");
        Simulation sim = new Simulation(world);
        sim.hub().onError((failed, where, error) -> {
            throw new AssertionError(where, error);
        });
        sim.addBody("Ada", HOME, Map.of()).creative(true);
        CreativeBuildJob job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, books);
        world.listen(job.changes());
        sim.start(job);

        int[] ticks = {0};
        long[] slowest = {0};
        long began = System.nanoTime();
        long[] last = {began};
        sim.runUntil(s -> {
            long now = System.nanoTime();
            slowest[0] = Math.max(slowest[0], now - last[0]);
            last[0] = now;
            ticks[0]++;
            return job.status().terminal();
        }, maxTicks);

        Map<Cell, String> wrong = new TreeMap<>();
        targets.forEach((cell, state) -> {
            if (!BlockMatch.matches(state, world.state(cell))) wrong.put(cell, state + " has " + world.state(cell));
        });
        System.out.printf("HOUSE %s: %s, %d ticks, %d ms, slowest tick %d ms, %d of %d cells wrong%n", house, job.status(),
                ticks[0], (System.nanoTime() - began) / 1_000_000, slowest[0] / 1_000_000, wrong.size(), targets.size());
        assertEquals(Map.of(), wrong, () -> job.snapshot().toString());
        books.forEach((cell, slots) -> assertEquals(slots, world.inside(cell), () -> "in " + cell));
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
    }

    private static Path schematics() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path found = dir.resolve("tests/fixtures/schematics");
            if (Files.isDirectory(found)) return found;
        }
        throw new IllegalStateException("tests/fixtures/schematics is not above " + Path.of("").toAbsolutePath());
    }
}
