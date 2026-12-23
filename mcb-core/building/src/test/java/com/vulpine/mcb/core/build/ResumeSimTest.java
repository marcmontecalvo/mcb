package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.vulpine.mcb.core.build.rules.CellData;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.ReachRules;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The server goes down while a build is under way: a new job with new bodies goes on from what the old one saved. */
class ResumeSimTest {
    private static final String STONE = "minecraft:stone", DIRT = "minecraft:dirt", SCAFFOLDING = "minecraft:scaffolding";
    private static final String PLANKS = "minecraft:oak_planks", SAND = "minecraft:sand", GLASS = "minecraft:glass", COAL = "minecraft:coal";
    private static final Cell CHEST = new Cell(-4, 65, -4);
    private static final Box GROUND = Box.of(new Cell(-14, 60, -14), new Cell(20, 64, 20));

    private final SimWorld world = new SimWorld();
    private int restarts;

    ResumeSimTest() {
        world.fill(GROUND, STONE);
    }

    /** What a file gives back: every number a double. */
    private static Map<String, Object> throughAFile(Map<String, Object> progress) {
        Gson gson = new Gson();
        return gson.fromJson(gson.toJson(progress), new TypeToken<Map<String, Object>>() { }.getType());
    }

    private SimBuild start(Template t, List<Cell> chests, int bodies) {
        SimBuild b = new SimBuild(world, t, BuildOptions.defaults(), chests);
        for (int i = 0; i < bodies; i++) b.add("b" + i, new Cell(-6 + i, 65, -2), Map.of());
        return b.start();
    }

    /** Nothing of the old server is left but the world, what the bodies carry and where they stood, and the saved progress. */
    private SimBuild restart(SimBuild old, Template t, List<Cell> chests) {
        Map<String, Object> progress = throughAFile(old.job.saved().orElseThrow().progress());
        restarts++;
        world.removeListener(old.changes);
        SimBuild b = new SimBuild(world, t, BuildOptions.defaults(), chests);
        b.job.goOn(progress);
        int n = 0;
        for (SimBody was : old.sim.bodies()) {
            SimBody now = b.add("r" + restarts + "-" + n++, footing(b, was.feet()), Map.of());
            was.inventory().counts().forEach((item, count) -> now.items().add(item, count));
        }
        return b.start();
    }

