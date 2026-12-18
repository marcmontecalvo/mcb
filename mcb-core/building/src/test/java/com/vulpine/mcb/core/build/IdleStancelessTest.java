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
 * Cells no stance reaches, while the body that holds the scaffolding has an errand of its own (run
 * 20261218T185506533489Z: two bodies finished their cells, one of them held the scaffolding and went to a chest
 * for stock, and the other sat idle until the errand was over and the tower stood, five hundred ticks later).
 */
class IdleStancelessTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String SCAFFOLDING = "minecraft:scaffolding";
    static final Cell TOP = new Cell(0, 80, 0);
    /** The first plank of the pillar that no stand on the platform reaches. */
    static final Cell FIRST = new Cell(0, 71, 0);

    static SimWorld ground() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(120, 64, 30)), "minecraft:stone");
        w.fill(Box.of(new Cell(-1, 68, -1), new Cell(1, 68, 1)), "minecraft:stone");
        return w;
    }

    static final Cell CHEST = new Cell(92, 65, 0);

    /**
     * b1 builds a plank pillar over a platform with one plank and no scaffolding to climb by; b0 holds all of the
     * scaffolding, and the planks for the rest of the pillar come to a chest ninety blocks off once the cell is
     * known to have no stance (see {@link #restockOnceStanceless}). The chest is known to hold no scaffolding, so b1
     * cannot plan the tower itself.
     */
    private SimBuild holderWithAnErrand(SimWorld w) {
        Map<Cell, String> template = new LinkedHashMap<>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) template.put(new Cell(x, 68, z), "minecraft:stone");
        for (int y = 69; y <= 80; y++) template.put(new Cell(0, y, 0), PLANKS);
        w.set(new Cell(0, 69, 0), PLANKS); // the two it reaches from the platform are in already
        w.set(new Cell(0, 70, 0), PLANKS);
        template.put(new Cell(90, 65, 0), "minecraft:stone"); // a built stone far off: the site spans to the chest
        w.set(new Cell(90, 65, 0), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", Map.of());
        SimBuild b = new SimBuild(w, BuildRig.template(template), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(4, 65, 3), Map.of(SCAFFOLDING, 30));
        b.add("b1", new Cell(1, 69, 0), Map.of(PLANKS, 1));
        b.rig.ledger.observe(CHEST, Map.of(), 0, "earlier"); // seen: nothing in it yet
        return b.start();
    }

    /** The planks reach the chest the tick the crew has the cell down as stanceless: the holder decides next with both known. */
    private long restockOnceStanceless(SimBuild b, SimWorld w) {
        long t = 0;
        while (b.job.crew().stanceless(t).isEmpty() && t < 1000) {
            b.run(1);
            t++;
        }
        w.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 150));
        b.rig.ledger.observe(CHEST, Map.of(PLANKS, 150), t, "restocked");
        return t;
    }

    @Test
    void theHolderOfTheScaffoldingRaisesTheTowerForCellsNoStanceReachesBeforeItGoesForStock() {
        SimWorld w = ground();
        SimBuild b = holderWithAnErrand(w);
        b.job.crew().deferrals.noStance(FIRST, 0); // what b1's first try at the plank finds out
        long from = restockOnceStanceless(b, w);
        long planned = -1;
        for (long t = from; t < from + 1500 && planned < 0; t++) {
            b.run(1);
            if (b.job.crew().scaffolding.of("b0") != null) planned = t - from;
        }        assertTrue(planned >= 0 && planned <= 60, "b0 plans the tower first, not after the trip to the chest: planned " + planned + " ticks after the restock (from " + from + ")");
    }

    /**
     * One body on top of the one-wide tower, a teammate in the column below it: the one on top has no way down but through
     * the other, and the scaffold that comes next goes into the cell it stands in. It asks the one below to step aside,
     * as a player would (a share's walk to a carrier on the tower left the receiver there, run-shaped by the hand-off the
     * sim cannot make).
     */
    @Test
    void aBodyInTheColumnBelowStepsAsideForOneOnTopOfTheTower() {
        SimWorld w = ground();
        SimBuild b = holderWithAnErrand(w);
        restockOnceStanceless(b, w);
        var top = b.sim.bodies().stream().filter(s -> s.id().equals("b1")).findFirst().orElseThrow();
        var below = b.sim.bodies().stream().filter(s -> s.id().equals("b0")).findFirst().orElseThrow();
        for (int i = 0; i < 4000 && top.feet().y() < 73; i++) b.run(1);
        assertTrue(top.feet().y() >= 73, "b1 climbed the tower: " + top.feet());
        below.setFeet(new Cell(-2, top.feet().y() - 2, 0)); // in the column, under the one on top
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    @Test
    void theCrewFinishesThePillar() {
        SimWorld w = ground();
        SimBuild b = holderWithAnErrand(w);
        restockOnceStanceless(b, w);
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(PLANKS, w.state(TOP));
    }
}
