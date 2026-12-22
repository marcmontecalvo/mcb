package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Bodies in creative mode build the way a creative player does: no chest, no scaffolds, free blocks, instant breaking. */
class BuildCreativeSimTest {
    record Outcome(SimResult result, Map<Cell, String> world, BuildJob job, List<SimBody> bodies, SimWorld sim) {}

    /** No chest anywhere: a creative body needs none. */
    static Outcome build(int bodies) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        SimBuild b = new SimBuild(w, BuildRig.template(BuildSimTest.hut()), BuildOptions.defaults(), List.of());
        List<SimBody> made = new java.util.ArrayList<>();
        for (int i = 0; i < bodies; i++) made.add(b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of()).creative(true));
        b.start();
        SimResult r = b.run(2000);
        Map<Cell, String> out = new LinkedHashMap<>();
        for (Cell c : BuildSimTest.hut().keySet()) out.put(c, w.state(c));
        return new Outcome(r, out, b.job, made, w);
    }

    @Test
    void creativeBodiesBuildTheHutWithoutAChestOrScaffolds() {
        Outcome one = build(1);
        assertEquals(JobStatus.DONE, one.job().status(), String.valueOf(one.job().snapshot()));
        for (Map.Entry<Cell, String> e : BuildSimTest.hut().entrySet()) {
            assertEquals(com.vulpine.mcb.core.world.BlockState.canonical(e.getValue()), one.world().get(e.getKey()), e.getKey().text());
        }
        assertTrue(one.bodies().get(0).items().snapshot().counts().isEmpty(), "free blocks: nothing was taken from or added to the real inventory");
        for (int y = 65; y <= 69; y++) {
            for (int x = -2; x <= 8; x++) {
                for (int z = -2; z <= 8; z++) {
                    assertFalse(one.sim().state(new Cell(x, y, z)).contains("scaffolding"), "scaffolding left at " + x + "," + y + "," + z);
                }
            }
        }
    }

    /** A chest at the site is nothing to a body with every block at hand: it is not walked to and never read. */
    @Test
    void aCreativeBodyLeavesTheChestAlone() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        Cell chest = new Cell(-8, 65, 8);
        w.set(chest, "minecraft:chest");
        SimBuild b = new SimBuild(w, BuildRig.template(BuildSimTest.hut()), BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(-6, 65, -2), Map.of()).creative(true);
        b.start();
        assertNull(b.job.crew().supplies.surveyChest("b0", new Cell(-6, 65, -2), 0));
        b.run(2000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(b.job.crew().ledger().containers().stream().noneMatch(CrewStock.Container::known), "the chest was opened");
    }

    /** Dirt for the holes under the house is free too: none is dug from the hill outside the site, no chest is opened. */
    @Test
    void aCreativeBodyFillsHolesFromItsOwnBlocks() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 50, -12), new Cell(18, 64, 18)), "minecraft:stone");
        List<Cell> holes = List.of(new Cell(1, 64, 3), new Cell(2, 64, 3));
        for (Cell c : holes) w.set(c, "minecraft:air");
        List<Cell> hill = List.of(new Cell(9, 65, 5), new Cell(10, 65, 5));
        for (Cell c : hill) w.set(c, "minecraft:dirt");
        Cell chest = new Cell(-8, 65, 8);
        w.set(chest, "minecraft:chest");
        SimBuild b = new SimBuild(w, BuildRig.template(BuildSimTest.hut()), BuildOptions.defaults(), List.of(chest));
        SimBody body = b.add("b0", new Cell(-6, 65, -2), Map.of()).creative(true);
        b.start();
        b.run(2000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : holes) assertEquals("minecraft:dirt", w.state(c), c.text());
        for (Cell c : hill) assertEquals("minecraft:dirt", w.state(c), "dug from the hill: " + c.text());
        assertTrue(body.items().snapshot().counts().isEmpty(), "filler taken from the world: " + body.items().snapshot().counts());
        assertTrue(b.job.crew().ledger().containers().stream().noneMatch(CrewStock.Container::known), "the chest was opened");
    }

    private static BuildJob besideAnUnopenedChest(SimWorld w, Map<Cell, String> cells) {
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        Cell chest = new Cell(-8, 65, 8);
        w.set(chest, "minecraft:chest");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(-6, 65, -2), Map.of()).creative(true);
        b.start();
        b.run(2000);
        return b.job;
    }

    /**
     * Two hoppers that face each other need a block to click between them. The unopened chest is no hope of
     * scaffolding to a crew that never opens one: the prop is a block it has (house-large stopped two short on this).
     */
    @Test
    void facingHoppersArePlacedAgainstABlockItHas() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 1; x++) for (int y = 65; y <= 66; y++) cells.put(new Cell(x, y, -1), "minecraft:stone");
        Cell east = new Cell(0, 66, 0);
        Cell west = new Cell(1, 66, 0);
        cells.put(east, "minecraft:hopper[enabled=true,facing=east]");
        cells.put(west, "minecraft:hopper[enabled=true,facing=west]");
        SimWorld w = new SimWorld();
        BuildJob job = besideAnUnopenedChest(w, cells);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertTrue(w.state(east).contains("facing=east"), w.state(east));
        assertTrue(w.state(west).contains("facing=west"), w.state(west));
        assertTrue(job.board().scaffolds().isEmpty(), "a prop was left standing");
    }

    /** The plant for a pot comes from the creative inventory like any block. */
    @Test
    void aPotIsPlantedFromTheCreativeInventory() {
        Cell pot = new Cell(0, 65, 0);
        SimWorld w = new SimWorld();
        BuildJob job = besideAnUnopenedChest(w, Map.of(pot, "minecraft:potted_lily_of_the_valley"));
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals("minecraft:potted_lily_of_the_valley", w.state(pot));
    }

    @Test
    void moreCreativeBodiesFinishSooner() {
        Outcome one = build(1);
        Outcome three = build(3);
        assertEquals(JobStatus.DONE, three.job().status(), String.valueOf(three.job().snapshot()));
        assertEquals(one.world(), three.world());
        assertTrue(three.result().ticks() < one.result().ticks(), three.result().ticks() + " ticks with three, " + one.result().ticks() + " with one");
    }

    @Test
    void creativeBeatsSurvivalOnTheSameHut() {
        Outcome creative = build(1);
        assertTrue(creative.result().ticks() < BuildSimTest.build(1).result().ticks());
    }
}
