package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** High up, the boxes come along: a body sets them down on the floor it builds on, and in the end they are beside the site again. */
class HaulSimTest {
    private static final String STONE = ScaffoldingTest.STONE, BRICKS = "minecraft:bricks", BOX = "minecraft:shulker_box";
    private static final int GROUND = 64, FLOOR = 84, LONG = 70, DEEP = 9;

    private final SimWorld w = new SimWorld();
    private final Map<Cell, String> cells = new LinkedHashMap<>();

    /** A floor high over the ground, with steps up to it; on it walls that ask for several bags, of a body with its bag half full of tools. */
    private SimBuild build() {
        for (int x = -30; x <= LONG + 45; x++) for (int z = -20; z <= DEEP + 20; z++) w.set(new Cell(x, GROUND, z), STONE);
        for (int x = 0; x < LONG; x++) for (int z = 0; z < DEEP; z++) cells.put(new Cell(x, FLOOR, z), STONE);
        for (int i = 0; i < FLOOR - GROUND; i++) for (int z = 3; z <= 5; z++) cells.put(new Cell(LONG + FLOOR - GROUND - 1 - i, GROUND + 1 + i, z), STONE);
        for (int x : new int[] {0, LONG - 1}) for (int z : new int[] {0, DEEP - 1}) cells.put(new Cell(x, GROUND + 1, z), STONE);
        cells.forEach(w::set);
        for (int y = 1; y <= 4; y++) for (int x = 0; x < LONG; x++) for (int z : new int[] {0, 1, 7, 8}) cells.put(new Cell(x, FLOOR + y, z), BRICKS);
        Cell[] boxes = {new Cell(LONG + 24, GROUND + 1, 4), new Cell(LONG + 24, GROUND + 1, 7), new Cell(LONG + 24, GROUND + 1, 10)};
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(boxes));
        for (Cell c : boxes) {
            Map<String, Integer> in = c.equals(boxes[2]) ? Map.of(ScaffoldPlans.ITEM, 640, "minecraft:cooked_beef", 64) : Map.of(BRICKS, 27 * 64);
            w.putContainer(c, BOX, in);
            b.rig.ledger.observe(c, in, 0, "a");
        }
        return b;
    }

    /** A handful of a rare block, or a bite to eat, costs the whole way down as a bag of bricks does (live tower, December 30: 10 of 11 trips). */
    @Test
    void whatThereIsLittleOfAndTheFoodGoUpToo() {
        String gold = "minecraft:gold_block", lapis = "minecraft:lapis_block", diorite = "minecraft:diorite", beef = "minecraft:cooked_beef";
        build();
        Map<Cell, String> all = new LinkedHashMap<>(cells);
        all.replaceAll((c, state) -> !state.equals(BRICKS) ? state : List.of(gold, lapis, diorite).get(c.x() % 3));
        Cell rare = new Cell(LONG + 24, GROUND + 1, 13), other = rare.offset(0, 0, 3), food = rare.offset(0, 0, 6);
        SimBuild b = new SimBuild(w, BuildRig.template(all), BuildOptions.defaults(), List.of(rare, other, food));
        Map<Cell, Map<String, Integer>> in = Map.of(rare, Map.of(gold, 3, lapis, 3), other, Map.of("minecraft:dirt", 1728),
            food, Map.of(diorite, 3, beef, 64));
        in.forEach((c, items) -> {
            w.putContainer(c, BOX, items);
            b.rig.ledger.observe(c, items, 0, "a");
        });
        b.add("a", new Cell(LONG + 26, GROUND + 1, 4), Map.of("minecraft:iron_pickaxe", 1));
        b.start().run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        assertEquals(java.util.Set.of(rare, food), java.util.Set.copyOf(b.job.crew().haul.choose(b.sim.body("a"), b.sim.tick())));
    }

    /** With a dozen blocks to go the tower's boxes were on their way down, and after each start of the server they went up again (live, January 1). */
    @ParameterizedTest
    @ValueSource(ints = {60, 12})
    void forTheLastFewBlocksNoBoxGoesUp(int left) {
        build();
        int[] open = {left};
        cells.forEach((c, state) -> { if (state.equals(BRICKS) && open[0]-- <= 0) w.set(c, state); });
        Cell box = new Cell(LONG + 24, GROUND + 1, 4);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.rig.ledger.observe(box, Map.of(BRICKS, 27 * 64), 0, "a");
        b.add("a", new Cell(LONG + 26, GROUND + 1, 4), Map.of("minecraft:iron_pickaxe", 1));
        b.start().run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        assertEquals(left == 60, b.job.crew().haul.up(b.sim.tick()));
    }

    /** After each restart two bots climbed 200 blocks down the tower to smelt something, and one fell on the way (live tower, December 30). */
    @Test
    void nobodyGoesDownATowerToSmelt() {
        String smooth = "minecraft:smooth_stone";
        build();
        Map<Cell, String> all = new LinkedHashMap<>();
        cells.forEach((c, state) -> { if (!state.equals(BRICKS)) all.put(c, state); });
        for (int x = 0; x < 20; x++) all.put(new Cell(x, FLOOR + 1, 4), smooth);
        Cell box = new Cell(LONG + 24, GROUND + 1, 13);
        SimBuild b = new SimBuild(w, BuildRig.template(all), BuildOptions.defaults(), List.of(box));
        Map<String, Integer> in = Map.of(STONE, 64, "minecraft:coal", 8, "minecraft:furnace", 1);
        w.putContainer(box, BOX, in);
        b.rig.ledger.observe(box, in, 0, "a");
        SimBody up = b.add("up", new Cell(30, FLOOR + 1, 5), Map.of("minecraft:iron_pickaxe", 1, "minecraft:dirt", 128));
        b.start();
        b.job.crew().supplies.placed(new Cell(5, FLOOR + 1, 0));
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        assertTrue(up.feet().y() > FLOOR);
        assertTrue(b.job.crew().smelting.next(up, b.sim.tick()).isEmpty());
    }

    /** Bots went 130 blocks down for two planks out of 231, floor after floor (live tower, December 30). */
    @Test
    void whoGoesFarDownForTwoPlanksBringsAStack() {
        Map<String, Integer> stored = Map.of("planks", 231, "log", 2, "stone", 900), unbuilt = Map.of("planks", 100, "log", 90, "stone", 900, "slab", 7);
        Map<String, Integer> want = Map.of("planks", 2, "log", 1, "stone", 40, "slab", 3);
        Map<String, Integer> near = Map.of("stone", 64);
        assertEquals(Map.of("planks", 64, "log", 2, "stone", 40, "slab", 3),
            Supplies.byTheStack(want, Map.of(), near, stored, unbuilt, i -> 64, all -> true), "of the stone there is enough up there");
        assertEquals(want, Supplies.byTheStack(want, Map.of(), near, stored, unbuilt, i -> 64, all -> all.equals(want)), "no room for more");
        assertEquals(100, Supplies.byTheStack(Map.of("planks", 66), Map.of("planks", 60), near, stored, unbuilt, i -> 64, all -> true).get("planks"), "no more than goes in");
    }

    /** What was missed on the floors below, many blocks here and there, is not where the work is (live tower, December 30: no box went up any more). */
    @Test
    void whatIsLeftBelowDoesNotKeepTheBoxesDown() {
        build();
        Map<Cell, String> all = new LinkedHashMap<>(cells);
        for (int x = 2; x < LONG - 2; x++) for (int z : new int[] {0, 2, 6, 8}) for (int y = 1; y <= 4; y++) all.put(new Cell(x, GROUND + y, z), "minecraft:gold_block");
        Cell box = new Cell(LONG + 24, GROUND + 1, 4);
        SimBuild b = new SimBuild(w, BuildRig.template(all), BuildOptions.defaults(), List.of(box));
        b.rig.ledger.observe(box, Map.of(BRICKS, 27 * 64), 0, "a");
        b.add("a", new Cell(LONG + 26, GROUND + 1, 4), Map.of("minecraft:iron_pickaxe", 1));
        b.start();
        Crew crew = b.job.crew();
        crew.supplies.placed(new Cell(5, FLOOR + 1, 0));
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        assertEquals(List.of(box), crew.haul.choose(b.sim.body("a"), b.sim.tick()), String.valueOf(b.job.snapshot()));
    }

    /** The stairs up to the floor that is built were in a box that was to be set down on that floor, and nobody got there (live tower, December 30). */
    @Test
    void aBoxIsSetDownWhereWhatIsInItIsWaitedFor() {
        String gold = "minecraft:gold_block";
        build();
        Cell step = new Cell(LONG + FLOOR - GROUND - 1 - 9, GROUND + 10, 4);
        assertTrue(cells.containsKey(step));
        cells.put(step, gold);
        w.set(step, "minecraft:air");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        var facts = com.vulpine.mcb.core.item.ItemFacts.vanilla();
        b.add("a", new Cell(LONG + 26, GROUND + 1, 4), Map.of(com.vulpine.mcb.core.item.BoxedItems.key(BOX, Map.of(gold, 3), facts), 1));
        b.add("b", new Cell(LONG + 26, GROUND + 1, 8), Map.of(com.vulpine.mcb.core.item.BoxedItems.key(BOX, Map.of(BRICKS, 64), facts), 1, BRICKS, 5));
        b.start().run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        Crew crew = b.job.crew();
        assertTrue(crew.haul.up(b.sim.tick()));
        assertTrue(crew.haul.here(b.sim.body("a"), b.sim.tick()), "nobody has any of it out of a box");
        assertTrue(!crew.haul.here(b.sim.body("b"), b.sim.tick()), "bricks go in up there");
    }

    /** The floor it was on was laid with slabs, half of them still missing: no spot within twelve blocks, tried again and again (live tower, December 30). */
    @Test
    void whereTheFloorHasNoSpotForTwelveBlocksItLooksFurtherOff() {
        String slab = "minecraft:birch_slab[type=bottom,waterlogged=false]";
        build();
        Map<Cell, String> all = new LinkedHashMap<>();
        cells.forEach((c, s) -> {
            if (!s.equals(BRICKS)) all.put(c, s);
        });
        for (int x = 0; x < 50; x++) for (int z = 0; z < DEEP; z++) all.put(new Cell(x, FLOOR + 1, z), slab);
        SimBuild b = new SimBuild(w, BuildRig.template(all), BuildOptions.defaults(), List.of());
        var facts = com.vulpine.mcb.core.item.ItemFacts.vanilla();
        b.add("a", new Cell(20, FLOOR + 1, 4), Map.of(com.vulpine.mcb.core.item.BoxedItems.key(BOX, Map.of(slab.substring(0, slab.indexOf('[')), 450), facts), 1));
        b.start().run(j -> heights().contains(FLOOR + 1), 1_500);
        assertTrue(heights().contains(FLOOR + 1), String.valueOf(b.job.snapshot()));
    }

    /** The whole floor was to be laid with slabs and lay half done, a finished block here and there (live tower, December 30). */
    @Test
    void onAFloorHalfLaidABoxStandsOnAFinishedBlock() {
        String slab = "minecraft:birch_slab[type=bottom,waterlogged=false]", tile = "minecraft:cyan_terracotta";
        build();
        Map<Cell, String> all = new LinkedHashMap<>();
        cells.forEach((c, s) -> {
            if (!s.equals(BRICKS)) all.put(c, s);
        });
        for (int x = 0; x < LONG; x++) for (int z = 0; z < DEEP; z++) all.put(new Cell(x, FLOOR + 1, z), x % 6 == 0 && z == 4 ? tile : slab);
        all.forEach((c, s) -> {
            if (s.equals(tile)) w.set(c, s);
        });
        SimBuild b = new SimBuild(w, BuildRig.template(all), BuildOptions.defaults(), List.of());
        var facts = com.vulpine.mcb.core.item.ItemFacts.vanilla();
        b.add("a", new Cell(20, FLOOR + 1, 4), Map.of(com.vulpine.mcb.core.item.BoxedItems.key(BOX, Map.of("minecraft:birch_slab", 640), facts), 1));
        b.start().run(j -> heights().contains(FLOOR + 2), 1_500);
        assertTrue(heights().contains(FLOOR + 2), String.valueOf(b.job.snapshot()));
    }

    /** On a ledge outside the wall a body tried for the spots inside, again and again, and never saw to it that it got in (live tower, December 30). */
    @Test
    void whoIsShutInGetsOutBeforeItSetsItsBoxDown() {
        build();
        Map<Cell, String> all = new LinkedHashMap<>();
        cells.forEach((c, s) -> {
            if (!s.equals(BRICKS)) all.put(c, s);
        });
        for (int y = 1; y <= 4; y++) for (int x = 0; x < LONG; x++) for (int z : new int[] {1, 7}) all.put(new Cell(x, FLOOR + y, z), STONE);
        all.forEach(w::set);
        for (int x = 0; x < LONG; x++) all.put(new Cell(x, FLOOR + 5, 4), BRICKS);
        SimBuild b = new SimBuild(w, BuildRig.template(all), BuildOptions.defaults(), List.of());
        var facts = com.vulpine.mcb.core.item.ItemFacts.vanilla();
        b.add("a", new Cell(20, FLOOR + 1, 0), Map.of(com.vulpine.mcb.core.item.BoxedItems.key(BOX, Map.of(BRICKS, 128), facts), 1, "minecraft:iron_pickaxe", 1, ScaffoldPlans.ITEM, 64));
        b.start().run(j -> b.sim.body("a").feet().z() > 1 && b.sim.body("a").feet().z() < 7, 3_000);
        int z = b.sim.body("a").feet().z();
        assertTrue(z > 1 && z < 7, "still outside at " + b.sim.body("a").feet() + b.job.snapshot());
    }

    private TreeSet<Integer> heights() {
        TreeSet<Integer> out = new TreeSet<>();
        for (int x = -30; x <= LONG + 45; x++) for (int z = -20; z <= DEEP + 20; z++) for (int y = GROUND; y <= FLOOR + 6; y++) {
            String s = w.state(new Cell(x, y, z));
            if (s != null && BlockState.name(s).equals(BOX)) out.add(y);
        }
        return out;
    }

    @Test
    void theBoxesGoUpWithTheWorkAndComeDownInTheEnd() {
        SimBuild b = build();
        for (int i = 0; i < 1; i++) b.add("b" + i, new Cell(LONG + 26, GROUND + 1, 4 + 2 * i), Map.of("minecraft:iron_pickaxe", 22));
        b.start().run(j -> !heights().tailSet(FLOOR).isEmpty(), 4_000);
        assertEquals(FLOOR + 1, heights().last(), "a box stands on the floor " + b.sim.body("b0").inventory().stacks() + b.job.snapshot());
        b.run(40_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, s) -> assertEquals(BlockState.canonical(s), w.state(c), c.text()));
        assertTrue(heights().tailSet(GROUND + 5).isEmpty(), "none is left up there: " + heights());
        assertEquals(Map.of(), b.job.snapshot().get("shortfall"));
    }
}
