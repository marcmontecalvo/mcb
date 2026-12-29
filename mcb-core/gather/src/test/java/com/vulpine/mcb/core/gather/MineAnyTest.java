package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** One walk for many blocks: the navigator picks among the nearest, and what it ended at is what is broken. */
class MineAnyTest {
    private static final String SAND = "minecraft:sand";
    private final GatherRig rig = new GatherRig();
    private final ScriptedBody body = new ScriptedBody("bot");

    /** A job whose bodies answer when the test says so. */
    private void start(int want, ScriptedBody... others) { start(want, 0, 32, others); }

    private void start(int want, int exploreCap, int vision, ScriptedBody... others) {
        var bodies = new ArrayList<com.vulpine.mcb.core.body.Body>(List.of(body));
        bodies.addAll(List.of(others));
        rig.hub.register(GatherJob.KIND, GatherJob.factory(rig.pack, ReachFixtures::world));
        rig.hub.start(new JobRequest("g", GatherJob.KIND, Map.of("want", Map.of(SAND, want), "starter_tools", false, "explore_cap", exploreCap,
            "vision_radius", vision)), rig, bodies);
    }

    private static Goal.ReachAny walk(ScriptedBody body) {
        assertEquals("goTo", body.calls().getLast().op());
        return (Goal.ReachAny) body.calls().getLast().args().getFirst();
    }

    private Goal.ReachAny walk() { return walk(body); }

    private Cell breaking() {
        assertEquals("breakBlock", body.calls().getLast().op());
        return (Cell) body.calls().getLast().args().getFirst();
    }

    private long walks() { return body.calls().stream().filter(c -> c.op().equals("goTo")).count(); }

    private void at(double x, double z) { body.pose(new Pose(x, 64, z, 0, 0, true)); }

    @Test
    void theNearestBlocksAreOneGoal() {
        for (int x = 6; x < 16; x++) rig.put(x, 64, 0, SAND);
        start(1);
        rig.tick();
        var nearest = new HashSet<Cell>();
        for (int x = 6; x < 6 + MineTargets.CANDIDATES; x++) nearest.add(new Cell(x, 64, 0));
        assertEquals(Goal.reachToBreakAny(nearest), walk());
    }

    @Test
    void aBlockBeyondTheVisionRadiusIsNotSeen() {
        rig.put(15, 64, 0, SAND);
        start(1, 64, 10);
        rig.until(() -> walks() > 0);
        assertFalse(body.calls().getLast().args().getFirst() instanceof Goal.ReachAny, "it looks further on: " + body.calls());
    }

    @Test
    void aBlockWithinTheVisionRadiusIsWalkedTo() {
        rig.put(15, 64, 0, SAND);
        start(1, 64, 20);
        rig.until(() -> walks() > 0);
        assertEquals(Goal.reachToBreakAny(Set.of(new Cell(15, 64, 0))), walk());
    }

    @Test
    void theBlockTheWalkEndedAtIsTheOneBroken() {
        rig.put(7, 64, 0, SAND).put(-9, 64, 0, SAND);
        start(1);
        rig.tick();
        assertEquals(Set.of(new Cell(7, 64, 0), new Cell(-9, 64, 0)), walk().targets());
        at(-6.5, 0.5);
        body.last().done("");
        rig.tick();
        assertEquals(new Cell(-9, 64, 0), breaking());
        assertEquals("bot", rig.hub.claims().owner(ClaimKey.cell(new Cell(-9, 64, 0)), rig.now).orElse(null));
        assertTrue(rig.hub.claims().owner(MineTargets.patchOf(new Cell(7, 64, 0)), rig.now).isEmpty(), "the other patch is free again");
    }

    @Test
    void whatIsInReachIsBrokenWithoutAWalk() {
        rig.put(2, 64, 0, SAND).put(9, 64, 0, SAND);
        start(1);
        rig.tick();
        assertEquals(new Cell(2, 64, 0), breaking());
    }

    @Test
    void aBodyInTheAirWalksFirst() {
        rig.put(2, 64, 0, SAND);
        body.pose(new Pose(0.5, 64.8, 0.5, 0, 0, false));
        start(1);
        rig.tick();
        assertEquals(Set.of(new Cell(2, 64, 0)), walk().targets());
    }

