package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** Every stand of a goal at once: those standable now, and those a walk could dig out. */
class StandSearchTest {
    private static final String STONE = "minecraft:stone", DIRT = "minecraft:dirt", ORE = "minecraft:iron_ore", AIR = "minecraft:air";
    private static final Cell BURIED = new Cell(0, 60, 0);

    private static MemoryWorld plain() {
        return new MemoryWorld().fill(new Box(new Cell(-20, 50, -20), new Cell(20, 63, 20)), STONE)
            .fill(new Box(new Cell(-20, 64, -20), new Cell(20, 75, 20)), AIR);
    }

    private static MemoryWorld rock() {
        return new MemoryWorld().fill(new Box(new Cell(-20, 40, -20), new Cell(20, 80, 20)), STONE).set(BURIED, ORE);
    }

    private static CutRule cuts(MemoryWorld w, Set<Cell> kept) {
        var keys = new HashSet<Long>();
        for (Cell c : kept) keys.add(RoutePlanner.key(c.x(), c.y(), c.z()));
        var facts = ReachFixtures.world(w);
        return new CutRule((x, y, z) -> facts.routeFacts(new Cell(x, y, z)),
            new RoutePlanner.EditPolicy(true, Map.of(STONE, 20.0, DIRT, 10.0, ORE, 30.0), Map.of(), false, false, false, 3, 64, 64, 0,
                keys, Set.of(), STONE, List.of(STONE), Map.of(), 0));
    }

    private static SortedMap<Cell, Stand> carved(MemoryWorld w, Goal goal, Cell... kept) {
        return new Spots(ReachFixtures.world(w)).stands(goal, Set.of(), cuts(w, Set.of(kept)));
    }

    private static SortedMap<Cell, Stand> plain(MemoryWorld w, Goal goal) {
        return new Spots(ReachFixtures.world(w)).stands(goal, Set.of(), null);
    }

    @Test
    void plainStandsOfOneTargetAreTheOnesTheSpotSearchFinds() {
        var w = plain().set(new Cell(0, 64, 0), ORE).set(new Cell(2, 64, 0), STONE);
        for (Goal.Reach goal : List.of(Goal.reachToBreak(new Cell(0, 64, 0)), Goal.reachToUse(new Cell(0, 64, 0), Set.of(new Cell(1, 64, 0))),
            Goal.reachToBreak(new Cell(0, 64, 0)).within(2), Goal.reachToPlace(new Cell(4, 64, 4), STONE))) {
            var found = new Spots(ReachFixtures.world(w)).find(SpotRequest.of(goal, new Cell(5, 64, 5)));
            var stands = plain(w, goal);
            assertEquals(new TreeSet<>(found.stream().map(Spot::stand).toList()), stands.keySet(), goal.toString());
            for (Stand s : stands.values()) {
                assertEquals(Set.of(goal.target()), s.targets());
                assertFalse(s.carved());
            }
        }
    }

    @Test
    void aBuriedTargetHasNoPlainStandAndCarvedOnesBesideIt() {
        assertTrue(plain(rock(), Goal.reachToBreak(BURIED)).isEmpty());
        var stands = carved(rock(), Goal.reachToBreak(BURIED), BURIED);
        assertTrue(stands.containsKey(new Cell(1, 60, 0)), "feet beside it");
        assertTrue(stands.containsKey(new Cell(1, 59, 0)), "head beside it");
        assertTrue(stands.containsKey(new Cell(0, 61, 0)), "on it");
        assertTrue(stands.containsKey(new Cell(0, 58, 0)), "under it");
        assertEquals(10, stands.size(), stands.keySet().toString());
        for (var s : stands.values()) {
            assertTrue(s.carved());
            assertEquals(0, s.cost(), "nothing is cut that the step into the stand does not cut");
        }
        var world = ReachFixtures.world(rock());
        stands.forEach((c, s) -> assertTrue(new Spots(world.with(Map.of(c, AIR, c.offset(0, 1, 0), AIR)))
            .arrived(pose(c), Goal.reachToBreak(BURIED), Set.of()).ok(), c.text()));
    }

