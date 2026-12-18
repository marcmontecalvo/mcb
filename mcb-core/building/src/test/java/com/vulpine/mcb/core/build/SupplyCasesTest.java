package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Materials: what several bodies and a person at the chests may do to each other's loads. */
class SupplyCasesTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final Cell CHEST = new Cell(-4, 65, -4), SECOND = new Cell(-6, 65, -4), TABLE = new Cell(-4, 65, -8);

    private final SimWorld world = new SimWorld();

    SupplyCasesTest() {
        world.fill(Box.of(new Cell(-14, 64, -14), new Cell(60, 64, 18)), "minecraft:stone");
    }

    /** A wall of planks along x, two high. */
    private static Map<Cell, String> wall(int length, String state) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < length; x++) for (int y = 65; y <= 66; y++) cells.put(new Cell(x, y, 0), state);
        return cells;
    }

    private SimBuild build(Map<Cell, String> cells, Map<String, Integer> first, Map<String, Integer> second) {
        world.putContainer(CHEST, "minecraft:chest", first);
        world.putContainer(SECOND, "minecraft:chest", second);
        return new SimBuild(world, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST, SECOND));
    }

    private int carried(SimBuild b, String item) {
        int n = 0;
        for (SimBody s : b.sim.bodies()) n += s.inventory().count(item);
        return n;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stats(SimBuild b, String id) {
        return ((Map<String, Map<String, Object>>) b.job.snapshot().get("bodies")).get(id);
    }

    private static int stat(SimBuild b, String id, String key) {
        return ((Number) stats(b, id).get(key)).intValue();
    }

    @Test
    void aChestEmptiedBySomeoneElseMidTripIsMadeUpFromAnother() {
        SimBuild b = build(wall(16, PLANKS), Map.of(PLANKS, 32), Map.of(PLANKS, 32));
        b.add("a", new Cell(-6, 65, 4), Map.of());
        b.add("c", new Cell(-8, 65, 4), Map.of());
        SimHuman thief = SimHuman.scripted("thief", new Cell(-4, 65, -3));
        for (int i = 1; i < 6; i++) thief.at(i * 10).take(CHEST, Map.of(PLANKS, 30));
        b.sim.addHuman(thief);
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    @Test
    void whenTheLastOfItIsGoneTheJobSaysWhatItIsShortOfAndNobodyRunsToEmptyChests() {
        SimBuild b = build(wall(16, PLANKS), Map.of(PLANKS, 20), Map.of());
        b.add("a", new Cell(-6, 65, 4), Map.of());
        b.add("c", new Cell(-8, 65, 4), Map.of());
        b.start();
        b.run(4000);
        assertEquals("gather_failed", b.job.snapshot().get("stop"));
        assertTrue(((Map<?, ?>) b.job.snapshot().get("shortfall")).containsKey(PLANKS), String.valueOf(b.job.snapshot().get("shortfall")));
        assertEquals(12, b.job.board().progress().missing());
        // each failed restock sends a body back to the chest once more, no further
        assertTrue(stat(b, "a", "empty_fetches") + stat(b, "c", "empty_fetches") <= 3, String.valueOf(b.job.snapshot().get("bodies")));
    }

    /** A companion's build: no chest to ask, only what the body carries. What it lacks is what it has to gather. */
    @Test
    void withNoChestAtAllTheJobBuildsWhatTheBodyCarriesAndSaysWhatItLacks() {
        SimBuild b = new SimBuild(world, BuildRig.template(wall(8, PLANKS)), BuildOptions.defaults(), List.of());
        b.add("a", new Cell(-6, 65, 4), Map.of(PLANKS, 6));
        b.start();
        b.run(3000);
        assertEquals("gather_failed", b.job.snapshot().get("stop"));
        assertEquals(6, b.job.board().progress().correct());
        assertEquals(Map.of(PLANKS, 10), b.job.snapshot().get("shortfall"));
    }

    @Test
    void whatAPersonPutsInAChestLaterIsFoundByTheBodyThatWaitsForIt() {
        Map<Cell, String> cells = wall(8, PLANKS);
        for (int x = 20; x < 40; x++) cells.put(new Cell(x, 65, 6), "minecraft:stone_bricks"); // keeps the other body at work
        SimBuild b = build(cells, Map.of(PLANKS, 4), Map.of("minecraft:stone_bricks", 20));
        b.add("a", new Cell(-6, 65, 4), Map.of());
        b.add("c", new Cell(24, 65, 8), Map.of());
        SimHuman late = SimHuman.scripted("late", new Cell(-4, 65, -3));
        late.at(150).put(CHEST, Map.of(PLANKS, 12));
        b.sim.addHuman(late);
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    /** A gather that goes on until {@code until} and finds nothing: a body of the crew is away all that while. */
    private static Restock away(long until) {
        return (body, items, protectedCells, keep) -> new Task() {
            @Override public Status tick(long tick) { return tick < until ? Status.RUNNING : Status.FAILED; }
            @Override public String reason() { return "no_source"; }
            @Override public void cancel() { }
        };
    }

    /** Planks short: two bodies, one of them away gathering, and the chests hold only a few. */
    private SimBuild shortOfPlanks(Restock restock) {
        world.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 4));
        world.putContainer(SECOND, "minecraft:chest", Map.of());
        SimBuild b = new SimBuild(world, BuildRig.template(wall(8, PLANKS)), BuildOptions.defaults(), List.of(CHEST, SECOND), restock);
        b.add("a", new Cell(-6, 65, 4), Map.of());
        b.add("c", new Cell(-8, 65, 4), Map.of());
        return b;
    }

    /** Times the job came to doubt what it knew of the chest (and sent a body to look into it again). */
    private static int[] looks(SimBuild b, Cell chest) {
        int[] looks = {0};
        boolean[] known = {false};
        b.run(j -> {
            boolean now = b.rig.ledger.container(chest).map(c -> c.known()).orElse(false);
            if (known[0] && !now) looks[0]++;
            known[0] = now;
            return false;
        }, 4000);
        return looks;
    }

    /**
     * Chests that stay as they were are looked into less and less often, and all at once: the stagger of one chest
     * after another every 200 ticks kept the crew walking to empty chests.
     */
    @Test
    void chestsThatStayEmptyAreLookedIntoLessAndLessOftenAndTogether() {
        SimBuild b = shortOfPlanks(away(10_000));
        b.start();
        int[] chest = looks(b, CHEST);
        assertEquals(JobStatus.RUNNING, b.job.status(), String.valueOf(b.job.snapshot()));
        // 200, 400, 800, 1600 ticks after each look: no more than five in 4000 ticks (one every 200 was over fifteen)
        assertTrue(chest[0] >= 2 && chest[0] <= 5, "looks into the chest: " + chest[0]);
    }

    /** The backoff does not hide a refill: the body looks again within the doubled time and builds with it. */
    @Test
    void aRefillLongAfterTheChestsRanOutIsStillFound() {
        SimBuild b = shortOfPlanks(away(20_000));
        SimHuman late = SimHuman.scripted("late", new Cell(-4, 65, -3));
        late.at(1500).put(CHEST, Map.of(PLANKS, 12));
        b.sim.addHuman(late);
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    @Test
    void twoBodiesNeedingTheOneCraftingTableBothFinish() {
        String lantern = "minecraft:lantern[hanging=false,waterlogged=false]";
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) {
            cells.put(new Cell(x, 65, 0), lantern);
            cells.put(new Cell(x + 14, 65, 0), lantern);
        }
        // planks enough for a second table: still nobody makes one
        SimBuild b = build(cells, Map.of("minecraft:iron_nugget", 64, "minecraft:torch", 8), Map.of(PLANKS, 8));
        world.set(TABLE, "minecraft:crafting_table");
        b.rig.ledger.noteStation(Recipe.Station.CRAFTING_TABLE, TABLE);
        b.add("a", new Cell(-6, 65, 4), Map.of());
        b.add("c", new Cell(12, 65, 4), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(stat(b, "a", "placed") > 0 && stat(b, "c", "placed") > 0, String.valueOf(b.job.snapshot().get("bodies")));
        // they take turns at the one table: nobody makes or carries a second
        int tables = 0;
        for (int x = -14; x <= 60; x++) for (int y = 64; y <= 70; y++) for (int z = -14; z <= 18; z++) {
            if (world.state(new Cell(x, y, z)).equals("minecraft:crafting_table")) tables++;
        }
        assertEquals(1, tables);
        assertEquals(0, carried(b, "minecraft:crafting_table"));
    }

    @Test
    void threeBodiesNeverTakeMoreThanTheJobNeeds() {
        Map<Cell, String> cells = wall(30, PLANKS);
        SimBuild b = build(cells, Map.of(PLANKS, 600), Map.of(PLANKS, 600));
        for (int i = 0; i < 3; i++) b.add("b" + i, new Cell(-6 - i, 65, 4), Map.of());
        b.start();
        int[] most = {0};
        b.run(j -> {
            most[0] = Math.max(most[0], carried(b, PLANKS) + j.board().progress().correct());
            return false;
        }, 4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(cells.size(), most[0]);
    }

    @Test
    void anIdleBodyGetsWorkWhenTheBusyOneHoldsTheWholeNeed() {
        Map<Cell, String> cells = wall(50, PLANKS);
        SimBuild b = build(cells, Map.of(), Map.of());
        b.add("a", new Cell(-6, 65, 4), Map.of(PLANKS, 100));
        b.add("c", new Cell(-8, 65, 4), Map.of());
        b.start();
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(stat(b, "c", "placed") > 20, String.valueOf(b.job.snapshot().get("bodies")));
    }

    private static final String BREAD = "minecraft:bread";

    /** A builder gone hungry with nothing to eat takes bread from the chest (SupplyLedger.topups), eats, and finishes. */
    @Test
    void aBuilderLowOnFoodTakesFoodFromTheChest() {
        SimBuild b = build(wall(16, PLANKS), Map.of(PLANKS, 64, BREAD, 12), Map.of());
        SimBody a = b.add("a", new Cell(-6, 65, 4), Map.of());
        a.vitals(new Vitals(20, 20, 6, 0));
        b.start();
        int[] best = {a.vitals().food()};
        b.run(j -> {
            best[0] = Math.max(best[0], a.vitals().food());
            return false;
        }, 3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(best[0] >= 14, "it ate: food peaked at " + best[0]);
        assertTrue(world.container(CHEST).orElseThrow().count(BREAD) < 12, "the bread came out of the chest");
    }

    /**
     * A builder hurt but not hungry (food 15, past the hungry line at 14) eats until it is full enough to heal, as a player
     * does; one that waited to be hungry stayed at 4 health the whole build.
     */
    @Test
    void aHurtBuilderEatsAndHeals() {
        SimBuild b = build(wall(16, PLANKS), Map.of(PLANKS, 64), Map.of());
        SimBody a = b.add("a", new Cell(-6, 65, 4), Map.of(BREAD, 8));
        a.vitals(new Vitals(4, 20, 15, 0));
        b.start();
        double[] best = {a.vitals().health()};
        b.run(j -> {
            best[0] = Math.max(best[0], a.vitals().health());
            return false;
        }, 3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(a.inventory().count(BREAD) < 8, "it ate");
        assertTrue(best[0] > 4, "it healed: health peaked at " + best[0]);
    }

    /** A fed builder carrying no food, at the chest for planks anyway, takes bread along (SupplyLedger.foodTopup). */
    @Test
    void aBuilderAtTheChestForMaterialsTakesFoodAlong() {
        SimBuild b = build(wall(16, PLANKS), Map.of(PLANKS, 64, BREAD, 12), Map.of());
        SimBody a = b.add("a", new Cell(-6, 65, 4), Map.of());
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(a.inventory().count(BREAD) > 0, "it carries bread: " + a.inventory().counts() + " chest "
            + world.container(CHEST).orElseThrow().count(BREAD) + " stats " + stats(b, "a"));
        assertTrue(world.container(CHEST).orElseThrow().count(BREAD) < 12, "the bread came out of the chest");
    }

    /** A builder already carrying enough food leaves the chest's bread where it is. */
    @Test
    void aBuilderCarryingFoodLeavesTheChestsFood() {
        SimBuild b = build(wall(16, PLANKS), Map.of(PLANKS, 64, BREAD, 12), Map.of());
        b.add("a", new Cell(-6, 65, 4), Map.of(BREAD, 32));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(12, world.container(CHEST).orElseThrow().count(BREAD));
    }

    /** No food in any chest and none on a teammate: it works on, asks once more, then ends and says why. */
    @Test
    void aBuilderWithNoFoodAnywhereEndsNamingIt() {
        SimBuild b = build(wall(60, PLANKS), Map.of(PLANKS, 400), Map.of());
        SimBody a = b.add("a", new Cell(-6, 65, 4), Map.of());
        a.vitals(new Vitals(20, 20, 4, 0));
        b.start();
        b.run(6000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("no_food", b.job.snapshot().get("stop"));
        assertTrue(b.job.board().progress().correct() > 0, "it kept working until the second miss");
    }

    @Test
    void aHungryBuilderWithNoChestAsksATeammateWhoHasSome() {
        world.drops(com.vulpine.mcb.core.sim.SimWorld.DropMode.ENTITIES);
        SimBuild b = new SimBuild(world, BuildRig.template(wall(16, PLANKS)), BuildOptions.defaults(), List.of());
        SimBody a = b.add("a", new Cell(-6, 65, 4), Map.of(PLANKS, 16));
        SimBody c = b.add("c", new Cell(-8, 65, 4), Map.of(BREAD, 8));
        a.vitals(new Vitals(20, 20, 6, 0));
        b.start();
        int[] best = {a.vitals().food()};
        b.run(j -> {
            best[0] = Math.max(best[0], a.vitals().food());
            return false;
        }, 3000);
        assertTrue(best[0] >= 14, "the teammate's bread was eaten: food peaked at " + best[0]);
        assertTrue(c.inventory().count(BREAD) < 8, "the teammate gave some up");
    }

    @Test
    void leftoversGoBackToTheChests() {
        Map<Cell, String> cells = wall(6, PLANKS);
        world.fill(Box.of(new Cell(0, 65, 0), new Cell(5, 65, 0)), "minecraft:andesite"); // wrong blocks: broken, then no use for them
        SimBuild b = build(cells, Map.of(PLANKS, 64), Map.of());
        b.add("a", new Cell(-6, 65, 4), Map.of("minecraft:iron_pickaxe", 1, "minecraft:bread", 4));
        b.add("c", new Cell(-8, 65, 4), Map.of("minecraft:iron_pickaxe", 1));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(0, carried(b, "minecraft:andesite"));
        assertEquals(6, world.container(CHEST).orElseThrow().count("minecraft:andesite")
            + world.container(SECOND).orElseThrow().count("minecraft:andesite"));
        assertEquals(2, carried(b, "minecraft:iron_pickaxe"));
        assertEquals(4, carried(b, "minecraft:bread"));
        assertTrue(((Map<?, ?>) b.job.snapshot().get("milestones")).containsKey("built"));
    }

    @Test
    void futurePhaseUnpaidDetailsDoNotTriggerChestRePeeksDuringStructure() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 35; x++) {
            for (int y = 65; y <= 67; y++) cells.put(new Cell(x, y, 0), "minecraft:stone_bricks");
        }
        cells.put(new Cell(50, 65, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        SimBuild b = build(cells, Map.of("minecraft:stone_bricks", 120), Map.of());
        b.add("a", new Cell(-2, 65, 4), Map.of());
        b.add("c", new Cell(50, 65, 4), Map.of());
        b.start();
        int[] looks = {0};
        boolean[] known = {false};
        b.run(j -> {
            boolean now = b.rig.ledger.container(CHEST).map(c -> c.known()).orElse(false);
            if (known[0] && !now) looks[0]++;
            known[0] = now;
            return b.job.board().progress().correct() >= 90;
        }, 800);
        assertEquals(0, looks[0], "future-phase details triggered chest re-peek doubts during STRUCTURE");
    }

    @Test
    void aheadLoadLeavesSpareSlotsEvenWithCarriedNeedAndJunk() {
        List<String> details = List.of(
            "minecraft:white_carpet", "minecraft:orange_carpet", "minecraft:magenta_carpet", "minecraft:light_blue_carpet",
            "minecraft:yellow_carpet", "minecraft:lime_carpet", "minecraft:pink_carpet", "minecraft:gray_carpet",
            "minecraft:light_gray_carpet", "minecraft:cyan_carpet", "minecraft:purple_carpet", "minecraft:blue_carpet",
            "minecraft:brown_carpet", "minecraft:green_carpet", "minecraft:red_carpet", "minecraft:black_carpet",
            "minecraft:oak_trapdoor", "minecraft:spruce_trapdoor", "minecraft:birch_trapdoor", "minecraft:jungle_trapdoor",
            "minecraft:acacia_trapdoor", "minecraft:dark_oak_trapdoor", "minecraft:cherry_trapdoor", "minecraft:mangrove_trapdoor",
            "minecraft:barrel", "minecraft:bookshelf", "minecraft:chiseled_bookshelf", "minecraft:smoker", "minecraft:blast_furnace"
        );
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 20; x < 60; x++) {
            for (int y = 65; y <= 67; y++) cells.put(new Cell(x, y, 0), PLANKS);
        }
        cells.put(new Cell(59, 68, 0), "minecraft:stone_bricks");
        for (int i = 0; i < details.size(); i++) cells.put(new Cell(-12 + (i % 13), 65 + (i / 13), 0), details.get(i));
        Map<String, Integer> chest1 = new LinkedHashMap<>();
        Map<String, Integer> chest2 = new LinkedHashMap<>();
        for (int i = 0; i < 25; i++) chest1.put(details.get(i), 1);
        for (int i = 25; i < details.size(); i++) chest2.put(details.get(i), 1);
        SimBuild b = build(cells, chest1, chest2);
        b.add("a", new Cell(40, 65, 4), Map.of(PLANKS, 120, "minecraft:stone_bricks", 1));
        Map<String, Integer> cStart = new LinkedHashMap<>();
        cStart.put("minecraft:iron_pickaxe", 1);
        cStart.put("minecraft:iron_axe", 1);
        cStart.put("minecraft:iron_shovel", 1);
        cStart.put("minecraft:iron_hoe", 1);
        cStart.put("minecraft:cooked_beef", 16);
        cStart.put("minecraft:scaffolding", 32);
        cStart.put("minecraft:stone_bricks", 1);
        cStart.put("minecraft:flint", 1);
        cStart.put("minecraft:bone", 1);
        cStart.put("minecraft:string", 1);
        SimBody c = b.add("c", new Cell(-2, 65, -4), cStart);
        b.start();
        b.run(j -> c.inventory().counts().size() >= 25 && !c.busy(), 300);
        assertTrue(c.inventory().counts().size() >= 25, "c did not finish ahead load: " + c.inventory().counts());
        assertTrue(c.inventory().freeSlots() >= Supplies.SPARE_SLOTS,
            "expected at least " + Supplies.SPARE_SLOTS + " free slots after ahead load, got " + c.inventory().freeSlots()
                + " counts=" + c.inventory().counts());
    }

    @Test
    void giftTreatsLaterOnlyPeerAsBrokeAndExcludesLaterItems() {
        String pot = "minecraft:flower_pot";
        SimBuild b = build(wall(2, PLANKS), Map.of(), Map.of());
        SimBody a = b.add("a", new Cell(0, 65, 0), Map.of(PLANKS, 30, pot, 30));
        b.add("c", new Cell(2, 65, 0), Map.of(pot, 1));
        b.start();

        List<Assignment.Want> enoughStructure = new java.util.ArrayList<>();
        enoughStructure.add(new Assignment.Want(new Cell(100, 65, 0), Map.of(pot, 1), true));
        for (int i = 0; i < Supplies.GIVE_WORTH + 1; i++) {
            enoughStructure.add(new Assignment.Want(new Cell(i, 65, 10), Map.of(PLANKS, 1)));
            enoughStructure.add(new Assignment.Want(new Cell(i, 65, 11), Map.of(pot, 1), true));
        }
        Assignment withWork = Assignment.of(enoughStructure,
            Map.of("a", Map.of(PLANKS, 30, pot, 30), "c", Map.of(pot, 1)), cell -> "c", Map.of(), false);
        assertEquals(Map.of(PLANKS, Supplies.GIVE_WORTH + 1), b.job.crew().supplies.gift(a, withWork, false),
            "peer carrying only later details should receive structure gift without later items");

        List<Assignment.Want> mostlyLater = new java.util.ArrayList<>();
        mostlyLater.add(new Assignment.Want(new Cell(100, 65, 0), Map.of(pot, 1), true));
        for (int i = 0; i < 10; i++) mostlyLater.add(new Assignment.Want(new Cell(i, 65, 10), Map.of(PLANKS, 1)));
        for (int i = 0; i < 20; i++) mostlyLater.add(new Assignment.Want(new Cell(i, 65, 11), Map.of(pot, 1), true));
        Assignment tooFewNow = Assignment.of(mostlyLater,
            Map.of("a", Map.of(PLANKS, 30, pot, 30), "c", Map.of(pot, 1)), cell -> "c", Map.of(), false);
        assertEquals(Map.of(), b.job.crew().supplies.gift(a, tooFewNow, false),
            "later=true helped cells must not count toward GIVE_WORTH threshold");
    }
}
