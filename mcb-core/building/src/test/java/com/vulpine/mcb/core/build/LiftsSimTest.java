package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** On a wide site a body puts up a way to the next floor where it wants to go up, and does not walk to the far end for the one there is. */
class LiftsSimTest {
    private static final String STONE = ScaffoldingTest.STONE;
    private static final int LONG = 90, DEEP = 9, FLOOR = 72, ALL = LONG * DEEP + DEEP + 8 + 4;

    /** A floor on nothing with a way up at its far end only, and a low wall to build on it at the near one. */
    private static SimBuild build(int scaffolding) {
        SimWorld w = new SimWorld();
        for (int x = -20; x <= LONG + 20; x++) for (int z = -20; z <= DEEP + 20; z++) w.set(new Cell(x, 64, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < LONG; x++) for (int z = 0; z < DEEP; z++) cells.put(new Cell(x, FLOOR, z), STONE);
        for (int i = 0; i <= FLOOR - 65; i++) cells.put(new Cell(LONG + FLOOR - 65 - i, 65 + i, 4), STONE); // steps up to it
        for (int x : new int[] {0, LONG - 1}) for (int z : new int[] {0, DEEP - 1}) cells.put(new Cell(x, 65, z), STONE);
        cells.forEach(w::set);
        for (int z = 0; z < DEEP; z++) cells.put(new Cell(2, FLOOR + 1, z), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("a", new Cell(3, 65, 4), Map.of(STONE, DEEP, ScaffoldPlans.ITEM, scaffolding, "minecraft:iron_pickaxe", 1));
        return b.start();
    }

    private static List<JobEvent> lifts(SimBuild b) {
        return b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_tower") && "lift".equals(e.data().get("kind"))).toList();
    }

    @Test
    void aBodyPutsUpAColumnBesideWhereItGoesUp() {
        SimBuild b = build(32);
        b.run(j -> Integer.valueOf(ALL).equals(j.snapshot().get("done")), 3_000);
        assertEquals(ALL, b.job.snapshot().get("done"), String.valueOf(b.job.snapshot()));
        assertEquals(1, lifts(b).size(), "one way up serves all of it");
        String foot = String.valueOf(lifts(b).getFirst().data().get("foot"));
        assertTrue(Integer.parseInt(foot.split(",")[0]) < 15, "near the work: " + foot);
        assertTrue(b.sim.tick() < 300, "ticks " + b.sim.tick());
        b.run(20_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(0, b.job.board().scaffolds().size(), "it is taken down in the end");
    }

    @Test
    void withoutScaffoldingItWalksToTheWayThereIs() {
        SimBuild b = build(1);
        b.run(j -> Integer.valueOf(ALL).equals(j.snapshot().get("done")), 6_000);
        assertEquals(ALL, b.job.snapshot().get("done"), String.valueOf(b.job.snapshot()));
        assertEquals(0, lifts(b).size());
        assertTrue(b.sim.tick() > 600, "walked ticks " + b.sim.tick());
    }
}
