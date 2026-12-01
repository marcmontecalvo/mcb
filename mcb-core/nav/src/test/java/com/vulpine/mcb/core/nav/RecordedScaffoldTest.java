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
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The walks of the scaffold course (run 20261201T054338963199Z, leg "1 up") and the scaffold challenges (run
 * 20261201T054359288414Z) as asked: terrain, protected cells, start and pack. The dig estimate let a body step up onto
 * a block placed beside it in mid-air, which no edit can place, so the course tower went up one column short of its
 * goal (6 scaffolding for 5) and the climb one short of its ledge (5 for 4).
 */
class RecordedScaffoldTest {
    private static final Node SPAWN = new Node(990, 80, 988);

    record Walk(String name, Node start, Cell goal, boolean noFallDamage, Map<String, Integer> pack, int places, int expanded) {
        @Override public String toString() { return name; }
    }

    private static Walk challenge(String name, Cell goal, int scaffolding, int places, int expanded) {
        return new Walk(name, SPAWN, goal, true, Map.of("minecraft:scaffolding", scaffolding), places, expanded);
    }

    static Stream<Walk> walks() {
        return Stream.of(
            new Walk("course-up", new Node(983, 80, 988), new Cell(992, 85, 988), false, Map.of("minecraft:scaffolding", 64,
                "minecraft:dirt", 64, "minecraft:iron_pickaxe", 1, "minecraft:iron_axe", 1, "minecraft:iron_shovel", 1), 5, 30),
            challenge("climb", new Cell(993, 85, 988), 16, 4, 30),
            challenge("reach-out", new Cell(995, 82, 988), 16, 6, 30),
            challenge("bridge", new Cell(997, 80, 988), 8, 6, 60),
            // Four, not five: off the last scaffolding's foot the island is one diagonal step away.
            challenge("bridge-l", new Cell(994, 80, 985), 7, 4, 60),
            challenge("bridge-u", new Cell(994, 80, 988), 8, 6, 60));
    }

    private static RoutePlanner.Result search(Walk w, double weight, int cap) {
        RecordedTerrain terrain = RecordedTerrain.load("scaffold-" + w.name());
        WalkRules rules = WalkRules.OPEN.withProtected(terrain.kept());
        Abilities abilities = Abilities.of(ReachFixtures.blocks(), new Inventory(w.pack(), 20), Map.of());
        PlanRequests.Built built = PlanRequests.build(new PlanRequests.PlanInput(terrain, w.start(), Goal.near(w.goal(), 0),
            w.noFallDamage() ? rules.withNoFallDamage() : rules, abilities, FakeBody.with(Condition.STILL, 20, 20), Set.of(),
            List.of(), Map.of(), Set.of(), new TreeMap<>(Map.of(w.goal(), 0.0))));
        if (weight > 0) built.planner().withPolicy(true, true, true, true, true, weight);
        return built.planner().advance(cap, Long.MAX_VALUE);
    }

    @ParameterizedTest
    @MethodSource("walks")
    void theWalkIsTheCheapestThereIs(Walk w) {
        RoutePlanner.Result r = search(w, 0, 10_000);
        assertEquals("reached", r.status());
        RoutePlanner.Result cheapest = search(w, 1e-6, 20_000);  // next to no estimate: every cheaper node is looked at
        assertEquals("reached", cheapest.status());
        assertEquals(cheapest.cost(), r.cost(), 1e-6, () -> r.route() + " against " + cheapest.route());
        assertEquals(w.places(), r.steps().stream().mapToInt(e -> e.places().size()).sum());
        assertTrue(r.expanded() <= w.expanded(), () -> "expanded " + r.expanded());
    }
}
