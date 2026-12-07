package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.States;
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

    /**
     * A tower broken at its root falls as items, the whole column of it: the builder waits for them to land and walks
     * over every one, as a player would, before the job is done. Nothing of it is left lying.
     */
    @Test
    void aTowerThatFellIsPickedUpBeforeTheJobIsDone() {
        Map<Cell, String> pillar = new LinkedHashMap<>();
        for (int y = 65; y <= 76; y++) pillar.put(new Cell(0, y, 0), STONE);
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        SimBuild b = new SimBuild(w, BuildRig.template(pillar), BuildOptions.defaults(), List.of());
        var body = b.add("b0", new Cell(-3, 65, 0), Map.of(STONE, 12, SCAFFOLDING, 30));
        b.start();
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), standing(w), "the tower is gone");
        assertEquals(List.of(), lying(w), "nothing of it lies about");
        assertEquals(30, body.inventory().count(SCAFFOLDING), "every block of the tower came back");
    }

    /**
     * Two pillars only towers reach, and scaffolding for one tower: the first tower, idle once its pillar is up, is taken
     * down and picked up for the second, as a player would, rather than the build stalling or fetching dirt.
     */
    @Test
    void aShortTowerTakesTheIdleTowerDown() {
        Map<Cell, String> pillars = new LinkedHashMap<>();
        for (int y = 65; y <= 76; y++) {
            pillars.put(new Cell(0, y, 0), STONE);
            pillars.put(new Cell(10, y, 0), STONE);
        }
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        SimBuild b = new SimBuild(w, BuildRig.template(pillars), BuildOptions.defaults(), List.of());
        int carried = 10;
        var body = b.add("b0", new Cell(-3, 65, 0), Map.of(STONE, 24, SCAFFOLDING, carried));
        b.start();
        b.run(16000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : pillars.keySet()) assertEquals(STONE, w.state(c), c.text());
        assertEquals(List.of(), standing(w), "the towers are gone");
        assertEquals(List.of(), lying(w), "nothing of them lies about");
        assertEquals(carried, body.inventory().count(SCAFFOLDING), "every block came back");
        assertEquals(0, body.inventory().count("minecraft:dirt"), "no dirt was fetched");
    }

    /** Every scaffolding item lying on the site. */
    static List<String> lying(SimWorld w) {
        return w.drops().near(3, 70, 3, 64).stream().filter(d -> d.item().equals(SCAFFOLDING))
            .map(d -> d.count() + "@" + d.cell().text()).toList();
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
    void aBodyWithoutScaffoldingDoesNotRuleTheTowerOutForOneThatHasIt() {
        Map<Cell, String> pillar = new LinkedHashMap<>();
        for (int y = 65; y <= 72; y++) pillar.put(new Cell(0, y, 0), STONE);
        SimWorld w = ground();
        SimBuild b = new SimBuild(w, BuildRig.template(pillar), BuildOptions.defaults(), java.util.List.of());
        b.add("b0", new Cell(-3, 65, 0), Map.of()); // asks first, and has nothing to put up
        b.add("b1", new Cell(-3, 65, 3), Map.of(SCAFFOLDING, 30, STONE, 8));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(java.util.List.of(), standing(w));
    }

    /**
     * Three bodies at the chests split the scaffolding there evenly: the first does not take it all. Each takes its
     * share on its chest visit (Python's _scaffold_topup ran on every restock), so a tower load later asks for nothing.
     */
    @Test
    void aBodyThatFetchesScaffoldingLeavesTheOthersTheirPart() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) cells.put(new Cell(x, 65, 0), STONE);
        SimWorld w = ground();
        Cell chest = new Cell(-5, 65, 0);
        w.putContainer(chest, "minecraft:chest", Map.of(STONE, 4, SCAFFOLDING, 60));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), java.util.List.of(chest));
        var bodies = new java.util.ArrayList<com.vulpine.mcb.core.sim.SimBody>();
        for (int i = 0; i < 3; i++) bodies.add(b.add("b" + i, new Cell(-3, 65, i), Map.of()));
        b.start();
        for (int t = 0; t < 400 && bodies.stream().anyMatch(x -> x.inventory().count(SCAFFOLDING) == 0); t++) b.run(1);
        for (var body : bodies) assertEquals(20, body.inventory().count(SCAFFOLDING), body.id());
        Crew crew = b.job.crew();
        java.util.List<Cell> tower = java.util.List.of(new Cell(9, 65, 0), new Cell(9, 66, 0));
        crew.scaffolding.add(ScaffoldPlans.Plan.reach("b0", new Cell(10, 70, 0), tower));
        org.junit.jupiter.api.Assertions.assertNull(
            ScaffoldMoves.load(crew, "b0", bodies.getFirst().inventory(), b.job.now()), "it holds its share already");
    }

    /**
     * A lone builder takes a full carry on its first chest visit, past what the build needs, as Python's restock did; a
     * tower load later asks for nothing more.
     */
    @Test
    void aLoneBuilderTopsUpItsScaffoldingFromTheChests() {
        SimWorld w = ground();
        Cell chest = new Cell(-5, 65, 0);
        w.putContainer(chest, "minecraft:chest", Map.of(STONE, 4, SCAFFOLDING, 200));
        SimBuild b = new SimBuild(w, BuildRig.template(Map.of(new Cell(0, 65, 0), STONE)), BuildOptions.defaults(), List.of(chest));
        var body = b.add("b0", new Cell(-3, 65, 0), Map.of());
        b.start();
        for (int t = 0; t < 400 && body.inventory().count(SCAFFOLDING) == 0; t++) b.run(1);
        assertEquals(com.vulpine.mcb.core.supply.SupplyRules.SCAFFOLD_CARRY, body.inventory().count(SCAFFOLDING));
        Crew crew = b.job.crew();
        crew.scaffolding.add(ScaffoldPlans.Plan.reach("b0", new Cell(10, 70, 0), List.of(new Cell(9, 65, 0), new Cell(9, 66, 0))));
        org.junit.jupiter.api.Assertions.assertNull(ScaffoldMoves.load(crew, "b0", body.inventory(), b.job.now()),
            "it holds enough for the plan and is past the top-up threshold");
    }

    /** A wall somebody else finished can hide what the tower was for: the one that stands is then not the last word. */
    @Test
    void aTowerThatServedNothingIsAskedAboutAgainWhenABlockNearItsTargetChanges() {
        ScaffoldPlans plans = new ScaffoldPlans();
        Cell target = new Cell(0, 70, 0);
        plans.finished(target);
        plans.changed(new Cell(0, 69, 1), SCAFFOLDING + "[bottom=false,distance=0,waterlogged=false]", "minecraft:air");
        plans.changed(new Cell(0, 69, 1), "minecraft:air", SCAFFOLDING);
        plans.changed(new Cell(0, 70, 5), "minecraft:air", STONE);
        assertTrue(plans.settled(target, "a"), "scaffolding going up and down, or a block far off, changes nothing");
        plans.changed(new Cell(0, 70, 1), "minecraft:air", STONE);
        org.junit.jupiter.api.Assertions.assertFalse(plans.settled(target, "a"));
    }

    /** The shortest tower to the lantern is one block on top of the wall, which nobody on the ground can put there. */
    @Test
    void aTowerNobodyCanBeginIsPutUpElsewhere() {
        Map<Cell, String> wall = new LinkedHashMap<>();
        for (int y = 65; y <= 67; y++) for (int z = 0; z <= 2; z++) wall.put(new Cell(0, y, z), "minecraft:cobblestone");
        wall.put(new Cell(0, 68, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        SimWorld w = ground();
        SimBuild b = new SimBuild(w, BuildRig.template(wall), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-3, 65, 0), Map.of("minecraft:cobblestone", 9, "minecraft:lantern", 1, "minecraft:scaffolding", 30));
        b.start();
        b.run(800);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:lantern", BlockState.name(w.state(new Cell(0, 68, 0))));
    }

    /**
     * From the ground the log could be clicked on only from below, on the plank above it, which the layer rule keeps
     * out until the log is in: a stand that reaches the log only after the plank does not reach it.
     */
    @Test
    void aStandThatWouldNeedWorkTheLayerRuleHoldsBackIsNoStand() {
        Map<Cell, String> wall = new LinkedHashMap<>();
        for (int y = 65; y <= 69; y++) wall.put(new Cell(1, y, 0), STONE);
        for (int y = 65; y <= 66; y++) wall.put(new Cell(0, y, 0), STONE);
        SimWorld w = ground();
        wall.forEach(w::set);
        wall.put(new Cell(0, 67, 0), "minecraft:stripped_oak_log[axis=y]");
        wall.put(new Cell(0, 68, 0), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(wall), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-3, 65, 0), Map.of("minecraft:stripped_oak_log", 1, "minecraft:oak_planks", 1, SCAFFOLDING, 30));
        b.start();
        b.run(1000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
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
