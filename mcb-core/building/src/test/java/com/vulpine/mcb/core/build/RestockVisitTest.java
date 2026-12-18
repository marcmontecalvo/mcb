package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A restock is one visit to the chests for everything the body's remaining work needs, as a player does it
 * (Python's refill took the whole phase's bill at once): the finished blocks the chests hold and the raw
 * materials of the ones they do not, not the one kind and then, a trip later, the other.
 */
class RestockVisitTest {
    private static final String LOG = "minecraft:oak_log";
    private static final String BIRCH_LOG = "minecraft:birch_log";
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String BIRCH = "minecraft:birch_planks";
    private static final String BRICKS = "minecraft:stone_bricks";
    private static final Cell CHEST = new Cell(-4, 65, -4);

    private final SimWorld world = new SimWorld();

    RestockVisitTest() {
        world.fill(Box.of(new Cell(-14, 64, -14), new Cell(60, 64, 18)), "minecraft:stone");
    }

    /** Four blocks the chest holds, eight and four it holds the logs of (two kinds of planks). */
    private static Map<Cell, String> cells() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) cells.put(new Cell(x, 65, 0), BRICKS);
        for (int x = 0; x < 8; x++) cells.put(new Cell(x, 65, 2), PLANKS);
        for (int x = 0; x < 4; x++) cells.put(new Cell(x, 65, 4), BIRCH);
        return cells;
    }

    /** The chest has been looked into already: the body knows what it holds before it sets out. */
    private SimBuild build(Map<String, Integer> stock) {
        world.putContainer(CHEST, "minecraft:chest", stock);
        SimBuild b = new SimBuild(world, BuildRig.template(cells()), BuildOptions.defaults(), List.of(CHEST));
        b.rig.ledger.observe(CHEST, stock, 0, "a");
        b.add("a", new Cell(-6, 65, 4), Map.of());
        return b;
    }

    @SuppressWarnings("unchecked")
    private static int fetches(SimBuild b) {
        Map<String, Object> bodies = (Map<String, Object>) b.job.snapshot().get("bodies");
        return ((Number) ((Map<String, Object>) bodies.get("a")).get("fetches")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static int fetches(SimBuild b, String id) {
        Map<String, Object> bodies = (Map<String, Object>) b.job.snapshot().get("bodies");
        return ((Number) ((Map<String, Object>) bodies.get(id)).get("fetches")).intValue();
    }

    @Test
    void twoBodiesShareTheOneVisitEachWithoutHoarding() {
        Map<String, Integer> stock = Map.of(BRICKS, 4, LOG, 2, BIRCH_LOG, 1);
        world.putContainer(CHEST, "minecraft:chest", stock);
        SimBuild b = new SimBuild(world, BuildRig.template(cells()), BuildOptions.defaults(), List.of(CHEST));
        b.rig.ledger.observe(CHEST, stock, 0, "a");
        b.add("a", new Cell(-6, 65, 4), Map.of());
        b.add("b", new Cell(-6, 65, 6), Map.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(fetches(b, "a") + fetches(b, "b") <= 2, "visits to the chests: " + b.job.snapshot().get("bodies"));
    }

    @Test
    void theFinishedAndTheCraftedComeInOneVisit() {
        SimBuild b = build(Map.of(BRICKS, 4, LOG, 2, BIRCH_LOG, 1));
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(fetches(b) <= 1, "visits to the chests: " + fetches(b) + " " + b.job.snapshot().get("bodies"));
    }
}