    private static Pose pose(Cell c) {
        return new Pose(c.x() + 0.5, c.y(), c.z() + 0.5, 0, 0, true);
    }

    @Test
    void aCarvedStandIsFlooredUnprotectedDryAndNoTargetItself() {
        Cell kept = new Cell(1, 61, 0), wet = new Cell(-2, 60, 0);
        var w = rock().set(wet, "minecraft:water").set(new Cell(0, 59, 1), AIR).set(new Cell(0, 58, 1), AIR);
        var stands = carved(w, Goal.reachToBreak(BURIED), BURIED, kept);
        assertFalse(stands.containsKey(new Cell(1, 60, 0)), "its head cell is kept");
        assertFalse(stands.containsKey(new Cell(-1, 60, 0)), "water would flow in");
        assertFalse(stands.containsKey(new Cell(0, 60, 1)), "no floor");
        assertTrue(stands.containsKey(new Cell(0, 60, -1)));
        Cell other = new Cell(0, 60, -1);
        var two = carved(rock().set(other, ORE), Goal.reachToBreakAny(Set.of(BURIED, other)), BURIED, other);
        assertFalse(two.containsKey(other), "a target is not dug away for a stand");
        assertEquals(Set.of(BURIED), two.get(new Cell(0, 60, 1)).targets());
        assertEquals(Set.of(other), two.get(new Cell(0, 60, -2)).targets());
    }

    @Test
    void stoneUnderDirtOnAPlainIsStoodOnFromAPit() {
        var w = plain().fill(new Box(new Cell(-20, 61, -20), new Cell(20, 63, 20)), DIRT);
        var stands = carved(w, Goal.reachToBreak(BURIED), BURIED);
        assertTrue(plain(w, Goal.reachToBreak(BURIED)).isEmpty());
        assertTrue(stands.containsKey(new Cell(0, 61, 0)));
    }

    @Test
    void acrossOpenSpaceOnlyForATargetWithNoStandBesideIt() {
        // An ore in a wall of kept blocks over lava: the rock across the gap can be hollowed out.
        var w = rock();
        for (int y = 58; y <= 62; y++) for (int x = 1; x <= 2; x++) w.set(new Cell(x, y, 0), y == 58 ? "minecraft:lava" : AIR);
        var kept = new HashSet<Cell>();
        for (int x = -4; x <= 0; x++) for (int y = 55; y <= 66; y++) for (int z = -4; z <= 4; z++) kept.add(new Cell(x, y, z));
        var across = carved(w, Goal.reachToBreak(BURIED), kept.toArray(new Cell[0]));
        assertTrue(across.containsKey(new Cell(3, 60, 0)), across.keySet().toString());
        var beside = carved(w, Goal.reachToBreak(BURIED), BURIED);
        assertFalse(beside.isEmpty());
        assertFalse(beside.containsKey(new Cell(3, 60, 0)), "a stand beside it will do");
    }

    @Test
    void nothingIsCarvedForAPlaceNorWithoutACutRule() {
        assertTrue(carved(rock(), Goal.reachToPlace(BURIED.offset(3, 0, 0), STONE)).isEmpty());
        assertTrue(plain(rock(), Goal.reachToUse(BURIED)).isEmpty());
        assertFalse(carved(rock(), Goal.reachToUse(BURIED), BURIED).isEmpty());
    }

