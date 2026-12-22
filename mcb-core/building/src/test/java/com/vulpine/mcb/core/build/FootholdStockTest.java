package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A player building carries a stack of dirt or cobble to stand on: a step up, a gap bridged, a way off a roof.
 * The build takes one from the chests at the start and tops it up when it runs low (issue 38).
 */
class FootholdStockTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String DIRT = "minecraft:dirt";
    private static final String COBBLE = "minecraft:cobblestone";
    private static final String SCAFFOLDING = "minecraft:scaffolding";
    private static final Cell CHEST = new Cell(-4, 65, -4);

    private final SimWorld world = new SimWorld();

    FootholdStockTest() {
        world.fill(Box.of(new Cell(-14, 64, -14), new Cell(30, 64, 18)), "minecraft:stone");
    }

    private static Map<Cell, String> wall(int length, String state) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < length; x++) for (int y = 65; y <= 66; y++) cells.put(new Cell(x, y, 0), state);
        return cells;
    }

    private SimBuild build(Map<Cell, String> cells, Map<String, Integer> chest, Map<String, Integer> carried) {
        world.putContainer(CHEST, "minecraft:chest", chest);
        SimBuild b = new SimBuild(world, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("a", new Cell(-6, 65, 4), carried);
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        return b;
    }

    private static int held(SimBuild b, String item) {
        int n = 0;
        for (SimBody s : b.sim.bodies()) n += s.inventory().count(item);
        return n;
    }

    @Test
    void theBuildTakesAStackOfDirtAlongFromTheChests() {
        SimBuild b = build(wall(6, PLANKS), Map.of(PLANKS, 12, DIRT, 64), Map.of());
        assertEquals(Supplies.FOOTHOLD_STOCK, held(b, DIRT));
    }

    @Test
    void aBodyLowOnFootholdsIsToppedUpToTheStack() {
        SimBuild b = build(wall(6, PLANKS), Map.of(PLANKS, 12, DIRT, 64), Map.of(DIRT, 3));
        assertEquals(Supplies.FOOTHOLD_STOCK, held(b, DIRT));
    }

    @Test
    void runningLowIsReasonEnoughForATripOfItsOwn() {
        // "a" carries the whole wall and three dirt; "b", with nothing to fetch for it, looks into the chest first
        world.putContainer(CHEST, "minecraft:chest", Map.of(DIRT, 64));
        SimBuild b = new SimBuild(world, BuildRig.template(wall(20, PLANKS)), BuildOptions.defaults(), List.of(CHEST));
        SimBody a = b.add("a", new Cell(-6, 65, 4), Map.of(PLANKS, 40, DIRT, 3));
        SimBody other = b.add("b", new Cell(-4, 65, -2), Map.of());
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(Supplies.FOOTHOLD_STOCK, a.inventory().count(DIRT), String.valueOf(b.job.snapshot()));
        assertEquals(Supplies.FOOTHOLD_STOCK, other.inventory().count(DIRT));
    }

    @Test
    void enoughFootholdsInHandAreNoReasonForATrip() {
        SimBuild b = build(wall(6, PLANKS), Map.of(DIRT, 64), Map.of(PLANKS, 12, DIRT, Supplies.FOOTHOLD_LOW));
        assertEquals(Supplies.FOOTHOLD_LOW, held(b, DIRT));
        assertEquals(64, world.container(CHEST).orElseThrow().count(DIRT));
    }

    @Test
    void cobbleServesWhenTheChestsHoldNoDirt() {
        SimBuild b = build(wall(6, PLANKS), Map.of(PLANKS, 12, COBBLE, 64), Map.of());
        assertEquals(Supplies.FOOTHOLD_STOCK, held(b, COBBLE));
    }

    @Test
    void theBuildsOwnBlockIsNotTakenForFootholdsWhileDirtIsThere() {
        SimBuild b = build(wall(6, COBBLE), Map.of(COBBLE, 64, DIRT, 64), Map.of());
        assertEquals(Supplies.FOOTHOLD_STOCK, held(b, DIRT));
        assertEquals(0, held(b, COBBLE));
    }

    @Test
    void aBuildOfCobbleWithNothingElseCarriesItsSpareOnTopOfThePlan() {
        SimBuild b = build(wall(6, COBBLE), Map.of(COBBLE, 64), Map.of());
        assertEquals(Supplies.FOOTHOLD_STOCK, held(b, COBBLE));
    }

    @Test
    void withNothingToStandOnInTheChestsTheBodyMakesNoTripForIt() {
        SimBuild b = build(wall(6, PLANKS), Map.of(PLANKS, 12), Map.of());
        assertEquals(0, held(b, DIRT));
        assertTrue(((Number) bodyStat(b, "empty_fetches")).intValue() == 0, String.valueOf(b.job.snapshot().get("bodies")));
    }

    @Test
    void scaffoldingCarriedIsTheStockAndNoDirtIsFetched() {
        SimBuild b = build(wall(6, PLANKS), Map.of(PLANKS, 12, DIRT, 64), Map.of(SCAFFOLDING, 16));
        assertEquals(0, held(b, DIRT));
    }

    /** Python's _scaffold_topup on every chest visit, not only for a planned tower: a body with none takes it along. */
    @Test
    void scaffoldingInTheChestsIsTakenAlongInsteadOfDirt() {
        SimBuild b = build(wall(6, PLANKS), Map.of(PLANKS, 12, DIRT, 64, SCAFFOLDING, 64), Map.of());
        assertEquals(64, held(b, SCAFFOLDING));
        assertEquals(0, held(b, DIRT));
    }

    /**
     * The top-up rides a chest visit and is never one of its own: in site prep three bodies with fills still open
     * and the dirt for them in hand all left together for scaffolding.
     */
    @Test
    void scaffoldingAloneIsNoReasonToLeaveTheWork() {
        world.putContainer(CHEST, "minecraft:chest", Map.of(SCAFFOLDING, 64));
        SimBuild b = new SimBuild(world, BuildRig.template(wall(6, PLANKS)), BuildOptions.defaults(), List.of(CHEST));
        b.rig.ledger.observe(CHEST, Map.of(SCAFFOLDING, 64), 0, "earlier");
        SimBody a = b.add("a", new Cell(-6, 65, 4), Map.of(PLANKS, 12));
        SimBody idle = b.add("b", new Cell(-4, 65, -2), Map.of()); // the case that left: nothing to do for a moment
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(0, a.inventory().count(SCAFFOLDING) + idle.inventory().count(SCAFFOLDING), String.valueOf(b.job.snapshot()));
        assertEquals(64, world.container(CHEST).orElseThrow().count(SCAFFOLDING));
    }

    @Test
    void aBodyHoldingOverHalfItsShareOfScaffoldingMakesNoTripForMore() {
        SimBuild b = build(wall(6, PLANKS), Map.of(SCAFFOLDING, 64), Map.of(PLANKS, 12, SCAFFOLDING, 65));
        assertEquals(65, held(b, SCAFFOLDING));
        assertEquals(64, world.container(CHEST).orElseThrow().count(SCAFFOLDING));
    }

    /** Three bodies, one chest of scaffolding: each takes its share, so none is left with nothing to climb on. */
    @Test
    void bodiesSplitTheScaffoldingInTheChests() {
        world.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 40, SCAFFOLDING, 126));
        SimBuild b = new SimBuild(world, BuildRig.template(wall(20, PLANKS)), BuildOptions.defaults(), List.of(CHEST));
        List<SimBody> bodies = List.of(b.add("a", new Cell(-6, 65, 4), Map.of()), b.add("b", new Cell(-4, 65, -2), Map.of()),
            b.add("c", new Cell(-2, 65, 4), Map.of()));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (SimBody s : bodies) assertEquals(42, s.inventory().count(SCAFFOLDING), s.id() + " " + b.job.snapshot().get("bodies"));
    }

    @Test
    void theShareIsAnEvenSplitCappedAtTheCarry() {
        assertEquals(42, com.vulpine.mcb.core.supply.SupplyRules.scaffoldShare(126, 3));
        assertEquals(com.vulpine.mcb.core.supply.SupplyRules.SCAFFOLD_CARRY, com.vulpine.mcb.core.supply.SupplyRules.scaffoldShare(1000, 2));
        assertEquals(0, com.vulpine.mcb.core.supply.SupplyRules.scaffoldShare(0, 3));
    }

    @Test
    void aFootholdTopupEmptiedByATeammateNeverReportsAShortfall() {
        Cell eastChest = new Cell(12, 65, -2);
        world.putContainer(CHEST, "minecraft:chest", Map.of(COBBLE, 4));
        world.putContainer(eastChest, "minecraft:chest", Map.of(COBBLE, 4));
        SimBuild b = new SimBuild(world, BuildRig.template(wall(12, PLANKS)), BuildOptions.defaults(), List.of(CHEST, eastChest));
        b.rig.ledger.observe(CHEST, Map.of(COBBLE, 4), 0, "earlier");
        b.rig.ledger.observe(eastChest, Map.of(COBBLE, 4), 0, "earlier");
        b.add("b", new Cell(-10, 65, 0), Map.of(PLANKS, 24));
        b.add("a", new Cell(12, 65, -1), Map.of(PLANKS, 24));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(Map.of(), b.job.snapshot().get("shortfall"), String.valueOf(b.job.snapshot()));
        assertTrue(b.sim.hub().events(0).stream().noneMatch(e -> e.type().equals("job_shortfall")));
    }

    @SuppressWarnings("unchecked")
    private static Object bodyStat(SimBuild b, String key) {
        return ((Map<String, Map<String, Object>>) b.job.snapshot().get("bodies")).get("a").get(key);
    }
}
