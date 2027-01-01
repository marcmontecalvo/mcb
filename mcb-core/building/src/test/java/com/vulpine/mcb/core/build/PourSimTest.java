package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Builds with water and lava in them, end to end in the simulator. */
class PourSimTest {
    private static final String BRICKS = "minecraft:stone_bricks", WATER = "minecraft:water[level=0]", LAVA = "minecraft:lava[level=0]";
    private static final String STAIR = "minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=%s]";
    private static final Cell CHEST = new Cell(-4, 65, -4);

    /** A floor and a rim one high, with {@code fluid} in every cell inside the rim. */
    private static Map<Cell, String> basin(int side, String fluid) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= side + 1; x++) {
            for (int z = 0; z <= side + 1; z++) {
                boolean rim = x == 0 || z == 0 || x == side + 1 || z == side + 1;
                cells.put(new Cell(x, 65, z), BRICKS);
                cells.put(new Cell(x, 66, z), rim ? BRICKS : fluid);
            }
        }
        return cells;
    }

    private static SimBuild build(Map<Cell, String> cells, int bodies, Map<String, Integer> chest) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", chest);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        b.start();
        return b;
    }

    private static void assertBuilt(SimBuild b, Map<Cell, String> cells) {
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, want) -> assertEquals(BlockState.canonical(want), b.sim.world().state(c), c.text()));
    }

    @Test
    void twoBucketsFillABasin() {
        Map<Cell, String> cells = basin(3, WATER);
        SimBuild b = build(cells, 1, Map.of(BRICKS, 64, "minecraft:water_bucket", 2, "minecraft:scaffolding", 16));
        b.run(4000);
        assertBuilt(b, cells);
    }

    @Test
    void twoBodiesFillABasin() {
        Map<Cell, String> cells = basin(4, WATER);
        SimBuild b = build(cells, 2, Map.of(BRICKS, 96, "minecraft:water_bucket", 4, "minecraft:scaffolding", 32));
        b.run(4000);
        assertBuilt(b, cells);
    }

    @Test
    void theEmptyBucketsStayWithTheBodyWhileThereIsWaterToPour() {
        Map<Cell, String> cells = basin(4, WATER);
        SimBuild b = build(cells, 1, Map.of(BRICKS, 96, "minecraft:water_bucket", 2, "minecraft:scaffolding", 32));
        b.run(job -> {
            boolean dry = cells.entrySet().stream().anyMatch(e -> e.getValue().equals(WATER) && !WATER.equals(b.sim.world().state(e.getKey())));
            int stored = b.sim.world().container(CHEST).orElseThrow().count("minecraft:bucket");
            assertTrue(!dry || stored == 0, "put away with water still to pour");
            return job.status().terminal();
        }, 4000);
        assertBuilt(b, cells);
    }

    @Test
    void aCellThatShouldFillAndDoesNotIsPouredBeforeTheJobGivesUp() {
        Map<Cell, String> cells = basin(3, WATER);
        SimBuild b = build(cells, 1, Map.of("minecraft:water_bucket", 1, "minecraft:scaffolding", 16));
        // all of it stands but one cell between sources, and nothing stirs the water there
        Cell dry = new Cell(2, 66, 2);
        cells.forEach((c, s) -> { if (!c.equals(dry)) b.sim.world().set(c, s); });
        b.run(4000);
        assertBuilt(b, cells);
    }

    /** Two walls of a small pool are living coral. Put in first, as walls are, it died in the dry and came out again, over and over (live base, January 1). */
    @Test
    void livingCoralBesideWaterGoesInAfterIt() {
        String coral = "minecraft:tube_coral_block";
        Map<Cell, String> cells = basin(2, BRICKS);
        Cell water = new Cell(1, 66, 1);
        List<Cell> corals = List.of(new Cell(2, 66, 1), new Cell(1, 66, 2));
        cells.put(water, WATER);
        corals.forEach(c -> cells.put(c, coral));
        SimBuild b = build(cells, 1, Map.of(BRICKS, 64, coral, 2, "minecraft:water_bucket", 1, "minecraft:scaffolding", 16));
        b.run(job -> {
            for (Cell c : corals) assertTrue(!coral.equals(b.sim.world().state(c)) || WATER.equals(b.sim.world().state(water)), "in the dry at " + c.text());
            return job.status().terminal();
        }, 4000);
        assertBuilt(b, cells);
    }

    @Test
    void lavaTakesABucketForEachCell() {
        Map<Cell, String> cells = basin(1, LAVA);
        SimBuild b = build(cells, 1, Map.of(BRICKS, 32, "minecraft:lava_bucket", 1, "minecraft:scaffolding", 16));
        b.run(4000);
        assertBuilt(b, cells);
    }

    @Test
    void aStairIsPlacedAndThenWaterlogged() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(0, 65, 0), BRICKS);
        cells.put(new Cell(0, 66, 0), STAIR.formatted(true));
        cells.put(new Cell(2, 65, 0), BRICKS);
        cells.put(new Cell(2, 66, 0), STAIR.formatted(false));
        SimBuild b = build(cells, 1, Map.of(BRICKS, 8, "minecraft:oak_stairs", 2, "minecraft:water_bucket", 1));
        b.run(4000);
        assertBuilt(b, cells);
    }

    @Test
    void withNoBucketTheJobSaysWhatItLacks() {
        SimBuild b = build(basin(1, WATER), 1, Map.of(BRICKS, 32));
        b.run(4000);
        assertNotEquals(JobStatus.DONE, b.job.status());
        assertEquals(1, b.job.shortfall().get("minecraft:water_bucket"), String.valueOf(b.job.snapshot()));
    }
}