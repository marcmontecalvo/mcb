package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PlanRequestsTest {
    private static final String STONE = "minecraft:stone", DIRT = "minecraft:dirt", COBBLE = "minecraft:cobblestone",
        SCAFFOLD = "minecraft:scaffolding";

    private final MemoryWorld world = new MemoryWorld();

    private PlanRequests.PlanInput input(Node start, Cell target, NavPolicy policy, Inventory inventory, Vitals vitals) {
        Abilities abilities = Abilities.of(ReachFixtures.blocks(), inventory, policy.reserved());
        return new PlanRequests.PlanInput(TestFacts.of(world), start, target, policy, abilities, vitals,
            Set.of(), List.of(), Map.of(), Set.of());
    }

    private PlanRequests.PlanInput input(Node start, Cell target, NavPolicy policy, Inventory inventory) {
        return input(start, target, policy, inventory, Vitals.STILL);
    }

    private static Inventory held(Object... pairs) {
        java.util.Map<String, Integer> m = new java.util.HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], (Integer) pairs[i + 1]);
        return new Inventory(m, 30);
    }

    private void flatFloor(int x0, int x1, int z0, int z1) {
        world.fill(new Box(new Cell(x0, 60, z0), new Cell(x1, 63, z1)), STONE);
    }

    private static final Node ORIGIN = new Node(0, 64, 0);

    @Test
    void anEmptyHandedBodyStillPlansWithBreakingAndHasNothingToPlace() {
        PlanRequests.Built b = PlanRequests.build(input(ORIGIN, new Cell(5, 64, 0), NavPolicy.OPEN, Inventory.empty(36)));
        assertTrue(b.edits());
        assertEquals(0, b.placeSupply());
        assertEquals(10000, b.nodeLimit());
        assertEquals(4000, PlanRequests.nodeLimit(false));
        RoutePlanner.EditPolicy e = PlanRequests.editPolicy(input(ORIGIN, new Cell(5, 64, 0), NavPolicy.OPEN, Inventory.empty(36)));
        assertFalse(e.allowPlace() || e.allowBridge() || e.allowPillar());
        assertTrue(e.breakCosts().containsKey(STONE));
        assertEquals(3, e.maxStack());
        assertEquals(64, e.breakBudget());
        assertEquals(64, e.placeBudget());
        assertTrue(e.materials().isEmpty());
        assertTrue(e.protectedBlocks().isEmpty());
    }

    @Test
    void reservedItemsAreNotSupplyAndScaffoldingIsItsOwnSupply() {
        NavPolicy p = NavPolicy.OPEN.withReserved(Map.of(DIRT, 10));
        PlanRequests.PlanInput in = input(ORIGIN, new Cell(5, 64, 0), p, held(DIRT, 30, SCAFFOLD, 7));
        assertEquals(20 + 7, PlanRequests.placeSupply(in));
        assertEquals(7, PlanRequests.editPolicy(in).scaffoldSupply());
        assertEquals(27, PlanRequests.build(in).placeSupply());
    }

    @Test
    void aReserveBeyondWhatIsHeldLeavesNoSupply() {
        NavPolicy p = NavPolicy.OPEN.withReserved(Map.of(DIRT, 50));
        PlanRequests.PlanInput in = input(ORIGIN, new Cell(5, 64, 0), p, held(DIRT, 30));
        assertEquals(0, PlanRequests.placeSupply(in));
        assertFalse(PlanRequests.editPolicy(in).allowPlace());
    }

    @Test
    void supplyIsCappedAtWhatThePlannerAccepts() {
        assertEquals(4096, PlanRequests.placeSupply(input(ORIGIN, new Cell(5, 64, 0), NavPolicy.OPEN, held(DIRT, 4000, SCAFFOLD, 400))));
    }

    @Test
    void protectedIncludesOwnFootholdsAndPolicyCells() {
        Cell fixed = new Cell(1, 2, 3), foothold = new Cell(4, 5, 6);
        NavPolicy p = new NavPolicy(Set.of(fixed), Map.of(new Cell(7, 8, 9), 12.5), Set.of(), Map.of(), false);
        Abilities a = Abilities.of(ReachFixtures.blocks(), held(DIRT, 5), Map.of());
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(TestFacts.of(world), ORIGIN, new Cell(5, 64, 0), p, a,
            Vitals.STILL, Set.of(), List.of(), Map.of(), Set.of(foothold));
        RoutePlanner.EditPolicy e = PlanRequests.editPolicy(in);
        assertEquals(Set.of(RoutePlanner.key(1, 2, 3), RoutePlanner.key(4, 5, 6)), e.protectedCells());
        assertEquals(Map.of(RoutePlanner.key(7, 8, 9), 12.5), e.extraCosts());
        assertTrue(e.allowPlace() && e.allowBridge() && e.allowPillar());
        assertEquals(List.of(DIRT), e.materials());
        assertEquals(DIRT, e.material());
    }

    @Test
    void materialsAreMostHeldFirstThenByName() {
        RoutePlanner.EditPolicy e = PlanRequests.editPolicy(input(ORIGIN, new Cell(5, 64, 0), NavPolicy.OPEN,
            held(STONE, 5, DIRT, 40, COBBLE, 5, SCAFFOLD, 2)));
        assertEquals(List.of(DIRT, COBBLE, STONE), e.materials());
        assertEquals(DIRT, e.material());
        assertEquals(2, e.scaffoldSupply());
    }

    @Test
    void theDropDepthFollowsHealthAndTheNoDamageFlag() {
        Vitals healthy = Vitals.STILL;
        Vitals hurt = new Vitals(0, 0, false, false, 300, 300, 20, FallDamage.Body.HEALTHY.withHealth(8));
        assertEquals(FallDamage.deepestDrop(healthy.fall(), false, RoutePlanner.LANDING_MAX), PlanRequests.dropDepth(healthy, NavPolicy.OPEN));
        assertEquals(3, PlanRequests.dropDepth(healthy, NavPolicy.OPEN.withNoFallDamage(true)));
        assertTrue(PlanRequests.dropDepth(hurt, NavPolicy.OPEN) < PlanRequests.dropDepth(healthy, NavPolicy.OPEN));
    }

    @Test
    void walksFiveBlocksOnAFlatFloor() {
        flatFloor(-2, 8, -2, 2);
        RoutePlanner.Result r = plan(input(ORIGIN, new Cell(5, 64, 0), NavPolicy.OPEN, Inventory.empty(36)));
        assertEquals("reached", r.status());
        assertEquals(new Node(5, 64, 0), r.route().get(r.route().size() - 1));
        assertTrue(r.steps().isEmpty());
    }

    private static RoutePlanner.Result plan(PlanRequests.PlanInput in) {
        PlanRequests.Built b = PlanRequests.build(in);
        return b.planner().advance(b.nodeLimit(), Long.MAX_VALUE);
    }

    @Test
    void aTwoHighWallIsCutWithoutTheCallerNamingAnything() {
        world.fill(new Box(new Cell(-1, 60, 0), new Cell(8, 63, 0)), STONE);
        world.fill(new Box(new Cell(3, 64, 0), new Cell(3, 65, 0)), STONE);
        RoutePlanner.Result r = plan(input(ORIGIN, new Cell(6, 64, 0), NavPolicy.OPEN, Inventory.empty(36)));
        assertEquals("reached", r.status());
        assertFalse(r.steps().isEmpty());
        assertTrue(r.steps().stream().anyMatch(e -> e.breaks().stream().anyMatch(c -> c[0] == 3)));
    }

    private static boolean passesThrough(RoutePlanner.Result r, int x, int z) {
        return r.route().stream().anyMatch(n -> n.x() == x && n.z() == z);
    }

    @Test
    void aBodyOnTheStraightLineMakesTheRouteDetourInAnOpenField() {
        flatFloor(-2, 14, -4, 4);
        Map<Long, Double> costs = new java.util.HashMap<>();
        for (int x = 3; x <= 7; x++) costs.put(RoutePlanner.key(x, 64, 0), 40.0);
        PlanRequests.PlanInput base = input(ORIGIN, new Cell(10, 64, 0), NavPolicy.OPEN, Inventory.empty(36));
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(base.reader(), ORIGIN, new Cell(10, 64, 0), NavPolicy.OPEN,
            base.abilities(), Vitals.STILL, Set.of(), List.of(), costs, Set.of());
        RoutePlanner.Result r = plan(in);
        assertEquals("reached", r.status());
        for (int x = 3; x <= 7; x++) assertFalse(passesThrough(r, x, 0), "route crosses the costly cell at x=" + x);
    }

    @Test
    void theSameCostDoesNotBlockTheOnlyWay() {
        world.fill(new Box(new Cell(-1, 60, 0), new Cell(12, 63, 0)), STONE);
        Map<Long, Double> costs = Map.of(RoutePlanner.key(5, 64, 0), 40.0);
        PlanRequests.PlanInput base = input(ORIGIN, new Cell(10, 64, 0), NavPolicy.OPEN, Inventory.empty(36));
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(base.reader(), ORIGIN, new Cell(10, 64, 0), NavPolicy.OPEN,
            base.abilities(), Vitals.STILL, Set.of(), List.of(), costs, Set.of());
        RoutePlanner.Result r = plan(in);
        assertEquals("reached", r.status());
        assertTrue(passesThrough(r, 5, 0));
    }

    @Test
    void aGoalBeyondUnloadedCellsEndsAtTheLoadedEdgeAsASegment() {
        flatFloor(-2, 12, -3, 3);
        for (int x = 13; x <= 30; x++) for (int y = 50; y <= 75; y++) for (int z = -8; z <= 8; z++) world.unload(new Cell(x, y, z));
        RoutePlanner.Result r = plan(input(ORIGIN, new Cell(25, 64, 0), NavPolicy.OPEN, Inventory.empty(36)));
        assertEquals("segment", r.status());
        assertTrue(r.route().get(r.route().size() - 1).x() > 8, "the segment runs toward the unloaded edge");
    }

    @Test
    void excludedEdgesAreNotUsed() {
        flatFloor(-2, 8, -2, 2);
        Node a = ORIGIN, b = new Node(1, 64, 0);
        PlanRequests.PlanInput base = input(ORIGIN, new Cell(4, 64, 0), NavPolicy.OPEN, Inventory.empty(36));
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(base.reader(), ORIGIN, new Cell(4, 64, 0), NavPolicy.OPEN,
            base.abilities(), Vitals.STILL, Set.of(List.of(a, b)), List.of(), Map.of(), Set.of());
        RoutePlanner.Result r = plan(in);
        assertEquals("reached", r.status());
        assertFalse(r.route().size() > 1 && r.route().get(1).equals(b));
    }

    @Test
    void sprintingNeedsFoodAboveSix() {
        world.fill(new Box(new Cell(-1, 60, 0), new Cell(3, 63, 0)), STONE);
        world.fill(new Box(new Cell(6, 60, 0), new Cell(10, 63, 0)), STONE);
        Cell goal = new Cell(8, 64, 0);
        Vitals hungry = new Vitals(0, 0, false, false, 300, 300, 6, FallDamage.Body.HEALTHY);
        // A two-block gap needs a sprint jump: only the fed body can plan it.
        assertEquals("reached", plan(input(ORIGIN, goal, NavPolicy.OPEN, Inventory.empty(36))).status());
        assertFalse("reached".equals(plan(input(ORIGIN, goal, NavPolicy.OPEN, Inventory.empty(36), hungry)).status()));
    }
}
