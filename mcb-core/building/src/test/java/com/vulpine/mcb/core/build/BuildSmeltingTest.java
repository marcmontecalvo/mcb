package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.crew.CrewFurnaces;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.supply.Furnaces;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A build that needs smelted blocks: the crew puts sand in the furnaces it knows while the walls go up, as a player
 * does, instead of finding out at the windows that there is no glass. The wall is planks (structure), the row on top
 * is glass (a detail) and the chest has the sand and the coal for it.
 */
class BuildSmeltingTest {
    private static final String PLANKS = "minecraft:oak_planks", GLASS = "minecraft:glass", SAND = "minecraft:sand",
        COAL = "minecraft:coal";
    private static final Cell CHEST = new Cell(-4, 65, -4), F1 = new Cell(-8, 65, -4), F2 = new Cell(-10, 65, -4);
    private static final int SAND_IN_CHEST = 32, WINDOWS = 16;

    private final SimWorld world = new SimWorld();

    BuildSmeltingTest() {
        world.fill(Box.of(new Cell(-14, 64, -14), new Cell(130, 64, 18)), "minecraft:stone");
        world.set(F1, "minecraft:furnace");
        world.set(F2, "minecraft:furnace");
    }

    /**
     * A planks wall one high along x, and glass on top of its first {@link #WINDOWS} cells: the glass row is at eye
     * height, placed from the ground as a player would (a row higher would need scaffolding the chest does not have).
     */
    private static Map<Cell, String> house(int length) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < length; x++) cells.put(new Cell(x, 65, 0), PLANKS);
        for (int x = 0; x < WINDOWS; x++) cells.put(new Cell(x, 66, 0), GLASS);
        return cells;
    }

    private SimBuild build(int length, BuildOptions options) {
        world.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 2 * length + 32, SAND, SAND_IN_CHEST, COAL, 8));
        SimBuild b = new SimBuild(world, BuildRig.template(house(length)), options, List.of(CHEST));
        // the furnaces the crew already has: the host tells the job of them as it tells it of its chests
        b.rig.ledger.furnaces().note(F1);
        b.rig.ledger.furnaces().note(F2);
        return b;
    }

    private SimBuild build(int length, String... bodies) {
        SimBuild b = build(length, BuildOptions.defaults());
        for (int i = 0; i < bodies.length; i++) b.add(bodies[i], new Cell(-6 - 2 * i, 65, 4), Map.of());
        return b;
    }

    private boolean cooking(Cell furnace) {
        return world.furnace(furnace).map(f -> !f.state().input().empty()).orElse(false);
    }

    private int placed(String state, int length) {
        int n = 0;
        for (var e : house(length).entrySet()) if (e.getValue().equals(state) && world.state(e.getKey()).equals(state)) n++;
        return n;
    }

    /** Sand that is not yet in the furnaces or smelted: what is in the chest, the bodies' packs and the input slots. */
    private int sandLeft(SimBuild b) {
        int n = world.container(CHEST).map(c -> c.count(SAND)).orElse(0);
        for (SimBody s : b.sim.bodies()) n += s.inventory().count(SAND);
        for (Cell f : List.of(F1, F2)) {
            FurnaceState.Slot input = world.furnace(f).orElseThrow().state().input();
            if (SAND.equals(input.item())) n += input.count();
        }
        return n;
    }

    private static List<Map<String, Object>> waits(SimBuild b, String reason) {
        return b.sim.hub().events(0).stream()
            .filter(e -> e.type().equals("job_wait") && reason.equals(e.data().get("reason")))
            .map(JobEvent::data).toList();
    }

    // ---- what cooks for something else: waiting for a lantern is waiting for the ingots it is made of ----

    private static final String LANTERN = "minecraft:lantern", IRON_RECIPE = "minecraft:iron_ingot_from_smelting_raw_iron";

    /** A batch of iron ingots cooking in {@code furnace} for another 1000 ticks. */
    private static CrewFurnaces.Batch cookIron(Furnaces furnaces, Cell furnace) {
        CrewFurnaces.Batch batch = furnaces.open(furnace, RecipeTable.vanilla().get(IRON_RECIPE), COAL, "a", 0);
        batch.count = 5;
        batch.readyTick = 1000;
        return batch;
    }

    @Test
    void whatCooksTowardAnItemIsWhatTheBodiesWaitForWhenTheyNeedIt() {
        SimBuild b = build(16, "a", "c");
        cookIron(b.rig.ledger.furnaces(), F1);
        Smelting smelting = b.job.crew().smelting;
        assertTrue(smelting.waitFor(Map.of(LANTERN, 2), List.of("a", "c"), 0), "ingots go into the lantern's nuggets");
        assertEquals(List.of("a", "c"), waits(b, "furnace_cooking").stream().map(w -> w.get("body")).toList());
        smelting.waitFor(Map.of(LANTERN, 2), List.of("a", "c"), 1);
        assertEquals(2, waits(b, "furnace_cooking").size(), "each body is told once for the batch");
    }

    @Test
    void aBatchStillCookingForAnotherJobOfTheCrewCountsToo() {
        SimBuild b = build(16, "a");
        BuildRig other = b.rig.then("other");
        other.ledger.furnaces().note(F1);
        cookIron(other.ledger.furnaces(), F1);
        assertTrue(b.job.crew().smelting.waitFor(Map.of(LANTERN, 1), List.of("a"), 0));
    }

    @Test
    void nothingIsWaitedForWhenNothingCooksTowardTheItemsOrTheyAreNone() {
        SimBuild b = build(16, "a");
        Smelting smelting = b.job.crew().smelting;
        assertFalse(smelting.waitFor(Map.of(LANTERN, 1), List.of("a"), 0), "nothing cooks");
        cookIron(b.rig.ledger.furnaces(), F1);
        assertFalse(smelting.waitFor(Map.of(GLASS, 1), List.of("a"), 0), "ingots are no glass");
        assertFalse(smelting.waitFor(Map.of(), List.of("a"), 0), "no item, nothing to wait for");
        assertTrue(waits(b, "furnace_cooking").isEmpty());
    }

    private Assignment lanternWanted() {
        return Assignment.of(List.of(new Assignment.Want(new Cell(0, 66, 0), Map.of(LANTERN, 1))), Map.of("a", Map.of()),
            c -> "a", Map.of(), false);
    }

    @Test
    void aBodyDoesNotDoubtTheChestsWhileTheIngotsOfItsLanternCook() {
        SimBuild b = build(16, "a");
        b.rig.ledger.stock().observe(CHEST, Map.of(), 0, "a");
        Supplies supplies = b.job.crew().supplies;
        assertTrue(supplies.lookAgain("a", lanternWanted(), 1000), "with nothing cooking it looks into the chest again");
        b.rig.ledger.stock().observe(CHEST, Map.of(), 0, "a");
        cookIron(b.rig.ledger.furnaces(), F1);
        assertFalse(supplies.lookAgain("a", lanternWanted(), 2000), "the ingots come out of the furnace, not the chest");
    }

    @Test
    void aBodyStillLooksAgainWhenWhatCooksIsNotWhatItLacks() {
        SimBuild b = build(16, "a");
        b.rig.ledger.stock().observe(CHEST, Map.of(), 0, "a");
        cookIron(b.rig.ledger.furnaces(), F1);
        Assignment glassWanted = Assignment.of(List.of(new Assignment.Want(new Cell(0, 66, 0), Map.of(GLASS, 1))),
            Map.of("a", Map.of()), c -> "a", Map.of(), false);
        assertTrue(b.job.crew().supplies.lookAgain("a", glassWanted, 1000));
    }

    @Test
    void theGlassCooksWhileTheWallGoesUpAndTheBuilderWaitsAtTheFurnaceForTheRest() {
        SimBuild b = build(16, "a").start();
        int[] wallWhenLit = {-1};
        boolean[] builtWhileCooking = {false};
        b.run(job -> {
            boolean lit = cooking(F1) || cooking(F2);
            int wall = placed(PLANKS, 16);
            if (lit && wallWhenLit[0] < 0) wallWhenLit[0] = wall;
            if (lit && wallWhenLit[0] >= 0 && wall > wallWhenLit[0]) builtWhileCooking[0] = true;
            return false;
        }, 12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(WINDOWS, placed(GLASS, 16));
        assertTrue(wallWhenLit[0] >= 0 && wallWhenLit[0] < 16, "the sand went in before the wall was up: " + wallWhenLit[0]);
        assertTrue(builtWhileCooking[0], "the wall went on going up while the glass cooked");
        List<Map<String, Object>> waits = waits(b, "furnace_cooking");
        assertFalse(waits.isEmpty(), "a builder with nothing left but the glass says it waits for the furnace");
        Map<String, Object> wait = waits.get(0);
        assertEquals("a", wait.get("body"));
        assertTrue(wait.get("end") instanceof Number, String.valueOf(wait));
        assertTrue(List.of(F1.text(), F2.text()).contains(wait.get("cell")), String.valueOf(wait));
    }

    /** Glass comes out of the creative inventory like any block: nobody cooks the sand they happen to hold. */
    @Test
    void aCreativeBodySmeltsNothing() {
        SimBuild b = build(16, BuildOptions.defaults());
        b.add("a", new Cell(-6, 65, 4), Map.of(SAND, 20, COAL, 8)).creative(true);
        b.start();
        b.run(job -> String.valueOf(job.snapshot()).contains("state=smelting"), 12_000);
        assertEquals(JobStatus.DONE, b.job.status(), "it went to a furnace: " + b.job.snapshot());
        assertEquals(WINDOWS, placed(GLASS, 16));
    }

    @Test
    void sixteenGlassAreSplitOverBothFurnaces() {
        SimBuild b = build(16, "a").start();
        Set<Cell> used = new HashSet<>();
        b.run(job -> {
            for (Cell f : List.of(F1, F2)) if (cooking(f)) used.add(f);
            return false;
        }, 12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(Set.of(F1, F2), used);
    }

    @Test
    void threeBuildersLoadTheFurnacesOnceBetweenThem() {
        SimBuild b = build(16, "a", "c", "d").start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(WINDOWS, placed(GLASS, 16));
        assertEquals(SAND_IN_CHEST - WINDOWS, sandLeft(b), "only the sand for the windows was smelted");
    }

    /**
     * The host runs a build in phases. Glass started while the walls went up is not lost when the structure phase
     * ends: the details phase takes over the furnaces' batches and collects them instead of smelting again.
     */
    @Test
    void theDetailsPhaseCollectsWhatTheStructurePhaseStartedCooking() {
        SimBuild b = build(120, BuildOptions.defaults().withUntil(BuildOptions.UNTIL_STRUCTURE));
        b.add("a", new Cell(-6, 65, 4), Map.of());
        b.start();
        boolean[] lit = {false};
        b.run(job -> {
            lit[0] |= cooking(F1) || cooking(F2);
            return false;
        }, 12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(lit[0], "the structure phase put the sand in");

        BuildRig details = b.rig.then("details");
        BuildJob job = details.job(BuildRig.template(house(120)), BuildOptions.defaults());
        world.listen(job.changes());
        details.ledger.addContainer(CHEST);
        b.sim.start(job);
        b.sim.runUntil(s -> job.status().terminal(), 12_000);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals(WINDOWS, placed(GLASS, 120));
        assertEquals(SAND_IN_CHEST - WINDOWS, sandLeft(b), "the details phase smelted nothing again");
    }

    @Test
    void anIdleTeammateDeclaresFurnaceCookingWhileAnotherBodyKeepsWorking() {
        world.putContainer(CHEST, "minecraft:chest", Map.of());
        Map<Cell, String> template = new LinkedHashMap<>();
        for (int x = 0; x < 30; x++) {
            world.set(new Cell(x, 65, 0), PLANKS);
            template.put(new Cell(x, 65, 0), PLANKS);
        }
        for (int x = 1; x < 30; x++) template.put(new Cell(x, 66, 0), GLASS);
        template.put(new Cell(0, 66, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        SimBuild b = new SimBuild(world, BuildRig.template(template), BuildOptions.defaults(), List.of(CHEST));
        b.rig.ledger.furnaces().note(F1);
        b.rig.ledger.stock().observe(CHEST, Map.of(), 0, "a");
        b.add("a", new Cell(15, 65, 4), Map.of(GLASS, 29));
        b.add("c", new Cell(-4, 65, 4), Map.of());
        b.start();
        cookIron(b.rig.ledger.furnaces(), F1);
        b.run(job -> !waits(b, "furnace_cooking").isEmpty(), 200);
        List<Map<String, Object>> found = waits(b, "furnace_cooking");
        assertTrue(found.stream().anyMatch(w -> "c".equals(w.get("body"))), "idle teammate waits on cooking iron: " + found);
        assertTrue(waits(b, BuildJob.SHARE_DONE).stream().noneMatch(w -> "c".equals(w.get("body"))),
            "stock-blocked teammate must not declare share_done: " + waits(b, BuildJob.SHARE_DONE));
    }

    @Test
    void anIdleStructureTeammateReportsShareDoneEvenWhileDetailsIronCooks() {
        world.putContainer(CHEST, "minecraft:chest", Map.of(GLASS, WINDOWS));
        Map<Cell, String> template = new LinkedHashMap<>();
        // The idle body stands 130 blocks away: its walk to the carrier is longer than the carrier's whole queue, so a
        // share would not end the job sooner (see Shares) and it is done with the structure.
        for (int x = 0; x < 30; x++) template.put(new Cell(x, 65, 0), PLANKS);
        template.put(new Cell(0, 66, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        SimBuild b = new SimBuild(world, BuildRig.template(template), BuildOptions.defaults(), List.of(CHEST));
        b.rig.ledger.furnaces().note(F1);
        b.rig.ledger.stock().observe(CHEST, Map.of(GLASS, WINDOWS), 0, "a");
        b.add("a", new Cell(-6, 65, 4), Map.of(PLANKS, 30));
        b.add("c", new Cell(125, 65, 4), Map.of());
        b.start();
        cookIron(b.rig.ledger.furnaces(), F1);
        b.run(60);
        assertTrue(waits(b, BuildJob.SHARE_DONE).stream().anyMatch(w -> "c".equals(w.get("body"))),
            "structure share_done must not be suppressed by future details smelting: " + b.sim.hub().events(0));
        assertTrue(waits(b, "furnace_cooking").isEmpty(),
            "share_done teammate must not emit furnace_cooking: " + waits(b, "furnace_cooking"));
    }

    @Test
    void anAlreadyCookedBatchDoesNotEmitStaleFurnaceCookingWait() {
        SimBuild b = build(16, "a");
        cookIron(b.rig.ledger.furnaces(), F1);
        assertTrue(b.job.crew().smelting.waitFor(Map.of(LANTERN, 1), List.of("a"), 1050),
            "cooked batch awaiting collection still blocks gather");
        assertTrue(waits(b, "furnace_cooking").isEmpty(),
            "must not emit past-end furnace_cooking wait: " + waits(b, "furnace_cooking"));
    }

    @Test
    void siteFillProtectsFurnaceCobblestoneForDetailsSmelting() {
        Cell siteChest = new Cell(-6, 65, -4), table = new Cell(-6, 65, -2);
        Map<Cell, String> template = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) template.put(new Cell(x, 65, 0), PLANKS);
        template.put(new Cell(0, 66, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        SimWorld local = new SimWorld();
        local.fill(Box.of(new Cell(-14, 62, -14), new Cell(16, 64, 16)), "minecraft:stone");
        local.set(new Cell(1, 64, 1), "minecraft:air");
        local.set(new Cell(2, 64, 1), "minecraft:air");
        local.set(new Cell(9, 65, 5), "minecraft:dirt");
        local.set(new Cell(10, 65, 5), "minecraft:dirt");
        local.set(F1, "minecraft:furnace");
        local.set(F2, "minecraft:furnace");
        local.set(table, "minecraft:crafting_table");
        local.putContainer(siteChest, "minecraft:chest", Map.of(
            PLANKS, 16,
            "minecraft:cobblestone", 8,
            "minecraft:raw_iron", 4,
            "minecraft:torch", 2,
            COAL, 4));
        SimBuild b = new SimBuild(local, BuildRig.template(template), BuildOptions.defaults(), List.of(siteChest));
        b.rig.ledger.furnaces().note(F1);
        b.rig.ledger.furnaces().note(F2);
        b.rig.ledger.noteStation(com.vulpine.mcb.core.item.Recipe.Station.CRAFTING_TABLE, table);
        b.add("a", new Cell(-4, 65, 0), Map.of());
        b.start();
        b.run(job -> !"site".equals(job.snapshot().get("phase")), 2000);
        assertTrue(local.state(new Cell(1, 64, 1)).startsWith("minecraft:dirt"), "filled with dirt, not furnace cobble");
        assertTrue(local.state(new Cell(2, 64, 1)).startsWith("minecraft:dirt"));
        assertEquals(8, local.container(siteChest).orElseThrow().count("minecraft:cobblestone"),
            "furnace cobblestone stays in the chest through site prep");
        b.run(job -> "details".equals(job.snapshot().get("phase")), 2000);
        assertEquals(8, local.container(siteChest).orElseThrow().count("minecraft:cobblestone"),
            "furnace cobblestone stays in the chest through structure fetches before smelting finishes");
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertTrue(local.state(new Cell(0, 66, 0)).startsWith("minecraft:lantern"));
    }
}