    /** Where a body in the air or on an edge comes to stand. */
    private Cell footing(SimBuild b, Cell at) {
        for (int r = 0; r < 6; r++) {
            for (int dy = 0; dy > -12; dy--) {
                for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                    Cell c = at.offset(dx, dy, dz);
                    if (ReachRules.measured().standable(world, c) && b.sim.occupant(c).isEmpty() && b.sim.occupant(c.offset(0, 1, 0)).isEmpty()) return c;
                }
            }
        }
        throw new AssertionError("nowhere to stand near " + at);
    }

    private void built(SimBuild b, Template t) {
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        t.cells().forEach((c, s) -> assertEquals(States.parse(s).name(), States.parse(world.state(c)).name(), c.text()));
        for (Cell c : GROUND.grow(12)) {
            String state = world.state(c);
            if (state != null) assertFalse(States.isScaffolding(state), "left standing at " + c.text());
        }
        assertEquals(List.of(), b.job.snapshot().get("leftover"));
    }

    private void groundIsWhole() {
        for (Cell c : GROUND) assertFalse(world.state(c).equals("minecraft:air"), "a hole at " + c.text());
    }

    // ---- the whole build, cut short anywhere ----

    /** A hut with a tall corner, so towers go up. */
    private static Template tower() {
        Map<Cell, String> cells = new LinkedHashMap<>(BuildSimTest.hut());
        for (int y = 68; y <= 72; y++) for (int x = 5; x <= 6; x++) for (int z = 5; z <= 6; z++) cells.put(new Cell(x, y, z), PLANKS);
        return BuildRig.template(cells);
    }

    private void stockTower() {
        world.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 128, "minecraft:oak_log", 16, "minecraft:lantern", 2, SCAFFOLDING, 128));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 60, 150, 250, 350, 450, 600, 750})
    void aBuildCutShortAnywhereIsFinishedAndTidy(int at) {
        stockTower();
        SimBuild b = start(tower(), List.of(CHEST), 1);
        b.run(at);
        if (b.job.status() == JobStatus.DONE) return;
        b = restart(b, tower(), List.of(CHEST));
        b.run(4000);
        built(b, tower());
        groundIsWhole();
    }

    @Test
    void aBuildCutShortAgainAndAgainWithACrewIsFinishedAndTidy() {
        stockTower();
        SimBuild b = start(tower(), List.of(CHEST), 2);
        long elapsed = 0;
        while (b.run(110).ticks() >= 110 && !b.job.status().terminal() && restarts < 40) {
            long now = (Long) b.job.snapshot().get("elapsed_ticks");
            assertTrue(now > elapsed, "its clock goes on: " + now + " after " + elapsed);
            elapsed = now;
            b = restart(b, tower(), List.of(CHEST));
        }
        assertTrue(restarts >= 3, "restarts: " + restarts);
        built(b, tower());
        groundIsWhole();
    }

    // ---- what the world does not show ----

    private SimBuild halfWay(Template t, java.util.function.Predicate<SimBuild> there) {
        SimBuild b = start(t, List.of(CHEST), 1);
        b.run(job -> there.test(b), 4000);
        assertTrue(there.test(b) && !b.job.status().terminal(), String.valueOf(b.job.snapshot()));
        return b;
    }

    @Test
    void aTowerStandingWhenItStopsIsStillTheJobsToTakeDown() {
        stockTower();
        SimBuild old = halfWay(tower(), b -> b.job.board().scaffolds().size() >= 3);
        Map<Cell, ScaffoldMark> stood = Map.copyOf(old.job.board().scaffolds());
        SimBuild b = restart(old, tower(), List.of(CHEST));
        assertEquals(stood.keySet(), b.job.board().scaffolds().keySet());
        for (Cell c : stood.keySet()) assertTrue(b.job.owns(c));
    }

    @Test
    void aSavedTowerBlockSomebodyReplacedSinceIsNotTheJobs() {
        stockTower();
        SimBuild old = halfWay(tower(), b -> b.job.board().scaffolds().size() >= 3);
        List<Cell> stood = List.copyOf(old.job.board().scaffolds().keySet());
        Map<String, Object> progress = throughAFile(old.job.saved().orElseThrow().progress());
        world.removeListener(old.changes);
        world.set(stood.getLast(), "minecraft:gold_block");
        SimBuild b = new SimBuild(world, tower(), BuildOptions.defaults(), List.of(CHEST));
        b.job.goOn(progress);
        assertFalse(b.job.board().scaffolds().containsKey(stood.getLast()));
    }

    @Test
    void aTowerNobodySeesYetIsTheJobsUntilItIsSeenGone() {
        Cell far = new Cell(9, 65, 0), gone = new Cell(9, 65, 1);
        world.set(far, SCAFFOLDING);
        Map<Cell, String> seen = new HashMap<>();
        BuildBoard board = new BuildBoard(tower(), com.vulpine.mcb.core.build.testing.Facts.vanilla(),
            c -> c.x() < 8 || seen.containsKey(c) ? world.state(c) : null, BuildBoard.watchBox(tower(), 6));
        board.restoreScaffold(far, SCAFFOLDING, "build");
        board.restoreScaffold(gone, SCAFFOLDING, "build");
        assertEquals(java.util.Set.of(far, gone), board.scaffolds().keySet());
        board.lookForRestored();
        assertEquals(2, board.scaffolds().size());
        seen.put(far, "");
        seen.put(gone, "");
        long version = board.version();
        board.lookForRestored();
        assertEquals(java.util.Set.of(far), board.scaffolds().keySet());
        assertTrue(board.version() > version);
    }

    @Test
    void groundAWalkDugOutIsStillFilledIn() {
        stockTower();
        SimBuild old = halfWay(tower(), b -> b.sim.tick() > 60);
        Cell hole = new Cell(-3, 64, 3);
        old.job.crew().restores.restore(Map.of(hole, STONE));
        world.set(hole, "minecraft:air");
        old.sim.bodies().getFirst().items().add(STONE, 1); // what it dug out
        SimBuild b = restart(old, tower(), List.of(CHEST));
        b.run(4000);
        built(b, tower());
        groundIsWhole();
    }

    @Test
    void blocksTheJobLaidAreStillItsOwnToTakeOut() {
        stockTower();
        SimBuild old = halfWay(tower(), b -> b.job.board().progress().correct() > 12);
        List<Cell> laid = tower().cells().keySet().stream().filter(old.job.board()::placedByJob).toList();
        assertTrue(laid.size() > 10);
        SimBuild b = restart(old, tower(), List.of(CHEST));
        assertEquals(laid, tower().cells().keySet().stream().filter(b.job.board()::placedByJob).toList());
    }

    /** A hopper drained the chest that was filled: it was filled once, and that is what the build asks. */
    @Test
    void aChestFilledOnceIsNotFilledAgain() {
        Cell first = new Cell(2, 65, 2), second = new Cell(6, 65, 2);
        String box = "minecraft:chest[facing=north,type=single,waterlogged=false]";
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(first, box);
        cells.put(second, box);
        Template t = BuildRig.template(cells, Map.of(first, new CellData(List.of(new SlotItem(0, DIRT, 9)), null, null),
            second, new CellData(List.of(new SlotItem(0, DIRT, 7), new SlotItem(5, COAL, 3)), null, null)));
        world.putContainer(CHEST, "minecraft:chest", Map.of("minecraft:chest", 2, DIRT, 16, COAL, 3));
        SimBuild old = halfWay(t, b -> b.job.board().contents().done(first) || b.job.board().contents().done(second));
        Cell full = old.job.board().contents().done(first) ? first : second;
        world.container(full).orElseThrow().contents().forEach((item, n) -> world.container(full).orElseThrow().remove(item, n));
        // as after a restart: the chest reads empty, and nothing says it changed
        SimBuild b = restart(old, t, List.of(CHEST));
        assertTrue(b.job.board().contents().done(full));
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), world.inside(full));
    }

    @Test
    void glassInTheFurnaceIsCollectedAndNotSmeltedAgain() {
        Cell furnace = new Cell(-7, 65, 3);
        world.set(furnace, "minecraft:furnace");
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 24; x++) cells.put(new Cell(x - 6, 65, 7), PLANKS);
        for (int x = 0; x < 8; x++) cells.put(new Cell(x - 6, 66, 7), GLASS);
        Template t = BuildRig.template(cells);
        world.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 60, SAND, 8, COAL, 4));
        SimBuild old = new SimBuild(world, t, BuildOptions.defaults(), List.of(CHEST));
        old.rig.ledger.furnaces().note(furnace);
        old.add("a", new Cell(-6, 65, 4), Map.of());
        old.start();
        old.run(j -> old.rig.ledger.furnaces().batches().stream().anyMatch(f -> f.cooking()), 2000);
        int cooking = old.rig.ledger.furnaces().batches().getFirst().count;
        long left = old.rig.ledger.furnaces().batches().getFirst().readyTick - old.sim.tick();

        SimBuild b = restart(old, t, List.of(CHEST));
        b.run(1);
        var batch = b.rig.ledger.furnaces().batches().getFirst();
        assertEquals(cooking, batch.count);
        assertEquals(left, batch.readyTick - 1, 2);
        b.run(5000);
        built(b, t);
    }

    /** The check for what is in the way runs again after a restart: a furnace the crew put up is no reason to stop. */
    @Test
    void theCrewsOwnFurnaceBesideTheHouseDoesNotStopTheBuildThatGoesOn() {
        stockTower();
        Cell furnace = new Cell(Box.around(tower().cells().keySet()).max().x() + 1, 65, 3);
        SimBuild old = start(tower(), List.of(CHEST), 1);
        old.run(1);
        world.set(furnace, "minecraft:furnace");
        old.rig.ledger.furnaces().note(furnace);
        Map<String, Object> progress = new HashMap<>(old.job.saved().orElseThrow().progress());
        progress.put("site_ready", false); // the server went down while the ground was prepared
        world.removeListener(old.changes);
        SimBuild b = new SimBuild(world, tower(), BuildOptions.defaults(), List.of(CHEST));
        b.job.goOn(throughAFile(progress));
        b.add("again", new Cell(-6, 65, -2), Map.of());
        b.start();
        b.run(5);
        assertEquals(Map.of(), b.job.siteBlocked(), String.valueOf(b.job.snapshot()));
        assertFalse(b.job.status().terminal(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:furnace", States.parse(world.state(furnace)).name());
    }

    @Test
    void theRecordIsSmallAndPlain() {
        stockTower();
        SimBuild b = halfWay(tower(), s -> s.job.board().scaffolds().size() >= 3);
        var saved = b.job.saved().orElseThrow();
        assertEquals(Box.around(tower().cells().keySet()), saved.site());
        assertEquals(saved.progress().keySet(), throughAFile(saved.progress()).keySet());
        assertTrue(new Gson().toJson(saved.progress()).length() < 4000);
    }

    @Test
    void aBrokenRecordIsRefusedByName() {
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("version", 2), Map.of("version", 1, "holes", 3),
                Map.of("version", 1, "laid", "not base64 *"))) {
            SimBuild b = new SimBuild(new SimWorld().fill(GROUND, STONE), tower(), BuildOptions.defaults(), List.of());
            String why = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> b.job.goOn(wrong)).getMessage();
            assertTrue(why.startsWith("bad_saved: "), why);
        }
    }

    // ---- fires and plants ----

    /** Both fires stand on stone and go out by themselves: the one that was lit before the restart is not lit again after it. */
    @Test
    void aFireThatWasLitAndWentOutIsNotLitAgain() {
        List<Cell> fires = List.of(new Cell(0, 66, 0), new Cell(4, 66, 0));
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (Cell c : fires) {
            cells.put(c.offset(0, -1, 0), STONE);
            cells.put(c, "minecraft:fire[age=0]");
        }
        world.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 2, "minecraft:flint_and_steel", 1));
        Map<Cell, Integer> lit = new HashMap<>();
        world.listen((c, before, after) -> {
            if (after.startsWith("minecraft:fire")) lit.merge(c, 1, Integer::sum);
        });
        SimBuild b = start(BuildRig.template(cells), List.of(CHEST), 1);
        for (int left = fires.size(); left > 0; left--) {
            b.run(job -> fires.stream().anyMatch(c -> world.state(c).startsWith("minecraft:fire")) || job.status().terminal(), 4000);
            for (Cell c : fires) if (world.state(c).startsWith("minecraft:fire")) world.set(c, "minecraft:air");
            b.run(3);
            b = restart(b, BuildRig.template(cells), List.of(CHEST));
        }
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(Map.of(fires.get(0), 1, fires.get(1), 1), lit);
    }

    /** A sapling with stone over it: once forty bone meal did nothing, a resumed job spends no more on it. */
    @Test
    void aPlantThatNothingHelpedGetsNoMoreBoneMeal() {
        String meal = "minecraft:bone_meal";
        Map<Cell, String> cells = new LinkedHashMap<>(Map.of(new Cell(0, 65, 0), "minecraft:oak_sapling[grown=true]", new Cell(0, 67, 0), STONE,
            new Cell(1, 65, 0), STONE, new Cell(1, 66, 0), STONE, new Cell(1, 67, 0), STONE));
        world.set(new Cell(0, 64, 0), DIRT);
        world.putContainer(CHEST, "minecraft:chest", Map.of(STONE, 4, "minecraft:oak_sapling", 1, meal, 128));
        Template t = BuildRig.template(cells);
        SimBuild b = start(t, List.of(CHEST), 1);
        SimBuild first = b;
        b.run(job -> CellLists.list(first.job.saved().orElseThrow().progress().get("barren"), "barren").size() > 0, 8000);
        int held = all(b, meal);
        b = restart(b, t, List.of(CHEST));
        b.run(8000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("barren", ((Map<?, ?>) ((List<?>) b.job.snapshot().get("not_tended")).getFirst()).get("reason"));
        assertEquals(held, all(b, meal));
    }

    private int all(SimBuild b, String item) {
        return world.container(CHEST).orElseThrow().count(item) + b.sim.bodies().stream().mapToInt(x -> x.inventory().counts().getOrDefault(item, 0)).sum();
    }
}