    @Test
    void whatCannotBeReachedIsPassedOverTogether() {
        for (int i = 0; i < MineTargets.CANDIDATES; i++) rig.put(6 + i, 64, 0, SAND);
        rig.put(-16, 64, 0, SAND);
        start(1);
        rig.tick();
        assertFalse(walk().targets().contains(new Cell(-16, 64, 0)));
        body.last().fail("unreachable", "");
        rig.run(2);
        assertEquals(Set.of(new Cell(-16, 64, 0)), walk().targets());
        body.last().fail("no_spot", "");
        rig.run(5);
        assertEquals("missing", rig.stop());
        assertEquals(List.of(Map.of("item", SAND, "reason", "no_reachable_source")), rig.missing());
    }

    @Test
    void aWalkThatWentWrongSaysNothingAboutItsBlocks() {
        rig.put(7, 64, 0, SAND).put(9, 64, 0, SAND);
        start(1);
        rig.tick();
        var first = walk();
        for (String why : List.of("stuck", "no_progress")) {
            body.last().fail(why, "");
            rig.run((int) StepChooser.RETRY_TICKS + 2);
            assertEquals(first, walk(), why);
            assertTrue(body.busy(), why);
        }
        assertEquals(3, walks());
    }

    @Test
    void blocksTakenOnTheWayAreNoLongerAskedFor() {
        rig.put(7, 64, 0, SAND).put(-9, 64, 0, SAND);
        start(1);
        rig.tick();
        rig.world.set(new Cell(7, 64, 0), "minecraft:air");
        body.last().done("");
        rig.run(2);
        assertEquals(Set.of(new Cell(-9, 64, 0)), walk().targets());
    }

    @Test
    void aBlockThatCannotBeBrokenIsPassedOverAlone() {
        rig.put(2, 64, 0, SAND).put(2, 64, 1, SAND);
        start(1);
        rig.tick();
        Cell first = breaking();
        body.last().fail("out_of_reach", "");
        rig.tick();
        assertNotEquals(first, breaking());
        assertEquals(0, walks());
    }

    @Test
    void anotherOwnersBlockIsNeitherAskedForNorBroken() {
        rig.put(2, 64, 0, SAND).put(7, 64, 0, SAND).put(9, 64, 0, SAND)
            .hold(ClaimKey.cell(new Cell(2, 64, 0)), 500).hold(ClaimKey.cell(new Cell(9, 64, 0)), 500);
        start(1);
        rig.tick();
        assertEquals(Set.of(new Cell(7, 64, 0)), walk().targets());
        // The walk's hold on it lapses, and another takes it.
        rig.hub.claims().release(ClaimKey.cell(new Cell(7, 64, 0)), "bot");
        rig.hold(ClaimKey.cell(new Cell(7, 64, 0)), 100);
        at(4.5, 0.5);
        body.last().done("");
        rig.tick();
        assertFalse(body.busy(), "claimed by another while the body walked");
        rig.run(130);
        assertEquals(new Cell(7, 64, 0), breaking());
    }

    @Test
    void bodiesPreferPatchesNobodyWorks() {
        for (int x = 6; x < 12; x++) for (int z = 0; z < 2; z++) rig.put(x, 64, z, SAND).put(-x, 64, z, SAND);
        var other = new ScriptedBody("other").pose(new Pose(1.5, 64, 0.5, 0, 0, true));
        start(64, other);
        rig.run(2);
        var taken = rig.hub.claims().keysOf("bot", rig.now).stream().filter(k -> k.kind().equals(ClaimKey.ZONE)).toList();
        assertEquals(1, taken.size(), taken.toString());
        assertTrue(walk(other).targets().stream().noneMatch(c -> taken.contains(MineTargets.patchOf(c))), taken + " and " + walk(other));
    }

    /** The search for stands is paid inside the tick: one a tick, whoever asks. */
    @Test
    void twoBodiesNeverStartTheirWalksInOneTick() {
        // More blocks than one walk takes, so there are some for the second.
        for (int x = 7; x < 7 + MineTargets.CANDIDATES; x++) rig.put(x, 64, 0, SAND).put(-x - 1, 64, 0, SAND);
        var other = new ScriptedBody("other").pose(new Pose(0.5, 64, 2.5, 0, 0, true));
        start(64, other);
        rig.tick();
        assertEquals(1, body.calls().size() + other.calls().size());
        rig.tick();
        assertEquals(2, body.calls().size() + other.calls().size());
    }

