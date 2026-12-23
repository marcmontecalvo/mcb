package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Creative bodies building the lab's own houses on flat ground, every cell checked at the end. */
class HouseTest {
    private static final Cell ORIGIN = new Cell(0, 64, 0);
    private static final Cell HOME = new Cell(-4, 64, 0);

    /** A room with every kind of container, sign and fixture, a planted pool and a pit of lava; built live as well. */
    @ParameterizedTest
    @CsvSource({"1, 2000", "3, 2000"})
    void theFittedRoom(int bodies, int maxTicks) {
        build("fitted-room", bodies, maxTicks);
    }

    @Test
    void theSmallHouse() {
        build("small-house", 1, 1_000);
    }

    /** One body takes about 2960 ticks: two and a half minutes in the game. The patched survival builder took 2761. */
    @ParameterizedTest
    @CsvSource({"1, 6000", "2, 3200", "3, 3200", "5, 3200", "10, 3200"})
    void theLargeHouse(int bodies, int maxTicks) {
        build("house-large", bodies, maxTicks);
    }

    private static void build(String house, int bodies, int maxTicks) {
        Template template = Template.load(schematics().resolve(house + ".build.json"), ORIGIN);
        Map<Cell, String> targets = template.cells();
        SimWorld world = SimWorld.sparse().rest(c -> c.y() < 63 ? "minecraft:dirt"
                : c.y() == 63 ? "minecraft:grass_block[snowy=false]" : "minecraft:air");
        Simulation sim = new Simulation(world);
        sim.hub().onError((failed, where, error) -> {
            throw new AssertionError(where, error);
        });
        List<SimBody> crew = new ArrayList<>();
        for (int i = 0; i < bodies; i++) {
            crew.add(sim.addBody("bot" + i, HOME.offset(0, 0, 2 * i), Map.of()).creative(true));
        }
        CreativeBuildJob job = new CreativeBuildJob("job", world, ShapeTable.vanilla(), BlockTable.vanilla(), targets, template.data(), world.entities());
        world.listen(job.changes());
        sim.start(job);

        long[] took = new long[maxTicks + 1];
        int[] ticks = {0};
        long[] last = {System.nanoTime()};
        Map<String, Integer> doing = new TreeMap<>();
        sim.runUntil(s -> {
            long now = System.nanoTime();
            took[ticks[0]++] = now - last[0];
            CrewTest.apart(crew);
            if (Boolean.getBoolean("mcb.doing")) {
                states(job).forEach(state -> doing.merge(state, 1, Integer::sum));
            }
            last[0] = System.nanoTime();
            return job.status().terminal();
        }, maxTicks);

        Map<Cell, String> wrong = new TreeMap<>();
        targets.forEach((cell, state) -> {
            if (!BlockMatch.matches(state, world.state(cell))) wrong.put(cell, state + " has " + world.state(cell));
        });
        long[] sorted = Arrays.copyOf(took, ticks[0]);
        Arrays.sort(sorted);
        System.out.printf("HOUSE %s x%d: %s, %d ticks; ms per tick: mean %.1f p99 %.1f most %.1f; %d wrong; %s%n", house,
                bodies, job.status(), ticks[0], Arrays.stream(sorted).average().orElse(0) / 1e6,
                sorted[sorted.length * 99 / 100] / 1e6, sorted[sorted.length - 1] / 1e6, wrong.size(), doing);
        assertEquals(Map.of(), wrong, () -> job.snapshot().toString());
        template.data().forEach((cell, data) -> assertEquals(data.slots(), world.inside(cell), () -> "in " + cell));
        template.data().forEach((cell, data) -> data.fixtures().forEach(want -> assertTrue( // whatever picture a painting shows
                world.hung(cell).stream().anyMatch(want::in), () -> want + " in " + world.hung(cell))));
        assertEquals(JobStatus.DONE, job.status(), () -> job.snapshot().toString());
        assertTrue(ticks[0] < maxTicks);
    }

    @SuppressWarnings("unchecked")
    private static List<String> states(CreativeBuildJob job) {
        return ((Map<String, Map<String, Object>>) job.snapshot().get("bodies")).values().stream()
                .map(body -> body.get("state").toString().split(" ")[0]).toList();
    }

    static Path schematics() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path found = dir.resolve("tests/fixtures/schematics");
            if (Files.isDirectory(found)) return found;
        }
        throw new IllegalStateException("tests/fixtures/schematics is not above " + Path.of("").toAbsolutePath());
    }
}
