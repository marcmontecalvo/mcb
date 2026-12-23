package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.order.PlaceRules;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.PourCell;
import com.vulpine.mcb.core.build.order.Stock;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The large mansion estate (tests/fixtures/schematics/mansion-large.build.json), converted as its litematic is: a
 * 169 x 40 x 142 box, 81,985 blocks, water kept. A build job takes it whole.
 */
class MansionTemplateTest {
    private static final String WATER = "minecraft:water[level=0]";

    private static Template mansion() {
        return Template.load(Golden.dir().toAbsolutePath().getParent().getParent()
            .resolve("tests/fixtures/schematics/mansion-large.build.json"), new Cell(0, 63, 0), 0, false);
    }

    @Test
    void theMansionLoadsWholeWithItsWater() {
        Map<Cell, String> cells = mansion().cells();
        assertEquals(169 * 40 * 142, cells.size());
        assertEquals(81_985, cells.values().stream().filter(s -> !BlockState.isAir(s)).count());
        assertEquals(499, cells.values().stream().filter("minecraft:water[level=0]"::equals).count());
    }

    /** The rules over the mansion as it stands in {@code world}, for a crew with every item and a few buckets. */
    private record Crew(PlaceRules rules, Map<String, Integer> stock) {
        static Crew of(MemoryWorld world, Template mansion) {
            BuildBoard board = new BuildBoard(mansion, Facts.vanilla(), world, BuildBoard.watchBox(mansion, 1));
            world.listen(board);
            Map<String, Integer> stock = new HashMap<>();
            mansion.cells().values().stream().distinct()
                .forEach(s -> Materials.cost(s, Facts.vanilla()).keySet().forEach(item -> stock.put(item, 100_000)));
            return new Crew(new PlaceRules(board), stock);
        }

        Plan plan(int full, int empty) {
            stock.put("minecraft:water_bucket", full);
            stock.put("minecraft:bucket", empty);
            return rules.plan(Stock.of(stock), Set.of(), Set.of());
        }
    }

    @Test
    void everyWaterSourceIsPlannedAndTwoBucketsFillThemAll() {
        Template mansion = mansion();
        Set<Cell> water = mansion.cells().entrySet().stream().filter(e -> e.getValue().equals(WATER))
            .map(Map.Entry::getKey).collect(Collectors.toSet());
        MemoryWorld world = new MemoryWorld();
        world.fill(new Box(new Cell(-2, 61, -2), new Cell(171, 62, 144)), "minecraft:dirt");
        Plan first = Crew.of(world, mansion).plan(2, 0);
        assertEquals(water, first.pours().stream().map(PourCell::cell).collect(Collectors.toSet()));
        assertTrue(first.pours().stream().allMatch(p -> p.status() == PourCell.Status.WALLS), "nothing is dug or walled yet");

        // the house stands and only the water is missing: every round pours what is ready, fills what fills by itself
        mansion.cells().forEach((c, s) -> { if (!s.equals(WATER)) world.set(c, s); else world.set(c, BlockState.AIR); });
        Crew crew = Crew.of(world, mansion);
        int full = 2, empty = 0, rounds = 0;
        for (Plan p = crew.plan(full, empty); !p.pours().isEmpty(); p = crew.plan(full, empty)) {
            assertTrue(++rounds < 600, () -> "still dry: " + water.stream().filter(c -> !WATER.equals(world.state(c))).toList());
            assertNull(p.shortfall().get("minecraft:water_bucket"));
            int before = full;
            for (PourCell c : p.pours()) {
                if (c.status() == PourCell.Status.FILLS) world.set(c.cell(), WATER);
                else if (c.status() == PourCell.Status.READY && full > 0) {
                    world.set(c.cell(), WATER);
                    full--;
                    empty++;
                }
            }
            if (full == before && !p.scoops().isEmpty()) {
                full++;
                empty--;
            } else if (full == before) {
                assertTrue(p.pours().stream().anyMatch(c -> c.status() == PourCell.Status.FILLS), "stuck: " + p.pours());
            }
        }
        assertEquals(water, water.stream().filter(c -> WATER.equals(world.state(c))).collect(Collectors.toSet()));
    }

    @Test
    void aBuildJobTakesEveryBlockOfIt() {
        SimWorld w = new SimWorld();
        w.rest(c -> c.y() < 62 ? "minecraft:dirt" : c.y() == 62 ? "minecraft:grass_block[snowy=false]" : BlockState.AIR);
        Cell chest = new Cell(-6, 63, -6);
        w.putContainer(chest, "minecraft:chest", Map.of("minecraft:sandstone", 64));
        SimBuild b = new SimBuild(w, mansion(), BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(-4, 63, -4), Map.of());
        b.start();
        assertEquals(JobStatus.RUNNING, b.job.status());
        // less 196 logs and leaves of the four trees that are grown, and four upper halves of plants cut in two
        assertEquals(81_985 - 196 - 4, b.job.snapshot().get("total"));
    }
}