    @Test
    void severalBodiesNeverBreakTheSameBlock() {
        for (int x = 6; x < 12; x++) for (int z = -3; z < 4; z++) rig.put(x, 64, z, SAND);
        var bodies = List.of(rig.body("a", 0, 0), rig.body("b", 0, 1), rig.body("c", 0, 2));
        rig.start(Map.of("want", Map.of(SAND, 42), "starter_tools", false));
        assertEquals("done", rig.run(4000).stop());
        var broken = new ArrayList<String>();
        bodies.forEach(b -> b.log.stream().filter(l -> l.startsWith("break")).forEach(broken::add));
        assertEquals(42, broken.size(), broken.toString());
        assertEquals(42, new HashSet<>(broken).size());
        bodies.forEach(b -> assertEquals(0, rig.metrics(b.id()).get("stalls")));
    }

    private void startKeeping(Cell kept) {
        rig.hub.register(GatherJob.KIND, GatherJob.factory(rig.pack, ReachFixtures::world));
        rig.hub.start(new JobRequest("g", GatherJob.KIND, Map.of("want", Map.of(SAND, 1), "starter_tools", false,
            "explore_cap", 0, "protected_cells", List.of(List.of(kept.x(), kept.y(), kept.z())))), rig, List.of(body));
    }

    @Test
    void protectedCellsAreNeitherTakenNorCutThrough() {
        rig.put(2, 64, 0, SAND).put(7, 64, 0, SAND);
        startKeeping(new Cell(2, 64, 0));
        rig.tick();
        assertEquals(Set.of(new Cell(7, 64, 0)), walk().targets());
        assertTrue(((WalkRules) body.calls().getLast().args().get(1)).protectedCells().contains(new Cell(2, 64, 0)));
    }

    /** A gather for a half-built house is told all of its cells; no job owns them while nobody builds. */
    @Test
    void aWholeHouseCanBeProtected() {
        var cells = new java.util.ArrayList<List<Integer>>();
        for (int i = 0; i < 20_000; i++) cells.add(List.of(i, 10, 0));
        rig.hub.register(GatherJob.KIND, GatherJob.factory(rig.pack, ReachFixtures::world));
        rig.hub.start(new JobRequest("g", GatherJob.KIND, Map.of("want", Map.of(SAND, 1), "protected_cells", cells)),
            rig, List.of(body));
        assertTrue(rig.hub.running().contains("g"));
    }

    @Test
    void aProtectedCellIsThreeNumbers() {
        rig.hub.register(GatherJob.KIND, GatherJob.factory(rig.pack, ReachFixtures::world));
        assertThrows(IllegalArgumentException.class, () -> rig.hub.start(new JobRequest("bad", GatherJob.KIND,
            Map.of("want", Map.of(SAND, 1), "protected_cells", List.of(List.of(1, 2)))), rig, List.of()));
    }

    @Test
    void blocksOfAnotherRunningJobAreNotTaken() {
        rig.put(2, 64, 0, SAND).put(7, 64, 0, SAND);
        rig.hub.start(new OwningJob(Set.of(new Cell(2, 64, 0))), rig.dimension(), List.of());
        start(1);
        rig.tick();
        assertEquals(Set.of(new Cell(7, 64, 0)), walk().targets());
        rig.hub.cancel("build", "over");
        body.last().done("");
        rig.tick();
        assertEquals(new Cell(2, 64, 0), breaking(), "free once that job is over");
    }

    @Test
    void blocksOfARunningJobInAnotherDimensionAreTaken() {
        rig.put(2, 64, 0, SAND).put(7, 64, 0, SAND);
        var nether = new GatherRig();
        nether.dimension = "minecraft:the_nether";
        rig.hub.register("build", (request, context) -> new OwningJob(Set.of(new Cell(2, 64, 0))));
        rig.hub.start(new JobRequest("build", "build", Map.of()), nether, List.of());
        start(1);
        rig.tick();
        assertEquals(new Cell(2, 64, 0), breaking(), "the Nether's build keeps nothing of this world");
    }
}
