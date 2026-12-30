package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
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

    private PlanRequests.PlanInput input(Node start, Goal.Near target, WalkRules rules, Inventory inventory, Condition body) {
        Abilities abilities = Abilities.of(ReachFixtures.blocks(), inventory, rules.reserved());
        return new PlanRequests.PlanInput(TestFacts.of(world), start, target, rules, abilities, body,
            Set.of(), List.of(), Map.of(), Set.of());
    }

    private PlanRequests.PlanInput input(Node start, Cell target, WalkRules rules, Inventory inventory) {
        return input(start, Goal.near(target, 0), rules, inventory, Condition.STILL);
    }

    @Test
    void whatOthersOwnIsAskedOfTheRulesWhileThePlanIsMade() {
        java.util.Set<Cell> theirs = new java.util.HashSet<>();
        WalkRules rules = WalkRules.OPEN.withOthers(theirs::contains);
        var policy = PlanRequests.editPolicy(input(new Node(0, 64, 0), new Cell(5, 64, 0), rules, held()));
        assertFalse(policy.others().at(1, 64, 2));
        theirs.add(new Cell(1, 64, 2));
        assertTrue(policy.others().at(1, 64, 2));
        assertFalse(policy.others().at(2, 64, 1));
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
        PlanRequests.Built b = PlanRequests.build(input(ORIGIN, new Cell(5, 64, 0), WalkRules.OPEN, Inventory.empty(36)));
        assertTrue(b.edits());
        assertEquals(0, b.placeSupply());
        assertEquals(10000, b.nodeLimit());
        assertEquals(4000, PlanRequests.nodeLimit(false));
        RoutePlanner.EditPolicy e = PlanRequests.editPolicy(input(ORIGIN, new Cell(5, 64, 0), WalkRules.OPEN, Inventory.empty(36)));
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
        WalkRules p = WalkRules.OPEN.withReserved(Map.of(DIRT, 10));
        PlanRequests.PlanInput in = input(ORIGIN, new Cell(5, 64, 0), p, held(DIRT, 30, SCAFFOLD, 7));
        assertEquals(20 + 7, PlanRequests.placeSupply(in));
        assertEquals(7, PlanRequests.editPolicy(in).scaffoldSupply());
        assertEquals(27, PlanRequests.build(in).placeSupply());
    }

    @Test
    void aReserveBeyondWhatIsHeldLeavesNoSupply() {
        WalkRules p = WalkRules.OPEN.withReserved(Map.of(DIRT, 50));
        PlanRequests.PlanInput in = input(ORIGIN, new Cell(5, 64, 0), p, held(DIRT, 30));
        assertEquals(0, PlanRequests.placeSupply(in));
        assertFalse(PlanRequests.editPolicy(in).allowPlace());
    }

    @Test
    void supplyIsCappedAtWhatThePlannerAccepts() {
        assertEquals(4096, PlanRequests.placeSupply(input(ORIGIN, new Cell(5, 64, 0), WalkRules.OPEN, held(DIRT, 4000, SCAFFOLD, 400))));
    }

    @Test
    void protectedIncludesOwnFootholdsAndTheCallersCells() {
        Cell fixed = new Cell(1, 2, 3), foothold = new Cell(4, 5, 6);
        WalkRules p = WalkRules.OPEN.withProtected(Set.of(fixed)).withCostly(Map.of(new Cell(7, 8, 9), 12.5));
        Abilities a = Abilities.of(ReachFixtures.blocks(), held(DIRT, 5), Map.of());
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(TestFacts.of(world), ORIGIN, Goal.near(new Cell(5, 64, 0), 0), p, a,
            Condition.STILL, Set.of(), List.of(), Map.of(), Set.of(foothold));
        RoutePlanner.EditPolicy e = PlanRequests.editPolicy(in);
        assertEquals(Set.of(RoutePlanner.key(4, 5, 6)), e.protectedCells());
        assertTrue(e.others().at(1, 2, 3), "the caller's cells are asked for, not copied");
        assertFalse(e.others().at(1, 2, 4));
        assertEquals(Map.of(RoutePlanner.key(7, 8, 9), 12.5), e.extraCosts());
        assertTrue(e.allowPlace() && e.allowBridge() && e.allowPillar());
        assertEquals(List.of(DIRT), e.materials());
        assertEquals(DIRT, e.material());
    }

    @Test
    void materialsAreMostHeldFirstThenByName() {
        RoutePlanner.EditPolicy e = PlanRequests.editPolicy(input(ORIGIN, new Cell(5, 64, 0), WalkRules.OPEN,
            held(STONE, 5, DIRT, 40, COBBLE, 5, SCAFFOLD, 2)));
        assertEquals(List.of(DIRT, COBBLE, STONE), e.materials());
        assertEquals(DIRT, e.material());
        assertEquals(2, e.scaffoldSupply());
    }

    @Test
    void theDropDepthFollowsHealthAndTheNoDamageFlag() {
        Condition healthy = Condition.STILL;
        Condition hurt = FakeBody.with(healthy, 8, 20);
        assertEquals(FallDamage.deepestDrop(healthy.fall(), false, RoutePlanner.LANDING_MAX), PlanRequests.dropDepth(healthy, WalkRules.OPEN));
        assertEquals(3, PlanRequests.dropDepth(healthy, WalkRules.OPEN.withNoFallDamage()));
        assertTrue(PlanRequests.dropDepth(hurt, WalkRules.OPEN) < PlanRequests.dropDepth(healthy, WalkRules.OPEN));
    }

    @Test
    void walksFiveBlocksOnAFlatFloor() {
        flatFloor(-2, 8, -2, 2);
        RoutePlanner.Result r = plan(input(ORIGIN, new Cell(5, 64, 0), WalkRules.OPEN, Inventory.empty(36)));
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
        RoutePlanner.Result r = plan(input(ORIGIN, new Cell(6, 64, 0), WalkRules.OPEN, Inventory.empty(36)));
        assertEquals("reached", r.status());
        assertFalse(r.steps().isEmpty());
        assertTrue(r.steps().stream().anyMatch(e -> e.breaks().stream().anyMatch(c -> c[0] == 3)));
    }

    private static RoutePlanner.Result search(PlanRequests.PlanInput in) {
        PlanRequests.Built b = PlanRequests.search(in, Long.MAX_VALUE);
        return b.planner().advance(b.nodeLimit(), Long.MAX_VALUE);
    }

    @Test
    void aPlainWayIsTheAnswerWithoutASearchThatMayDig() {
        flatFloor(-20, 30, -20, 20);
        PlanRequests.PlanInput in = input(ORIGIN, new Cell(13, 64, 4), WalkRules.OPEN.withOnFootFirst(), held(DIRT, 30));
        PlanRequests.Built b = PlanRequests.search(in, Long.MAX_VALUE);
        assertEquals("reached", b.planner().advance(0, 0).status(), "the search comes back finished");
        assertEquals(plan(in).cost(), search(in).cost(), 1e-6);
    }

    @Test
    void aWalkThatDoesNotAskForItIsSearchedAsBefore() {
        flatFloor(-20, 30, -20, 20);
        PlanRequests.PlanInput in = input(ORIGIN, new Cell(13, 64, 4), WalkRules.OPEN, held(DIRT, 30));
        assertEquals("searching", PlanRequests.search(in, Long.MAX_VALUE).planner().advance(0, 0).status());
    }

    @Test
    void whereAnEditMayShortenTheWayTheFullSearchDecides() {
        // a way round the wall is there, eleven blocks off to the side; through it is far shorter
        flatFloor(-2, 8, -2, 12);
        world.fill(new Box(new Cell(3, 64, -2), new Cell(3, 66, 10)), DIRT);
        PlanRequests.PlanInput in = input(ORIGIN, new Cell(6, 64, 0), WalkRules.OPEN.withOnFootFirst(), Inventory.empty(36));
        assertEquals("searching", PlanRequests.search(in, Long.MAX_VALUE).planner().advance(0, 0).status());
        assertFalse(search(in).steps().isEmpty());
    }

    @Test
    void aGoalThatOnlyAnEditReachesIsStillReached() {
        world.fill(new Box(new Cell(-1, 60, 0), new Cell(8, 63, 0)), STONE);
        world.fill(new Box(new Cell(3, 64, 0), new Cell(3, 65, 0)), STONE);
        PlanRequests.PlanInput in = input(ORIGIN, new Cell(6, 64, 0), WalkRules.OPEN.withOnFootFirst(), Inventory.empty(36));
        assertEquals(plan(in).route(), search(in).route());
    }

    private static boolean passesThrough(RoutePlanner.Result r, int x, int z) {
        return r.route().stream().anyMatch(n -> n.x() == x && n.z() == z);
    }

    @Test
    void aBodyOnTheStraightLineMakesTheRouteDetourInAnOpenField() {
        flatFloor(-2, 14, -4, 4);
        Map<Long, Double> costs = new java.util.HashMap<>();
        for (int x = 3; x <= 7; x++) costs.put(RoutePlanner.key(x, 64, 0), 40.0);
        PlanRequests.PlanInput base = input(ORIGIN, new Cell(10, 64, 0), WalkRules.OPEN, Inventory.empty(36));
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(base.reader(), ORIGIN, base.target(), WalkRules.OPEN,
            base.abilities(), Condition.STILL, Set.of(), List.of(), costs, Set.of());
        RoutePlanner.Result r = plan(in);
        assertEquals("reached", r.status());
        for (int x = 3; x <= 7; x++) assertFalse(passesThrough(r, x, 0), "route crosses the costly cell at x=" + x);
    }

    @Test
    void theSameCostDoesNotBlockTheOnlyWay() {
        world.fill(new Box(new Cell(-1, 60, 0), new Cell(12, 63, 0)), STONE);
        Map<Long, Double> costs = Map.of(RoutePlanner.key(5, 64, 0), 40.0);
        PlanRequests.PlanInput base = input(ORIGIN, new Cell(10, 64, 0), WalkRules.OPEN, Inventory.empty(36));
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(base.reader(), ORIGIN, base.target(), WalkRules.OPEN,
            base.abilities(), Condition.STILL, Set.of(), List.of(), costs, Set.of());
        RoutePlanner.Result r = plan(in);
        assertEquals("reached", r.status());
        assertTrue(passesThrough(r, 5, 0));
    }

    @Test
    void aGoalBeyondUnloadedCellsEndsAtTheLoadedEdgeAsASegment() {
        flatFloor(-2, 12, -3, 3);
        for (int x = 13; x <= 30; x++) for (int y = 50; y <= 75; y++) for (int z = -8; z <= 8; z++) world.unload(new Cell(x, y, z));
        RoutePlanner.Result r = plan(input(ORIGIN, new Cell(25, 64, 0), WalkRules.OPEN, Inventory.empty(36)));
        assertEquals("segment", r.status());
        assertTrue(r.route().get(r.route().size() - 1).x() > 8, "the segment runs toward the unloaded edge");
    }

    @Test
    void excludedEdgesAreNotUsed() {
        flatFloor(-2, 8, -2, 2);
        Node a = ORIGIN, b = new Node(1, 64, 0);
        PlanRequests.PlanInput base = input(ORIGIN, new Cell(4, 64, 0), WalkRules.OPEN, Inventory.empty(36));
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(base.reader(), ORIGIN, base.target(), WalkRules.OPEN,
            base.abilities(), Condition.STILL, Set.of(List.of(a, b)), List.of(), Map.of(), Set.of());
        RoutePlanner.Result r = plan(in);
        assertEquals("reached", r.status());
        assertFalse(r.route().size() > 1 && r.route().get(1).equals(b));
    }

    @Test
    void rememberedEdgesArePricedNotBanned() {
        flatFloor(-2, 8, 0, 0);
        Node b = new Node(1, 64, 0);
        PlanRequests.PlanInput base = input(ORIGIN, new Cell(4, 64, 0), WalkRules.OPEN, Inventory.empty(36));
        PlanRequests.PlanInput priced = new PlanRequests.PlanInput(base.reader(), ORIGIN, base.target(), WalkRules.OPEN,
            base.abilities(), base.body(), Set.of(), List.of(), Map.of(), Set.of(), base.ends(), Map.of(List.of(ORIGIN, b), 40.0));
        RoutePlanner.Result plain = plan(base), r = plan(priced);
        assertEquals("reached", r.status(), "the only way is still a way");
        assertEquals(plain.cost() + 40, r.cost(), 1e-6);
    }

    @Test
    void sprintingNeedsFoodAboveSix() {
        world.fill(new Box(new Cell(-1, 60, 0), new Cell(3, 63, 0)), STONE);
        world.fill(new Box(new Cell(6, 60, 0), new Cell(10, 63, 0)), STONE);
        Cell goal = new Cell(8, 64, 0);
        Condition hungry = FakeBody.with(Condition.STILL, 20, 6);
        // A two-block gap needs a sprint jump: only the fed body can plan it.
        assertEquals("reached", plan(input(ORIGIN, goal, WalkRules.OPEN, Inventory.empty(36))).status());
        assertFalse("reached".equals(plan(input(ORIGIN, Goal.near(goal, 0), WalkRules.OPEN, Inventory.empty(36), hungry)).status()));
    }

    @Test
    void aRegionIsOnePlanThatEndsAtItsFirstStance() {
        flatFloor(-2, 14, -4, 4);
        Goal.Near region = Goal.near(new Cell(10, 65, 0), 3);
        RoutePlanner.Result r = plan(input(ORIGIN, region, WalkRules.OPEN, Inventory.empty(36), Condition.STILL));
        assertEquals("reached", r.status());
        Node end = r.route().get(r.route().size() - 1);
        assertTrue(region.contains(new Cell(end.x(), (int) end.y(), end.z())), end.toString());
        assertTrue(end.x() < 10, "not walked on to the centre: " + end);
    }
}
