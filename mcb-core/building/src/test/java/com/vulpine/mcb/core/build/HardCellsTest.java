package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Cells whose way in is not a stand beside them: a face nobody has put there, a floor no walk leads to. */
class HardCellsTest {
    private static final String STONE = ScaffoldingTest.STONE;
    private static final String SCAFFOLDING = ScaffoldingTest.SCAFFOLDING;
    private static final String EAST = "minecraft:hopper[enabled=true,facing=east]", WEST = "minecraft:hopper[enabled=true,facing=west]";

    private static void done(SimBuild b, SimWorld w, Map<Cell, String> template) {
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        template.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        assertEquals(List.of(), ScaffoldingTest.standing(w), "nothing temporary is left");
    }

    /** Each hopper is clicked on the side of the other, so the first goes in against a temporary block. */
    @Test
    void twoHoppersThatFaceEachOtherGoInAgainstATemporaryBlock() {
        Map<Cell, String> cells = hoppers();
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of(STONE, 4, "minecraft:hopper", 2, SCAFFOLDING, 10), BuildOptions.defaults());
        b.run(3000);
        done(b, w, cells);
    }

    /** The rim of the mansion's fountain: upside-down stairs whose only neighbour is a lower slab, which has no upper half to click. */
    @Test
    void upsideDownStairsBesideALowerSlabGoInAgainstATemporaryBlock() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(0, 65, 0), STONE);
        cells.put(new Cell(0, 66, 0), STONE);
        cells.put(new Cell(0, 67, 0), "minecraft:stone_brick_slab[type=bottom,waterlogged=false]");
        cells.put(new Cell(1, 67, 0), "minecraft:stone_brick_stairs[facing=west,half=top,shape=straight,waterlogged=false]");
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of(STONE, 4, "minecraft:stone_brick_slab", 1, "minecraft:stone_brick_stairs", 1, SCAFFOLDING, 20), BuildOptions.defaults());
        b.run(3000);
        done(b, w, cells);
    }

    /** With no scaffolding a spare block does, and it is taken away again. */
    @Test
    void aSpareBlockIsTheTemporaryOneWhenThereIsNoScaffolding() {
        Map<Cell, String> cells = hoppers();
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of(STONE, 4, "minecraft:hopper", 2, "minecraft:dirt", 1), BuildOptions.defaults());
        b.run(3000);
        done(b, w, cells);
    }

    /**
     * The dirt goes where the other hopper comes later. A teammate that finds no stand for that hopper, while this body is
     * still fetching the dirt, says nothing of the plan: it was given up twice that way, and the build with it.
     */
    @Test
    void aTemporaryBlockIsNotGivenUpForTheBlockThatComesInItsPlace() {
        SimWorld w = ScaffoldingTest.ground();
        Map<Cell, String> cells = hoppers();
        BuildJob job = new BuildRig(w, new com.vulpine.mcb.core.sim.Simulation(w).hub()).job(BuildRig.template(cells), BuildOptions.defaults());
        Crew crew = job.crew();
        crew.add(BuildJobTest.body("b0", new Cell(-3, 65, 0), "minecraft:hopper", 1));
        crew.add(BuildJobTest.body("b1", new Cell(-4, 65, 0), "minecraft:dirt", 1));
        List<Cell> two = cells.entrySet().stream().filter(e -> e.getValue().contains("hopper")).map(Map.Entry::getKey).toList();
        ScaffoldPlans.Plan prop = new ScaffoldPlans.Plan("b1", two.get(0), List.of(two.get(1)), ScaffoldPlans.Kind.PROP, "minecraft:dirt");
        crew.scaffolding.add(prop);
        Scout.Search look = new Scout.Search(crew, new Egress(crew), "b0", new Cell(-3, 65, 0), 1, false, null, 1);
        BuildTask later = new BuildTask(BuildTask.Kind.PLACE, two.get(1), cells.get(two.get(1)), "minecraft:hopper", Map.of("minecraft:hopper", 1),
            null, false, 0, false, true, false, false);

        Scout.unreached(crew.work(1), look, List.of(later), Set.of());
        assertEquals(prop, crew.scaffolding.of("b1"));

        Scout.unreached(crew.work(1), look, List.of(ScaffoldPlans.task(crew, prop, two.get(1))), Set.of());
        org.junit.jupiter.api.Assertions.assertNull(crew.scaffolding.of("b1"), "nobody reaches the temporary block's own place");
    }

    /** The hopper went in the tick after its temporary block, and the body planned the next one before anybody looked: that block stood until the clean-up. */
    @Test
    void aTemporaryBlockComesOutAlsoWhenItsBodyIsAtTheNextOne() {
        SimWorld w = ScaffoldingTest.ground();
        Map<Cell, String> cells = hoppers();
        BuildJob job = new BuildRig(w, new com.vulpine.mcb.core.sim.Simulation(w).hub()).job(BuildRig.template(cells), BuildOptions.defaults());
        Crew crew = job.crew();
        List<Runnable> seen = new java.util.ArrayList<>(); // on a server the board hears of a change a tick later
        w.listen((c, was, now) -> seen.add(() -> crew.board.onChange(c, was, now)));
        crew.add(BuildJobTest.body("b1", new Cell(-4, 65, 0), "minecraft:dirt", 1));
        List<Cell> two = cells.entrySet().stream().filter(e -> e.getValue().contains("hopper")).map(Map.Entry::getKey).toList();
        crew.scaffolding.add(new ScaffoldPlans.Plan("b1", two.get(0), List.of(two.get(1)), ScaffoldPlans.Kind.PROP, "minecraft:dirt"));
        crew.board.expectScaffold(two.get(1), "minecraft:dirt", "b1", 1);
        w.set(two.get(1), "minecraft:dirt");
        w.set(two.get(0), cells.get(two.get(0)));
        crew.scaffolding.add(new ScaffoldPlans.Plan("b1", new Cell(9, 65, 9), List.of(new Cell(9, 65, 8)), ScaffoldPlans.Kind.PROP, "minecraft:dirt"));
        crew.scaffolding.tasks(crew, 1);
        seen.forEach(Runnable::run);
        assertTrue(crew.scaffolding.tasks(crew, 2).stream().anyMatch(t -> t.kind() == BuildTask.Kind.BREAK && t.cell().equals(two.get(1))));
    }

    /** Every side it can point to, into a chest and into a hopper, in a line, in a stack and two and two face to face. */
    @Test
    void hoppersPointWhereThePlanHasThem() {
        Map<Cell, String> cells = Hoppers.all();
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of("minecraft:hopper", 32, "minecraft:chest", 2, SCAFFOLDING, 20), BuildOptions.defaults());
        b.run(9000);
        done(b, w, cells);
    }

    /** With nothing to put there the job says what it is short of. */
    @Test
    void withoutATemporaryBlockTheJobAsksForOne() {
        SimBuild b = ScaffoldingTest.build(ScaffoldingTest.ground(), hoppers(), Map.of(STONE, 4, "minecraft:hopper", 2), BuildOptions.defaults());
        b.run(3000);
        assertEquals(JobStatus.FAILED, b.job.status());
        assertEquals(Map.of("minecraft:dirt", 1), b.job.snapshot().get("shortfall"), b.job.snapshot().toString());
    }

    /** One plank of the structure is short: the details go on, those that need a temporary block and the rest beside them. */
    @Test
    void whatTheStructureIsShortOfHoldsUpNoDetail() {
        Map<Cell, String> cells = hoppers();
        cells.put(new Cell(4, 65, -1), PLANKS);
        for (int x = -4; x <= -2; x++) cells.put(new Cell(x, 65, 3), "minecraft:lantern[hanging=false,waterlogged=false]");
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(0, 65, 2), Map.of(STONE, 4, "minecraft:hopper", 2, "minecraft:dirt", 1));
        b.add("b1", new Cell(-3, 65, 1), Map.of("minecraft:lantern", 3));
        b.start();
        b.run(3000);
        cells.remove(new Cell(4, 65, -1));
        Map<Cell, String> found = new LinkedHashMap<>();
        cells.keySet().forEach(c -> found.put(c, w.state(c)));
        assertEquals(cells, found, b.job.snapshot().toString());
    }

    private static Map<Cell, String> hoppers() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x <= 1; x++) for (int y = 65; y <= 66; y++) cells.put(new Cell(x, y, -1), STONE);
        cells.put(new Cell(0, 66, 0), EAST);
        cells.put(new Cell(1, 66, 0), WEST);
        return cells;
    }

    /**
     * The lantern stands in the middle of a platform nobody can walk up to: a tower beside it would rest on the
     * platform, and from outside nothing reaches so far in. The way is a column at the edge and a walk across.
     */
    @Test
    void aFloorNoWalkLeadsToGetsAColumnAtItsEdge() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) cells.put(new Cell(x, 70, z), STONE);
        for (int y = 65; y < 70; y++) cells.put(new Cell(0, y, 0), STONE);
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        cells.put(new Cell(0, 71, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-8, 65, 0), Map.of("minecraft:lantern", 1, SCAFFOLDING, 30));
        b.start();
        b.run(3000);
        done(b, w, cells);
    }

    /**
     * The chain under a gable that a live run answered no_spot for (GoldenRunSpotsTest: its only stands were on scaffolding
     * that had fallen): the job puts up scaffolding of its own, hangs the chain and takes the scaffolding down.
     */
    @Test
    void aChainUnderAGableIsHungFromTheJobsOwnScaffolding() {
        SimWorld w = ScaffoldingTest.ground();
        Map<Cell, String> template = new LinkedHashMap<>();
        for (var row : Golden.files().json("reach/house_details_t4856.json.gz").getAsJsonObject().getAsJsonArray("cells")) {
            var r = row.getAsJsonArray();
            Cell c = new Cell(r.get(0).getAsInt(), r.get(1).getAsInt(), r.get(2).getAsInt());
            String state = r.get(3).getAsString().startsWith(SCAFFOLDING) ? "minecraft:air" : r.get(3).getAsString();
            w.set(c, state);
            if (c.y() >= 64 && !state.equals("minecraft:air")) template.put(c, state); // the house as it stands
        }
        for (int x = -40; x <= 12; x++) for (int z = 44; z <= 80; z++) for (int y = 60; y < 64; y++) w.set(new Cell(x, y, z), STONE);
        template.put(new Cell(-6, 75, 63), "minecraft:iron_chain[axis=y,waterlogged=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(template), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-8, 69, 61), Map.of("minecraft:iron_chain", 1, SCAFFOLDING, 40));
        b.start();
        b.run(3000);
        done(b, w, template);
    }

    /** With no scaffolding for it the job says how much it is short of. */
    @Test
    void aJobBlockedForScaffoldingSaysHowMuch() {
        Map<Cell, String> pillar = new LinkedHashMap<>();
        for (int y = 65; y <= 72; y++) pillar.put(new Cell(0, y, 0), STONE);
        SimBuild b = ScaffoldingTest.build(ScaffoldingTest.ground(), pillar, Map.of(STONE, 8, SCAFFOLDING, 1), BuildOptions.defaults());
        b.run(3000);
        assertEquals(JobStatus.FAILED, b.job.status());
        @SuppressWarnings("unchecked")
        Map<String, Integer> shortfall = (Map<String, Integer>) b.job.snapshot().get("shortfall");
        assertEquals(java.util.Set.of(SCAFFOLDING), shortfall.keySet(), shortfall.toString());
    }

    /** A scaffold left where no stand is (its body came down another way) is taken down from a tower, which comes down by its own root. */
    @Test
    void aScaffoldNoStandReachesIsTakenDownFromATower() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y <= 76; y++) cells.put(new Cell(5, y, 0), STONE);
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        Cell top = new Cell(5, 77, 0);
        w.set(top, SCAFFOLDING + "[bottom=false,distance=0,waterlogged=false]");
        w.set(top.offset(0, 1, 0), SCAFFOLDING + "[bottom=false,distance=0,waterlogged=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(0, 65, 0), Map.of(SCAFFOLDING, 30));
        b.add("b1", new Cell(0, 65, 3), Map.of(SCAFFOLDING, 5));
        b.job.adoptScaffolds(List.of(top, top.offset(0, 1, 0)));
        b.start();
        b.run(3000);
        done(b, w, cells);
    }


    private static final String PLANKS = "minecraft:oak_planks";

    private static Map<Cell, String> cube(String block) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = -1; x <= 1; x++) for (int y = 65; y <= 67; y++) for (int z = -1; z <= 1; z++) cells.put(new Cell(x, y, z), block);
        return cells;
    }

    /** Its neighbours were built first: one is taken out, the cell goes in through the gap, and the same block closes it. */
    @Test
    void aCellEnclosedOnEverySideIsBuiltThroughABlockTakenOutForIt() {
        Map<Cell, String> cells = cube(PLANKS);
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        w.set(new Cell(0, 66, 0), "minecraft:air");
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of(PLANKS, 1), BuildOptions.defaults());
        b.run(3000);
        done(b, w, cells);
        assertEquals(0, b.sim.bodies().iterator().next().inventory().count(PLANKS));
    }

    /** Up a wall it is worked from a tower, which is put up before the block comes out. */
    @Test
    void anEnclosedCellUpAWallIsBuiltFromATower() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        cube(PLANKS).forEach((c, s) -> cells.put(c.offset(0, 9, 0), s));
        for (int y = 65; y < 74; y++) cells.put(new Cell(0, y, 0), STONE);
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        w.set(new Cell(0, 75, 0), "minecraft:air");
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of(PLANKS, 1, SCAFFOLDING, 40), BuildOptions.defaults());
        b.run(6000);
        done(b, w, cells);
    }

    /** The planks are gone by the time the block is out: the opening ends, and the block is to go back like any other. */
    @Test
    void anOpeningNothingCanGoThroughEnds() {
        Map<Cell, String> cells = cube(PLANKS);
        SimWorld w = ScaffoldingTest.ground();
        Cell core = new Cell(0, 66, 0);
        cells.forEach(w::set);
        w.set(core, "minecraft:air");
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of(PLANKS, 1), BuildOptions.defaults());
        b.run(j -> cells.keySet().stream().anyMatch(c -> !c.equals(core) && "minecraft:air".equals(w.state(c))), 3000);
        SimBody body = b.sim.bodies().iterator().next();
        assertEquals(2, body.inventory().count(PLANKS), "its own and the one taken out");
        body.items().remove(PLANKS, 2);
        b.run(3000);
        assertEquals(JobStatus.FAILED, b.job.status(), b.job.snapshot().toString());
        assertEquals(Map.of(PLANKS, 2), b.job.crew().whole().remaining(), "the block is to go back as well");
    }

    /** Nothing is taken out that would not be put back: these break into something else. */
    @Test
    void aBlockThatDropsSomethingElseIsNotTakenOut() {
        Map<Cell, String> cells = cube("minecraft:stone");
        SimWorld w = ScaffoldingTest.ground();
        Cell core = new Cell(0, 66, 0);
        cells.forEach(w::set);
        w.set(core, "minecraft:air");
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of("minecraft:stone", 1), BuildOptions.defaults());
        b.run(3000);
        assertEquals(JobStatus.FAILED, b.job.status());
        assertEquals("blocked", b.job.snapshot().get("stop"));
        cells.forEach((c, state) -> { if (!c.equals(core)) assertEquals(state, w.state(c), c.text()); });
    }

    /** With one of them to spare it is. */
    @Test
    void aSpareBlockIsPutBackForOneThatDropsSomethingElse() {
        Map<Cell, String> cells = cube("minecraft:stone");
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        w.set(new Cell(0, 66, 0), "minecraft:air");
        // the simulator refuses stone broken by hand, as the game's BreakTask does: the cell is taken out with a pickaxe
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of("minecraft:stone", 2, "minecraft:iron_pickaxe", 1), BuildOptions.defaults());
        b.run(3000);
        done(b, w, cells);
    }

    private static final String COBBLE = "minecraft:cobblestone", PICKAXE = "minecraft:iron_pickaxe";

    /** Somebody else's block up a wall is taken out from a tower, as the right one is put in from one. */
    @Test
    void aWrongBlockUpAWallIsTakenOutFromATower() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y <= 76; y++) cells.put(new Cell(0, y, 0), PLANKS);
        swapped(cells, new Cell(0, 75, 0), Map.of(PLANKS, 2, SCAFFOLDING, 40, PICKAXE, 1));
    }

    /** One the crew has since built round is reached through a block taken out for it, whether a block or air belongs there. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {PLANKS, "minecraft:air"})
    void aWrongBlockEnclosedOnEverySideIsTakenOutThroughAnother(String belongs) {
        Map<Cell, String> cells = cube(PLANKS);
        Cell core = new Cell(0, 66, 0);
        cells.put(core, belongs);
        swapped(cells, core, Map.of(PLANKS, 2, PICKAXE, 1));
    }

    /** A house that is put right again may have had it from the start: site prep leaves it to the build. */
    @Test
    void aWrongBlockEnclosedFromTheStartDoesNotBlockTheSite() {
        Map<Cell, String> cells = cube(PLANKS);
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        w.set(new Cell(0, 66, 0), COBBLE);
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of(PLANKS, 1, PICKAXE, 1), BuildOptions.defaults());
        b.run(3000);
        done(b, w, cells);
    }

    /** Built but for one block at a distance; {@code wrong} turns into cobblestone when the ground is done, and is put right. */
    private static void swapped(Map<Cell, String> cells, Cell wrong, Map<String, Integer> items) {
        SimWorld w = ScaffoldingTest.ground();
        cells.forEach(w::set);
        cells.put(new Cell(8, 65, 0), PLANKS);
        SimBuild b = ScaffoldingTest.build(w, cells, items, BuildOptions.defaults());
        b.run(j -> j.crew().phase() == Phase.STRUCTURE, 1000);
        w.set(wrong, COBBLE);
        b.run(6000);
        done(b, w, cells);
    }

    /** A tower planned on what a walk had put up to climb by is given up when that has come down: its scaffolding would fall and be lost. */
    @Test
    void aTowerWithNothingUnderItAnyMoreIsGivenUp() {
        SimWorld w = ScaffoldingTest.ground();
        Map<Cell, String> cells = Map.of(new Cell(0, 72, 0), PLANKS);
        BuildJob job = new BuildRig(w, new com.vulpine.mcb.core.sim.Simulation(w).hub()).job(BuildRig.template(cells), BuildOptions.defaults());
        Crew crew = job.crew();
        crew.add(BuildJobTest.body("b0", new Cell(-3, 65, 0), SCAFFOLDING, 20));
        Cell foot = new Cell(1, 67, 0);
        w.set(foot, SCAFFOLDING + "[bottom=false,distance=0,waterlogged=false]");
        List<Cell> tower = List.of(foot.offset(0, 1, 0), foot.offset(0, 2, 0));
        for (boolean standing : new boolean[] {true, false}) {
            for (int y = 65; y <= 67; y++) w.set(new Cell(1, y, 0), standing ? SCAFFOLDING + "[bottom=false,distance=0,waterlogged=false]" : "minecraft:air");
            crew.scaffolding.add(ScaffoldPlans.Plan.reach("b0", new Cell(0, 72, 0), tower));
            assertEquals(standing ? 1 : 0, crew.scaffolding.tasks(crew, 1).size(), "standing: " + standing);
        }
        org.junit.jupiter.api.Assertions.assertNull(crew.scaffolding.of("b0"));
    }

    /** The only stand for the last block is under a teammate that has nothing to do and nothing to place: it makes room, near or far. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {-2, -60})
    void aBodyWithNothingToDoLeavesTheOnlyStandToTheOneThatHasTheBlock(int from) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 1; x <= 6; x++) cells.put(new Cell(x, 64 + x, 0), STONE);
        cells.put(new Cell(6, 77, 0), STONE);
        SimWorld w = ScaffoldingTest.ground();
        w.fill(com.vulpine.mcb.core.world.Box.of(new Cell(-90, 64, -90), new Cell(-13, 64, 90)), STONE);
        cells.forEach(w::set);
        cells.put(new Cell(6, 76, 0), PLANKS); // in reach from the top step alone
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(6, 71, 0), Map.of());
        b.add("b1", new Cell(from, 65, 0), Map.of(PLANKS, 1));
        b.start();
        b.run(2000);
        done(b, w, cells);
    }

    /** What a body puts up on a walk of its own is the job's too: it comes down again, and is no block of somebody else's. */
    @Test
    void theFootholdsOfAWalkAreScaffoldsOfTheJob() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(6, 65, 0), STONE);
        SimWorld w = ScaffoldingTest.ground();
        SimBuild b = ScaffoldingTest.build(w, cells, Map.of(STONE, 1, SCAFFOLDING, 1), BuildOptions.defaults());
        b.run(job -> job.workers().get("b0").walking(), 3000);
        Cell far = new Cell(6, 65, 6);
        Cell near = b.sim.bodies().iterator().next().pose().cell().offset(0, 0, 1);
        w.set(near, SCAFFOLDING + "[bottom=false,distance=0,waterlogged=false]");
        w.set(far, SCAFFOLDING + "[bottom=false,distance=0,waterlogged=false]");
        assertEquals(Set.of(near), b.job.board().scaffolds().keySet());
        assertEquals(Set.of(far), b.job.board().foreign().keySet());
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status());
        assertEquals(List.of(far.text()), ScaffoldingTest.standing(w));
    }
}
