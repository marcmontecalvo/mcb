package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Run 20261201T013615057221Z, plans 210-238: from a cave at y 25 to the surface at y 55, with 196 blocks to place and
 * stone pickaxes to dig. Each of the 29 searches spent its 10000 nodes and ended on a 9 block route, and the body stood
 * 191 s: the estimate priced the climb as a swim up the lake beside the cave and a jump up an open shaft.
 */
class RecordedClimbTest {
    private static final RecordedTerrain CAVE = RecordedTerrain.load("iron-xray-climb");
    private static final Node START = new Node(66, 25, -58);
    private static final Inventory PACK = new Inventory(Map.of("minecraft:stone_pickaxe", 3, "minecraft:dirt", 31,
        "minecraft:stone_shovel", 1, "minecraft:stone_axe", 1, "minecraft:acacia_log", 22, "minecraft:cobblestone", 112,
        "minecraft:granite", 12, "minecraft:diorite", 17, "minecraft:acacia_planks", 2, "minecraft:stick", 4), 20);

    /**
     * The caps are of the honest route: a cell an earlier step cut is open for the steps after it, so no step stands on
     * one (the old caps, 100 nodes at about 3400, were of a route that did). The weight-1 routes cost 3292, 3934, 3491
     * and 3283 before that. With an estimate that stood in mid-air the search took 1,600 to
     * 3,000 nodes to 4207, 4155, 4446 and 4198, or 1,000 dearer each (ea04c81). Enabling 3D diving adds ~450-750
     * honest underwater nodes in the flooded cave (y 4..19) below the start without changing route costs.
     */
    record Climb(Goal.Near goal, double cost, int expanded) { }

    static Stream<Climb> asked() {
        return Stream.of(new Climb(Goal.near(new Cell(88, 55, -60), 0), 5416, 4800),
            new Climb(Goal.near(new Cell(85, 55, -60), 0), 9220, 6600),
            new Climb(Goal.near(new Cell(87, 55, -60), 0), 5664, 5400),
            new Climb(Goal.near(new Cell(88, 55, -60), 3, 1), 5406, 4800));
    }

    @ParameterizedTest
    @MethodSource("asked")
    void aClimbOutOfTheCaveIsFoundWithinTheSearchCap(Climb climb) {
        Goal.Near goal = climb.goal();
        Abilities abilities = Abilities.of(ReachFixtures.blocks(), PACK, Map.of());
        PlanRequests.Built built = PlanRequests.build(new PlanRequests.PlanInput(CAVE, START, goal, WalkRules.OPEN, abilities,
            FakeBody.with(Condition.STILL, 18.666664, 19), Set.of(), List.of(), Map.of(), Set.of()));
        assertEquals(196, built.placeSupply());
        assertEquals(10_000, built.nodeLimit());
        RoutePlanner.Result r = built.planner().advance(built.nodeLimit(), Long.MAX_VALUE);
        assertEquals("reached", r.status(), () -> "expanded " + r.expanded() + ", route " + r.route());
        assertTrue(r.expanded() <= climb.expanded(), () -> "expanded " + r.expanded());
        assertTrue(r.cost() <= climb.cost(), () -> "cost " + r.cost() + ", route " + r.route());
        assertTrue(goal.contains(new Cell(r.route().getLast().x(), (int) r.route().getLast().y(), r.route().getLast().z())));
    }
}
