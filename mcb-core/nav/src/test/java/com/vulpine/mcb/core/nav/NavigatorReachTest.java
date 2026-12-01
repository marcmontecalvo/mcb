package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.Spots;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** The navigator with the reach unit's own stands: buried blocks, many targets, long ways and walks that cannot be. */
class NavigatorReachTest {
    private static final String STONE = "minecraft:stone", DIRT = "minecraft:dirt", BEDROCK = "minecraft:bedrock", ORE = "minecraft:iron_ore";
    private static final Inventory PACK = new Inventory(Map.of("minecraft:iron_pickaxe", 1, "minecraft:cobblestone", 128), 30);

    private static NavRig rig() {
        NavRig rig = NavRig.reaching();
        rig.body.inventory(PACK);
        return rig;
    }

    private static void fill(NavRig rig, int x0, int y0, int z0, int x1, int y1, int z1, String state) {
        rig.world.fill(new Box(new Cell(x0, y0, z0), new Cell(x1, y1, z1)), state);
    }

    private static Set<Cell> served(NavRig rig, Goal goal) {
        return new Spots(ReachFixtures.world(rig.world)).served(rig.pose(), goal);
    }

    private static void assertServes(NavRig rig, GoToAction walk, Goal goal) {
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(walk.outcome().targets().isEmpty());
        assertEquals(served(rig, goal), walk.outcome().targets());
    }

    @Test
    void ironSealedInRockIsReachedByDiggingAStandToItAndLeftForTheCaller() {
        NavRig rig = rig();
        fill(rig, -8, 50, -8, 24, 63, 8, STONE);
        Cell iron = new Cell(12, 56, 0);
        rig.block(12, 56, 0, ORE);
        Goal goal = Goal.reachToBreak(iron);
        GoToAction walk = rig.goTo(goal);
        rig.run(walk, 2000);
        assertServes(rig, walk, goal);
        assertEquals(ORE, rig.world.state(iron));
        assertFalse(walk.outcome().broken().isEmpty());
        assertTrue(rig.expanded() < 10_000, "expanded " + rig.expanded());
        assertEquals(1, walk.outcome().plans());
    }

    @Test
    void stoneUnderDirtOnAPlainIsReached() {
        NavRig rig = rig();
        fill(rig, -8, 61, -8, 24, 63, 8, DIRT);
        fill(rig, -8, 56, -8, 24, 60, 8, STONE);
        Goal goal = Goal.reachToBreak(new Cell(10, 60, 0));
        GoToAction walk = rig.goTo(goal);
        rig.run(walk, 1000);
        assertServes(rig, walk, goal);
        assertTrue(walk.outcome().broken().values().stream().allMatch(DIRT::equals), walk.outcome().broken().toString());
    }

    @Test
    void aBlockWhoseOnlyCoverIsProtectedHasNoStand() {
        NavRig rig = rig();
        fill(rig, -8, 50, -8, 24, 63, 8, STONE);
        Cell iron = new Cell(12, 56, 0);
        rig.block(12, 56, 0, ORE);
        var cover = new HashSet<Cell>();
        for (int x = 11; x <= 13; x++) for (int y = 55; y <= 57; y++) for (int z = -1; z <= 1; z++) cover.add(new Cell(x, y, z));
        GoToAction walk = rig.goTo(Goal.reachToBreak(iron), WalkRules.OPEN.withProtected(cover));
        rig.run(walk, 400);
        assertEquals(GoToAction.NO_SPOT, walk.reason(), walk.detail());
    }

    /** A 3x3 bedrock cell with an ore in its floor middle wall: it has stands, and no way in. */
    private static Cell vault(NavRig rig, int x, int z) {
        fill(rig, x - 2, 63, z - 2, x + 2, 67, z + 2, BEDROCK);
        fill(rig, x - 1, 64, z - 1, x + 1, 66, z + 1, "minecraft:air");
        rig.block(x, 65, z, ORE);
        return new Cell(x, 65, z);
    }