    @Test
    void aStandServesEveryTargetItReaches() {
        Cell a = new Cell(0, 64, 0), b = new Cell(0, 64, 2), far = new Cell(15, 64, 15);
        var w = plain().set(a, ORE).set(b, ORE).set(far, ORE);
        var stands = plain(w, Goal.reachToBreakAny(Set.of(a, b, far)));
        assertEquals(Set.of(a, b), stands.get(new Cell(2, 64, 1)).targets());
        assertEquals(Set.of(far), stands.get(new Cell(14, 64, 15)).targets());
        // As one search per target says.
        for (Cell t : List.of(a, b, far)) for (Cell c : plain(w, Goal.reachToBreak(t)).keySet()) assertTrue(stands.get(c).targets().contains(t));
    }

    @Test
    void targetsThatAreGoneOrUnknownAreNone() {
        Cell gone = new Cell(0, 64, 0), there = new Cell(3, 64, 0);
        var w = plain().set(there, ORE);
        var stands = plain(w, Goal.reachToBreakAny(Set.of(gone, there, new Cell(500, 64, 500))));
        for (Stand s : stands.values()) assertEquals(Set.of(there), s.targets());
    }

    @Test
    void avoidedAndOccupiedCellsAreNoStands() {
        Cell t = new Cell(0, 64, 0), avoided = new Cell(1, 64, 0), occupied = new Cell(-1, 64, 0);
        var w = plain().set(t, ORE);
        var stands = new Spots(ReachFixtures.world(w)).stands(Goal.reachToBreakAny(Set.of(t), Set.of(avoided)), Set.of(occupied), cuts(w, Set.of(t)));
        assertFalse(stands.containsKey(avoided));
        assertFalse(stands.containsKey(occupied));
        assertTrue(stands.containsKey(new Cell(0, 64, 1)));
    }

    @Test
    void aPlaceFromTheExactCentreOnlyCostsExtra() {
        var seen = new HashSet<Boolean>();
        for (double distance = 1.8; distance < 3; distance += 0.1) {
            var goal = Goal.reachToPlace(new Cell(0, 64, 0), STONE).within(distance);
            var stands = plain(plain(), goal);
            for (Spot s : new Spots(ReachFixtures.world(plain()), distance).find(SpotRequest.of(goal, new Cell(5, 64, 5)))) {
                seen.add(s.sound());
                assertEquals(s.sound() ? 0 : Stand.AWKWARD, stands.get(s.stand()).cost(), s.toString());
            }
        }
        assertEquals(Set.of(true, false), seen);
    }

    @Test
    void sixtyFourTargetsAreOneQuickSearch() {
        // Ore scattered in rock under a plain: nearly all buried, the tick that plans a walk pays for this once.
        var w = plain();
        var targets = new HashSet<Cell>();
        for (int i = 0; i < 64; i++) targets.add(new Cell(i % 8 * 4 - 14, 63 - i % 5 * 2, i / 8 * 4 - 14));
        for (Cell t : targets) w.set(t, ORE);
        assertEquals(64, targets.size());
        for (int i = 0; i < 3; i++) carved(w, Goal.reachToBreakAny(targets), targets.toArray(new Cell[0]));
        long from = System.nanoTime();
        var stands = carved(w, Goal.reachToBreakAny(targets), targets.toArray(new Cell[0]));
        long ms = (System.nanoTime() - from) / 1_000_000;
        System.out.println("64 targets: " + stands.size() + " stands in " + ms + " ms");
        var all = new HashSet<Cell>();
        for (Stand s : stands.values()) all.addAll(s.targets());
        assertEquals(targets, all);
    }

    @Test
    void refusalsAreCountedOverAllTargets() {
        var spots = new Spots(ReachFixtures.world(rock()));
        var one = spots.refusals(Goal.reachToBreak(BURIED), Set.of());
        assertEquals(spots.refusals(SpotRequest.of(Goal.reachToBreak(BURIED), BURIED)), one);
        var any = spots.refusals(Goal.reachToBreakAny(Set.of(BURIED, BURIED.offset(9, 0, 0))), Set.of());
        assertTrue(any.get("unstandable") > one.get("unstandable"));
    }

