package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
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

    /**
     * A pillar only a tower finishes and one block of scaffolding between three bodies: that nobody can put a tower up is
     * asked once, and the shelves across the site go in. Asked again each time the details opened, it closed them again,
     * and the bodies set out for them and turned back 165 times.
     */
    @Test
    void aTowerNobodyCanPutUpDoesNotCallTheBodiesBackFromTheDetails() {
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int y = 65; y <= 76; y++) house.put(new Cell(0, y, 0), STONE);
        List<Cell> shelves = java.util.stream.IntStream.range(0, 4).mapToObj(i -> new Cell(14, 65, 8 + 2 * i)).toList();
        shelves.forEach(c -> house.put(c, "minecraft:bookshelf"));
        SimWorld w = ground();
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 3; i++) b.add("b" + i, new Cell(-3, 65, i), Map.of(STONE, 12, "minecraft:bookshelf", 4, SCAFFOLDING, 1));
        b.start();
        var r = b.run(2500);
        for (Cell c : shelves) assertEquals("minecraft:bookshelf", w.state(c), c.text());
        assertTrue(r.failures().getOrDefault("cancelled", 0) < 20, r.table());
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

    @Test
    void brokenAndReplacedScaffoldTargetIsUnsettledWhileNeighborScaffoldingChangesKeepOtherTargetsSettled() {
        ScaffoldPlans plans = new ScaffoldPlans();
        Cell target = new Cell(0, 70, 0);
        Cell other = new Cell(0, 70, 1);
        plans.finished(target);
        plans.finished(other);
        plans.changed(target, SCAFFOLDING, "minecraft:air");
        plans.changed(target, "minecraft:air", SCAFFOLDING);
        assertFalse(plans.settled(target, "a"), "breaking and replacing target scaffolding must unsettle it");
        assertTrue(plans.settled(other, "a"), "neighbor scaffolding changes alone must keep other targets settled");
    }

    @Test
    void brokenStandingDownScaffoldClearsStandingAndToweredUnlessAlreadyDroppedByHeld() {
        SimWorld w = ground();
        Cell target1 = new Cell(2, 68, 0);
        List<Cell> tower1 = List.of(new Cell(1, 65, 0), new Cell(1, 66, 0));
        Cell target2 = new Cell(6, 68, 0);
        List<Cell> tower2 = List.of(new Cell(5, 65, 0), new Cell(5, 66, 0));
        w.set(target1, SCAFFOLDING);
        w.set(target2, SCAFFOLDING);
        for (Cell c : tower1) w.set(c, SCAFFOLDING);
        for (Cell c : tower2) w.set(c, SCAFFOLDING);
        BuildJob job = new BuildRig(w, new Simulation(w).hub()).job(
            BuildRig.template(new LinkedHashMap<>(Map.of(new Cell(0, 65, 0), STONE))), BuildOptions.defaults());
        job.adoptScaffolds(List.of(target1, target2));
        Crew crew = job.crew();
        crew.add(BuildJobTest.body("b0", new Cell(-3, 65, 0), SCAFFOLDING, 32));
        crew.scaffolding.add(ScaffoldPlans.Plan.down("b0", target1, tower1));
        crew.scaffolding.add(ScaffoldPlans.Plan.down("b1", target2, tower2));
        crew.add(BuildJobTest.body("b1", new Cell(-4, 65, 0), SCAFFOLDING, 32));
        assertEquals(List.of(), crew.scaffolding.tasks(crew, 1));
        assertTrue(crew.scaffolding.settled(target1, "b0"));
        assertTrue(crew.scaffolding.settled(target2, "b1"));

        // Case A: standing DOWN scaffold broken while still in standing -> clears standing & towered
        w.set(tower1.getFirst(), "minecraft:air");
        crew.scaffolding.changed(tower1.getFirst(), SCAFFOLDING, "minecraft:air");
        assertFalse(crew.scaffolding.settled(target1, "b0"), "broken live standing plan target must unsettle");
        assertFalse(crew.scaffolding.held(crew, 2).contains(tower1.getLast()), "standing plan should be dropped");

        // Case B: already dropped as stanceless by held() before cleanup breaks it -> keeps target2 settled
        crew.deferrals.noStance(target2, 3);
        crew.scaffolding.held(crew, 3);
        w.set(tower2.getFirst(), "minecraft:air");
        crew.scaffolding.changed(tower2.getFirst(), SCAFFOLDING, "minecraft:air");
        assertTrue(crew.scaffolding.settled(target2, "b1"), "stanceless tower dropped by held() must remain settled");
    }

    @Test
    void abandonClearsToweredTargetsForCleanup() {
        ScaffoldPlans plans = new ScaffoldPlans();
        Cell target = new Cell(0, 70, 0);
        plans.finished(target);
        assertTrue(plans.settled(target, "a"));
        plans.abandon(new ClaimTable());
        assertFalse(plans.settled(target, "a"), "abandon must clear towered so cleanup can raise DOWN towers");
    }

    @Test
    void scaffolderRaisesHighTowerAboveRimWhenLowerStancesCannotSeeTarget() {
        SimWorld w = ground();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                for (int y = 65; y <= 68; y++) w.set(new Cell(dx, y, dz), STONE);
            }
        }
        w.set(new Cell(0, 65, 0), STONE);
        Cell target = new Cell(0, 66, 0);
        w.set(target, SCAFFOLDING);
        Map<Cell, String> template = new LinkedHashMap<>();
        template.put(new Cell(0, 67, 0), STONE);
        template.put(new Cell(0, 68, 0), STONE);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) template.putIfAbsent(new Cell(dx, 69, dz), STONE);
        }
        BuildJob job = new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(template), BuildOptions.defaults());
        job.adoptScaffolds(List.of(target));
        Crew crew = job.crew();
        crew.add(BuildJobTest.body("b0", new Cell(-3, 65, 0), SCAFFOLDING, 32));
        crew.phase(Phase.CLEANUP);
        crew.abandoned(true);
        crew.deferrals.noStance(target, 1);
        Scout.Search look = new Scout.Search(crew, new Egress(crew), "b0", new Cell(-3, 65, 0), 1, false, null, 1);
        ScaffoldMoves.plan(look, com.vulpine.mcb.core.build.testing.Puppet.items(SCAFFOLDING, 32));
        ScaffoldPlans.Plan planned = crew.scaffolding.of("b0");
        assertTrue(planned != null && planned.target().equals(target), "expected tower for " + target + ", got " + planned);
        assertEquals(target.y() + 2, planned.cells().getLast().y() + 1, "feetY should be target.y + 2: " + planned.cells());
    }

    @Test
    void fallenTowerIsRetriedWithAlternativeTowerOnRaiseAgainWithoutRepeatingFailedTower() {
        SimWorld w = ground();
        for (int y = 65; y <= 69; y++) w.set(new Cell(0, y, 0), STONE);
        Cell target = new Cell(0, 70, 0);
        w.set(target, SCAFFOLDING);
        Cell done = new Cell(-6, 65, 0);
        w.set(done, STONE);

        BuildJob job = new BuildRig(w, new Simulation(w).hub()).job(
            BuildRig.template(new LinkedHashMap<>(Map.of(done, STONE))), BuildOptions.defaults());
        job.adoptScaffolds(List.of(target));
        Crew crew = job.crew();
        crew.add(BuildJobTest.body("b0", new Cell(-3, 65, 0), SCAFFOLDING, 32));
        crew.phase(Phase.CLEANUP);

        BuildTask task = new BuildTask(BuildTask.Kind.BREAK, target, null, null, Map.of(), null, false, 0, false, false, false, false);
        List<Cell> c1 = Scaffolder.cells(crew, task, crew.reach(), w, new Cell(-3, 65, 0), c -> true, 1);
        assertFalse(c1.isEmpty(), "initial tower c1 should be planned");

        for (Cell c : c1) w.set(c, SCAFFOLDING);
        crew.scaffolding.add(ScaffoldPlans.Plan.down("b0", target, c1));
        assertEquals(List.of(), crew.scaffolding.tasks(crew, 1));
        assertTrue(crew.scaffolding.settled(target, "b0"));

        // Mark stanceless so held() drops c1 from standing, then break c1 without cleanup clearing towered first.
        crew.deferrals.noStance(target, 2);
        crew.scaffolding.held(crew, 2);
        for (Cell c : c1) {
            w.set(c, BlockState.AIR);
            crew.scaffolding.changed(c, SCAFFOLDING, BlockState.AIR);
        }
        // Existing Case B invariant must remain intact immediately after break.
        assertTrue(crew.scaffolding.settled(target, "b0"));

        // raiseAgain -> retry un-marks target while keeping c1 in tried so an alternative tower c2 is selected.
        assertTrue(crew.scaffolding.retry(java.util.Set.of(target)), "retry should reopen target when c1 fell");
        assertFalse(crew.scaffolding.settled(target, "b0"));
        assertTrue(crew.scaffolding.tried(target, c1));

        List<Cell> c2 = Scaffolder.cells(crew, task, crew.reach(), w, new Cell(-3, 65, 0), c -> true, 3);
        assertFalse(c2.isEmpty(), "an alternative tower c2 should be found");
        assertFalse(c2.equals(c1), "failed tower c1 must not be repeated: c1=" + c1 + " c2=" + c2);

        // After MAX_TOWER_RETRIES (2) distinct towers fall, target must stay settled to prevent infinite thrashing.
        for (Cell c : c2) w.set(c, SCAFFOLDING);
        crew.scaffolding.add(ScaffoldPlans.Plan.down("b0", target, c2));
        crew.scaffolding.tasks(crew, 4);
        crew.deferrals.noStance(target, 5);
        crew.scaffolding.held(crew, 5);
        for (Cell c : c2) {
            w.set(c, BlockState.AIR);
            crew.scaffolding.changed(c, SCAFFOLDING, BlockState.AIR);
        }
        assertFalse(crew.scaffolding.retry(java.util.Set.of(target)), "must stop retrying after MAX_TOWER_RETRIES");
        assertTrue(crew.scaffolding.settled(target, "b0"));
    }

    /** The big door stood for want of one wire: the tower for it was up, and what it had been climbed from was gone. */
    @Test
    void aTowerThatStandsAndHelpsNobodyMakesRoomForAnother() {
        SimWorld w = ground();
        for (int y = 65; y <= 69; y++) w.set(new Cell(0, y, 0), STONE);
        Cell target = new Cell(0, 72, 0);
        w.set(target, SCAFFOLDING);
        Cell done = new Cell(-6, 65, 0);
        w.set(done, STONE);
        BuildJob job = new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(new LinkedHashMap<>(Map.of(done, STONE))), BuildOptions.defaults());
        job.adoptScaffolds(List.of(target));
        Crew crew = job.crew();
        crew.add(BuildJobTest.body("b0", new Cell(-3, 65, 0), SCAFFOLDING, 32));
        crew.phase(Phase.CLEANUP);
        List<Cell> first = List.of(new Cell(1, 65, 0));
        w.set(first.getFirst(), SCAFFOLDING);
        crew.scaffolding.add(ScaffoldPlans.Plan.down("b0", target, first));
        crew.scaffolding.tasks(crew, 1);
        assertTrue(crew.scaffolding.settled(target, "b0"), "one tower for each target");
        assertTrue(crew.scaffolding.retry(java.util.Set.of(target)), "it stands, and nobody gets to the target");
        assertFalse(crew.scaffolding.settled(target, "b0"));
        assertTrue(crew.scaffolding.tried(target, first), "the next is another one");
    }

    /** In the late clean-up every piece that came down made a tower to each of 150 others a new question, for ten bots (live tower, January 1). */
    @Test
    void inTheLateCleanUpOnlyWhatChangesNearATargetMakesItAnotherQuestion() {
        SimWorld w = ground();
        Cell near = new Cell(0, 72, 0), far = new Cell(-6, 72, 20), done = new Cell(-6, 65, 0);
        w.set(done, STONE);
        BuildJob job = new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(new LinkedHashMap<>(Map.of(done, STONE, far, STONE, near, STONE))), BuildOptions.defaults());
        BuildBoard board = job.crew().board;
        ScaffoldPlans plans = new ScaffoldPlans();
        plans.settledNear(board, Map.of(), 1);
        plans.settle(near, "b0");
        plans.settle(far, "b0");
        plans.settle(far, "b1");
        board.onChange(near.offset(2, 0, 0), BlockState.AIR, STONE);
        plans.settledNear(board, Map.of(SCAFFOLDING, 5), 2);
        assertFalse(plans.settled(near, "b0"));
        assertTrue(plans.settled(far, "b0"));
        assertEquals(2, plans.settledBy(far));
        plans.lacks(SCAFFOLDING, 3);
        plans.settledNear(board, Map.of(SCAFFOLDING, 5), 3);
        assertTrue(plans.settled(far, "b0"), "no more of it has come in");
        plans.settledNear(board, Map.of(SCAFFOLDING, 9), 4);
        assertFalse(plans.settled(far, "b0"), "and now it has");
        plans.settle(far, "b0");
        plans.settledNear(board, Map.of(), 20_000);
        assertFalse(plans.settled(far, "b0"), "now and then all is asked again");
    }
}
