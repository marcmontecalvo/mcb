package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Cells no standing spot reaches, in the simulator: a body raises a scaffolding tower beside them, climbs
 * it, works from the top and takes the tower down; a block hanging in the air gets scaffolding to be
 * placed against. Whole jobs on hand-made templates, so every piece (planning, claims, climbing,
 * placing, cleanup with the collapse) has to work together.
 */
class ScaffoldingTest {
    static final String STONE = "minecraft:cobblestone";
    static final String SCAFFOLDING = "minecraft:scaffolding";

    static SimWorld ground() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        return w;
    }

    static SimBuild build(SimWorld w, Map<Cell, String> template, Map<String, Integer> items, BuildOptions options) {
        SimBuild b = new SimBuild(w, BuildRig.template(template), options, java.util.List.of());
        b.add("b0", new Cell(-3, 65, 0), items);
        return b.start();
    }

    /** Every scaffolding block standing, for the failure message as well as the count. */
    static java.util.List<String> standing(SimWorld w) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (int x = -12; x <= 18; x++) {
            for (int y = 65; y <= 90; y++) {
                for (int z = -12; z <= 18; z++) if (States.isScaffolding(w.state(new Cell(x, y, z)))) out.add(x + "," + y + "," + z);
            }
        }
        return out;
    }

    @Test
    void aCellOnlyATowerReachesIsBuiltAndTheTowerComesDown() {
        Map<Cell, String> pillar = new LinkedHashMap<>();
        for (int y = 65; y <= 76; y++) pillar.put(new Cell(0, y, 0), STONE);
        SimWorld w = ground();
        SimBuild b = build(w, pillar, Map.of(STONE, 12, SCAFFOLDING, 30), BuildOptions.defaults());
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : pillar.keySet()) assertEquals(STONE, w.state(c), c.text());
        assertEquals(java.util.List.of(), standing(w), "the tower is gone");
        assertTrue(b.job.board().scaffolds().isEmpty());
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> bodies = (Map<String, Map<String, Object>>) b.job.snapshot().get("bodies");
        assertTrue((int) bodies.get("b0").get("placed") > 12, "scaffolding went in: " + bodies);
        assertTrue((int) bodies.get("b0").get("broken") >= 1, "and came out: " + bodies);
    }

    @Test
    void aBlockHangingInTheAirGetsScaffoldingToBePlacedAgainst() {
        Map<Cell, String> overhang = new LinkedHashMap<>();
        overhang.put(new Cell(3, 67, 3), STONE);
        SimWorld w = ground();
        overhang.put(new Cell(2, 65, 2), STONE); // the template's lowest layer sits on the ground, so site prep has nothing to fill
        SimBuild b = build(w, overhang, Map.of(STONE, 2, SCAFFOLDING, 10), BuildOptions.defaults());
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(STONE, w.state(new Cell(3, 67, 3)));
        assertEquals(java.util.List.of(), standing(w));
    }

    @Test
    void twoBodiesShareOneTowerAndBothFinish() {
        Map<Cell, String> pillars = new LinkedHashMap<>();
        for (int y = 65; y <= 74; y++) {
            pillars.put(new Cell(0, y, 0), STONE);
            pillars.put(new Cell(4, y, 0), STONE);
        }
        SimWorld w = ground();
        SimBuild b = new SimBuild(w, BuildRig.template(pillars), BuildOptions.defaults(), java.util.List.of());
        b.add("b0", new Cell(-3, 65, 0), Map.of(STONE, 20, SCAFFOLDING, 30));
        b.add("b1", new Cell(-3, 65, 3), Map.of(SCAFFOLDING, 30));
        b.start();
        b.run(8000);
        String where = b.sim.bodies().stream().map(x -> x.id() + "@" + x.feet().text() + " below=" + w.state(x.feet().offset(0, -1, 0))
            + " at=" + w.state(x.feet()) + " standable=" + b.sim.rules().standable(w, x.feet()) + " op=" + x.currentOp()).toList().toString();
        assertEquals(JobStatus.DONE, b.job.status(), where + " " + b.job.snapshot());
        assertEquals(java.util.List.of(), standing(w));
    }
}