    @Test
    void theArrivedBodyServesWhatItCanReachFromItsRealPose() {
        Cell a = new Cell(0, 64, 0), b = new Cell(0, 64, 2), far = new Cell(15, 64, 15);
        var spots = new Spots(ReachFixtures.world(plain().set(a, ORE).set(b, ORE).set(far, ORE)));
        var goal = Goal.reachToBreakAny(Set.of(a, b, far));
        assertEquals(Set.of(a, b), spots.served(pose(new Cell(2, 64, 1)), goal));
        assertEquals(Set.of(), spots.served(pose(new Cell(8, 64, 8)), goal));
        assertEquals(Set.of(a), spots.served(pose(new Cell(1, 64, 0)), Goal.reachToBreak(a)));
    }

    @Test
    void onlyReachGoalsHaveStands() {
        assertThrows(IllegalArgumentException.class, () -> plain(plain(), Goal.near(BURIED, 2)));
    }

    @Test
    void aFloatingTargetOffersPillarStandsWhenPlaceableOverGround() {
        Cell chest = new Cell(0, 74, 0);
        for (boolean blockedTop : new boolean[] {false, true}) {
            var w = plain().set(chest, "minecraft:chest");
            if (blockedTop) w.set(chest.offset(0, 1, 0), STONE);
            var stands = new Spots(ReachFixtures.world(w))
                .stands(Goal.reachToUse(chest), Set.of(), cuts(w, Set.of(chest)), c -> true);
            assertFalse(stands.isEmpty(), "blockedTop=" + blockedTop);
            // Must include side pillar stands (not just chest top), e.g., within reach below chest
            assertTrue(stands.keySet().stream().anyMatch(s -> !s.equals(chest.offset(0, 1, 0)) && s.y() < 74),
                "expected pillar stands for blockedTop=" + blockedTop + ", got " + stands.keySet());
            var world = ReachFixtures.world(w);
            for (var e : stands.entrySet()) {
                Cell s = e.getKey();
                if (s.equals(chest.offset(0, 1, 0))) continue;
                assertTrue(e.getValue().carved(), "pillar stand marked carved: " + s);
                assertEquals(0, e.getValue().cost());
                var withFloor = world.with(Map.of(s.offset(0, -1, 0), STONE));
                assertTrue(new Spots(withFloor).arrived(pose(s), Goal.reachToUse(chest), Set.of()).ok(),
                    "pillar stand must reach target once floored: " + s);
            }
        }
    }

    @Test
    void aFloatingTargetOverVoidOrProtectedColumnOffersNoPillarStands() {
        Cell chest = new Cell(0, 74, 0);
        // Over void (no floor anywhere below) with blocked top
        var overVoid = new MemoryWorld().set(chest, "minecraft:chest").set(chest.offset(0, 1, 0), STONE);
        var voidStands = new Spots(ReachFixtures.world(overVoid))
            .stands(Goal.reachToUse(chest), Set.of(), cuts(overVoid, Set.of(chest)), c -> true);
        assertTrue(voidStands.isEmpty(), "expected no stands over void: " + voidStands.keySet());
        // Over ground, but column is not placeable
        var w = plain().set(chest, "minecraft:chest").set(chest.offset(0, 1, 0), STONE);
        var noPlaceStands = new Spots(ReachFixtures.world(w))
            .stands(Goal.reachToUse(chest), Set.of(), cuts(w, Set.of(chest)), c -> false);
        assertTrue(noPlaceStands.isEmpty(), "expected no stands when not placeable: " + noPlaceStands.keySet());
    }

    @Test
    void aGroundedTargetDoesNotAddPillarStands() {
        Cell chest = new Cell(0, 64, 0);
        var w = plain().set(chest, "minecraft:chest");
        var spots = new Spots(ReachFixtures.world(w));
        var without = spots.stands(Goal.reachToUse(chest), Set.of(), cuts(w, Set.of(chest)), null);
        var with = spots.stands(Goal.reachToUse(chest), Set.of(), cuts(w, Set.of(chest)), c -> true);
        assertEquals(without, with);
    }