    @Test
    void ofThirtyTargetsTheOneThatCanBeReachedIsFoundInOneSearch() {
        NavRig rig = rig();
        fill(rig, -10, 63, -10, 70, 63, 40, STONE);
        var targets = new TreeSet<Cell>();
        for (int i = 0; i < 29; i++) targets.add(vault(rig, 6 + i % 6 * 6, i / 6 * 6));
        Cell open = new Cell(50, 65, 30);
        rig.block(50, 65, 30, ORE);
        targets.add(open);
        assertEquals(30, targets.size());
        Goal goal = Goal.reachToBreakAny(targets);
        GoToAction walk = rig.goTo(goal);
        rig.run(walk, 1000);
        assertServes(rig, walk, goal);
        assertEquals(Set.of(open), walk.outcome().targets());
        assertTrue(rig.expanded() < 10_000, "expanded " + rig.expanded());
        assertEquals(1, walk.outcome().plans());
    }

    @Test
    void aBlockInABedrockBoxEndsUnreachableAfterABoundedWalk() {
        NavRig rig = rig();
        fill(rig, -40, 63, -40, 40, 63, 40, STONE);
        Cell ore = vault(rig, 20, 0);
        GoToAction walk = rig.goTo(Goal.reachToBreak(ore));
        int ticks = rig.run(walk, 4000);
        assertEquals(GoToAction.UNREACHABLE, walk.reason(), walk.detail());
        assertTrue(ticks <= 400, "ticks " + ticks + " " + rig.events);
    }

    @Test
    void aBodyInABedrockBoxEndsAtOnce() {
        NavRig rig = rig();
        fill(rig, -40, 63, -40, 40, 63, 40, STONE);
        fill(rig, -2, 63, -2, 2, 67, 2, BEDROCK);
        fill(rig, -1, 64, -1, 1, 66, 1, "minecraft:air");
        rig.block(20, 65, 0, ORE);
        GoToAction walk = rig.goTo(Goal.reachToBreak(new Cell(20, 65, 0)));
        int ticks = rig.run(walk, 4000);
        assertEquals(GoToAction.UNREACHABLE, walk.reason(), walk.detail());
        assertEquals("unreachable", walk.outcome().lastPlan());
        assertTrue(ticks <= 3, "ticks " + ticks);
    }

    @Test
    void aClimbTooLongForOneSearchIsWalkedInSeveralPartialRoutes() {
        NavRig rig = rig();
        fill(rig, -10, 20, -24, 130, 84, 24, STONE);
        fill(rig, 0, 25, -3, 8, 28, 3, "minecraft:air");
        fill(rig, 108, 70, -3, 112, 73, 3, "minecraft:air");
        rig.body.at(0.5, 25, 0.5);
        GoToAction walk = rig.goTo(NavRig.standOn(110, 70, 0));
        int ticks = rig.run(walk, 6000);
        assertEquals(Action.Status.DONE, walk.status(), () -> walk.detail() + "\n" + rig.named("partial_route") + rig.named("plan_finished"));
        assertTrue(rig.count("partial_route") >= 2, () -> "partial routes " + rig.named("plan_finished"));
        assertTrue(ticks < 6000);
    }

    @Test
    void twoBodiesWithTheSameGoalTakeDifferentStands() {
        MemoryWorld world = new MemoryWorld();
        ClaimTable claims = new ClaimTable();
        NavRig one = NavRig.reaching("one", world, claims), two = NavRig.reaching("two", world, claims);
        fill(one, -10, 63, -10, 40, 63, 10, STONE);
        one.block(20, 65, 0, ORE).block(23, 65, 2, ORE);
        one.body.inventory(PACK);
        two.body.inventory(PACK);
        two.body.at(0.5, 64, 2.5);
        Goal goal = Goal.reachToBreakAny(Set.of(new Cell(20, 65, 0), new Cell(23, 65, 2)));
        GoToAction first = one.goTo(goal), second = two.goTo(goal);
        for (int i = 0; i < 600 && (one.nav.busy() || two.nav.busy()); i++) {
            one.entities.clear();
            one.entities.add(new Entity("two", "minecraft:player", two.pose().x(), two.pose().y(), two.pose().z(), .6, 1.8, null, false, false));
            two.entities.clear();
            two.entities.add(new Entity("one", "minecraft:player", one.pose().x(), one.pose().y(), one.pose().z(), .6, 1.8, null, false, false));
            one.tick();
            two.tick();
        }
        assertServes(one, first, goal);
        assertServes(two, second, goal);
        assertNotEquals(first.outcome().spot(), second.outcome().spot());
    }
}
