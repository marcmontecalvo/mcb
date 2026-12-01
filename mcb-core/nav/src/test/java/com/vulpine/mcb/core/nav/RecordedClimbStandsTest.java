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
import java.util.SortedMap;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** The recorded climb (see RecordedClimbTest) to three of its stands: one search for all against one for each. */
class RecordedClimbStandsTest {
    private static final RecordedTerrain CAVE = RecordedTerrain.load("iron-xray-climb");
    private static final List<Cell> STANDS = List.of(new Cell(88, 55, -60), new Cell(85, 55, -60), new Cell(87, 55, -60));
    private static final Inventory PACK = new Inventory(Map.of("minecraft:stone_pickaxe", 3, "minecraft:dirt", 31,
        "minecraft:stone_shovel", 1, "minecraft:stone_axe", 1, "minecraft:cobblestone", 112), 20);

    private static RoutePlanner.Result search(Goal.Near goal, SortedMap<Cell, Double> ends) {
        PlanRequests.Built built = PlanRequests.build(new PlanRequests.PlanInput(CAVE, new Node(66, 25, -58), goal, WalkRules.OPEN,
            Abilities.of(ReachFixtures.blocks(), PACK, Map.of()), FakeBody.with(Condition.STILL, 18.666664, 19), Set.of(),
            List.of(), Map.of(), Set.of(), ends));
        return built.planner().advance(built.nodeLimit(), Long.MAX_VALUE);
    }

    @Test
    void oneSearchOverAllTheStandsCostsNoMoreThanTheCheapestOfThem() {
        SortedMap<Cell, Double> ends = new TreeMap<>();
        int apart = 0;
        double cheapest = Double.POSITIVE_INFINITY;
        for (Cell c : STANDS) {
            ends.put(c, 0.0);
            RoutePlanner.Result one = search(Goal.near(c, 0), new TreeMap<>());
            RoutePlanner.Result asSet = search(Goal.near(c, 0), new TreeMap<>(Map.of(c, 0.0)));
            assertEquals(one.route(), asSet.route(), "a set of one is the goal itself");
            assertEquals(one.expanded(), asSet.expanded());
            assertEquals(one.cost(), asSet.cost());
            apart += one.expanded();
            cheapest = Math.min(cheapest, one.cost());
        }
        RoutePlanner.Result all = search(Goal.near(STANDS.getFirst(), 0), ends);
        assertEquals("reached", all.status());
        assertTrue(all.expanded() < apart, all.expanded() + " of " + apart);
        assertTrue(all.cost() <= cheapest * 1.05, all.cost() + " against " + cheapest);
        assertTrue(all.cost() <= 3391.3, "cost " + all.cost());
        assertTrue(all.expanded() <= 100, "expanded " + all.expanded());
    }
}