    @Test
    void submergedChestAndLidBlockerOfferSwimmableStands() {
        Cell chest = new Cell(0, 58, 0);
        Cell lid = new Cell(0, 59, 0);
        var w = new MemoryWorld()
            .fill(new Box(new Cell(-8, 56, -8), new Cell(8, 56, 8)), STONE)
            .fill(new Box(new Cell(-8, 57, -8), new Cell(8, 63, 8)), "minecraft:water")
            .fill(new Box(new Cell(-8, 64, -8), new Cell(8, 68, 8)), AIR)
            .set(chest, "minecraft:chest[facing=north,type=single,waterlogged=true]");
        var useStands = plain(w, Goal.reachToUse(chest));
        assertFalse(useStands.isEmpty(), "waterlogged underwater chest must offer swimmable stands");
        assertTrue(useStands.containsKey(new Cell(1, 58, 0)), "adjacent deep cell should be offered");
        for (var e : useStands.entrySet()) {
            Stand s = e.getValue();
            assertFalse(s.carved(), "natural water stands are not carved: " + e.getKey());
            boolean headWet = "minecraft:water".equals(w.state(e.getKey().offset(0, 1, 0)));
            assertEquals(headWet ? Stand.UNDERWATER : 0.0, s.cost(), "stand " + e.getKey());
        }
        // Submerged chest with solid dirt on top offers swimmable BREAK stands for the lid too.
        w.set(lid, DIRT);
        var breakLidStands = plain(w, Goal.reachToBreak(lid));
        assertFalse(breakLidStands.isEmpty());
        assertEquals(Stand.UNDERWATER, breakLidStands.get(new Cell(1, 59, 0)).cost());
        assertFalse(breakLidStands.get(new Cell(1, 59, 0)).carved());
    }

    @Test
    void dryTargetNearPondDoesNotAddSwimmableStandsAndBedrockSealedAndPlaceAreHandled() {
        Cell dryChest = new Cell(0, 64, 0);
        var nearPond = plain()
            .fill(new Box(new Cell(2, 60, -2), new Cell(5, 63, 2)), "minecraft:water")
            .set(dryChest, "minecraft:chest[facing=west,type=single,waterlogged=false]");
        var dryStands = plain(nearPond, Goal.reachToUse(dryChest));
        assertFalse(dryStands.isEmpty());
        assertFalse(dryStands.containsKey(new Cell(2, 61, 0)), "dry target must not add deep pond stands");
        assertTrue(dryStands.values().stream().noneMatch(s -> s.cost() == Stand.UNDERWATER));

        // Bedrock-sealed underwater chest offers no stands.
        Cell sealed = new Cell(0, 58, 0);
        var sealedWorld = new MemoryWorld()
            .fill(new Box(new Cell(-6, 56, -6), new Cell(6, 63, 6)), "minecraft:water")
            .fill(new Box(new Cell(-6, 64, -6), new Cell(6, 68, 6)), AIR)
            .set(sealed, "minecraft:chest[facing=north,type=single,waterlogged=false]")
            .set(sealed.offset(1, 0, 0), "minecraft:bedrock")
            .set(sealed.offset(-1, 0, 0), "minecraft:bedrock")
            .set(sealed.offset(0, 1, 0), "minecraft:bedrock")
            .set(sealed.offset(0, -1, 0), "minecraft:bedrock")
            .set(sealed.offset(0, 0, 1), "minecraft:bedrock")
            .set(sealed.offset(0, 0, -1), "minecraft:bedrock");
        assertTrue(plain(sealedWorld, Goal.reachToUse(sealed)).isEmpty());

        // PLACE does not use deep water stands.
        assertTrue(plain(sealedWorld, Goal.reachToPlace(new Cell(3, 59, 0), STONE)).isEmpty());
    }
}
