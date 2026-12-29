package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * No scaffolding to be had: a body pillars up on dirt, cobble or netherrack it has to spare, works from the top and digs
 * the pillar out from under itself on the way down, as a player does.
 */
class PillarTowerTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String DIRT = "minecraft:dirt";
    private static final String COBBLE = "minecraft:cobblestone";
    private static final String PICKAXE = "minecraft:wooden_pickaxe";
    private static final Cell START = new Cell(-3, 65, 0);

    private static Map<Cell, String> pillar(int x, int top) {
        Map<Cell, String> out = new LinkedHashMap<>();
        for (int y = 65; y <= top; y++) out.put(new Cell(x, y, 0), PLANKS);
        return out;
    }

    /** Blocks of the item standing over the ground. */
    private static List<String> standing(SimWorld w, String item) {
        List<String> out = new ArrayList<>();
        for (int x = -12; x <= 18; x++) for (int y = 65; y <= 90; y++) for (int z = -12; z <= 18; z++) {
            Cell c = new Cell(x, y, z);
            if (item.equals(BlockState.name(w.state(c)))) out.add(c.text());
        }
        return out;
    }

    private static void assertBuilt(SimBuild b, SimWorld w, Map<Cell, String> template) {
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        template.forEach((c, s) -> assertEquals(s, w.state(c), c.text()));
        assertTrue(b.job.board().scaffolds().isEmpty());
        for (SimBody body : b.sim.bodies()) assertEquals(20.0, body.vitals().health(), "nobody fell: " + body.id());
    }

    private static SimBuild build(SimWorld w, Map<Cell, String> template, Map<String, Integer> items, Cell... chests) {
        SimBuild b = new SimBuild(w, BuildRig.template(template), BuildOptions.defaults(), List.of(chests));
        b.add("b0", START, items);
        return b.start();
    }

    @Test
    void aBodyWithDirtToSparePillarsUpAndDigsItselfDownAgain() {
        SimWorld w = ScaffoldingTest.ground();
        Map<Cell, String> template = pillar(0, 76);
        SimBuild b = build(w, template, Map.of(PLANKS, 12, DIRT, 20));
        b.run(6000);
        assertBuilt(b, w, template);
        assertEquals(List.of(), standing(w, DIRT));
        assertEquals(20, b.sim.bodies().getFirst().inventory().count(DIRT), "every block came back");
    }

    @Test
    void aCellJustOutOfReachOfTheGroundGetsAPillarToo() {
        for (int top = 70; top <= 73; top++) {
            SimWorld w = ScaffoldingTest.ground();
            Map<Cell, String> template = pillar(0, top);
            SimBuild b = build(w, template, Map.of(PLANKS, 12, DIRT, 16));
            b.run(5000);
            assertBuilt(b, w, template);
            assertEquals(List.of(), standing(w, DIRT), "top " + top);
        }
    }

    @Test
    void theDirtIsFetchedFromTheChests() {
        SimWorld w = ScaffoldingTest.ground();
        Cell chest = new Cell(-6, 65, 0);
        w.putContainer(chest, "minecraft:chest", Map.of(PLANKS, 12, DIRT, 64));
        Map<Cell, String> template = pillar(0, 76);
        SimBuild b = build(w, template, Map.of(), chest);
        b.run(8000);
        assertBuilt(b, w, template);
        assertEquals(List.of(), standing(w, DIRT));
    }

    @Test
    void cobbleServesWithAPickaxeToTakeItBack() {
        SimWorld w = ScaffoldingTest.ground();
        Map<Cell, String> template = pillar(0, 76);
        SimBuild b = build(w, template, Map.of(PLANKS, 12, COBBLE, 20, PICKAXE, 1));
        b.run(6000);
        assertBuilt(b, w, template);
        assertEquals(20, b.sim.bodies().getFirst().inventory().count(COBBLE));
    }

    /** Broken by hand cobble is gone, and it takes for ever: the job says what it lacks instead. */
    @Test
    void cobbleWithoutAPickaxeIsNoPillar() {
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = build(w, pillar(0, 76), Map.of(PLANKS, 12, COBBLE, 20));
        b.run(6000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(((Map<?, ?>) b.job.snapshot().get("shortfall")).containsKey(ScaffoldPlans.ITEM), b.job.snapshot().toString());
        assertEquals(List.of(), standing(w, COBBLE));
    }

    /** What the house is still to be built of is not climbed on. */
    @Test
    void theHousesOwnBlocksAreNotSpare() {
        SimWorld w = ScaffoldingTest.ground();
        Map<Cell, String> template = new LinkedHashMap<>();
        for (int y = 65; y <= 76; y++) template.put(new Cell(0, y, 0), COBBLE);
        SimBuild b = build(w, template, Map.of(COBBLE, 12, PICKAXE, 1));
        b.run(6000);
        assertEquals("gather_failed", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        for (String c : standing(w, COBBLE)) assertTrue(c.startsWith("0,"), c);
    }

    @Test
    void scaffoldingIsUsedWhereThereIsEnoughOfIt() {
        SimWorld w = ScaffoldingTest.ground();
        List<Cell> dirt = new ArrayList<>();
        w.listen((c, was, is) -> {
            if (DIRT.equals(is)) dirt.add(c);
        });
        Map<Cell, String> template = pillar(0, 76);
        SimBuild b = build(w, template, Map.of(PLANKS, 12, DIRT, 20, ScaffoldPlans.ITEM, 30));
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), dirt);
    }

    @Test
    void twoBodiesEachPillarForTheirOwn() {
        SimWorld w = ScaffoldingTest.ground();
        Map<Cell, String> template = pillar(0, 76);
        template.putAll(pillar(10, 76));
        SimBuild b = new SimBuild(w, BuildRig.template(template), BuildOptions.defaults(), List.of());
        b.add("b0", START, Map.of(PLANKS, 24, DIRT, 20));
        b.add("b1", new Cell(-3, 65, 3), Map.of(PLANKS, 24, DIRT, 20));
        b.start();
        b.run(9000);
        assertBuilt(b, w, template);
        assertEquals(List.of(), standing(w, DIRT));
    }

    /** A solid pillar left standing (a walk's own, an earlier run's) comes down though the ground does not reach its top. */
    @Test
    void aSolidTowerNobodyIsOnComesDownFromAPillarBesideIt() {
        SimWorld w = ScaffoldingTest.ground();
        Cell done = new Cell(0, 65, 0);
        List<Cell> left = new ArrayList<>();
        for (int y = 65; y <= 74; y++) left.add(new Cell(6, y, 6));
        left.forEach(c -> w.set(c, DIRT));
        SimBuild b = new SimBuild(w, BuildRig.template(Map.of(done, PLANKS)), BuildOptions.defaults(), List.of());
        b.job.adoptScaffolds(left);
        b.add("b0", START, Map.of(PLANKS, 1, DIRT, 20));
        b.start();
        b.run(8000);
        assertBuilt(b, w, Map.of(done, PLANKS));
        assertEquals(List.of(), standing(w, DIRT));
        assertFalse(b.job.snapshot().toString().contains("leftover=[{"));
    }
}
