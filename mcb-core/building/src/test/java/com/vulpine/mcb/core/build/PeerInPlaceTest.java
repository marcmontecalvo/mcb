package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body does not walk to cells a teammate standing still can already do from where it stands: the teammate places them
 * first (its own search ignores the soft cover claim), and the walk is cancelled a few ticks after it began. Live, that
 * was 45 cancelled build walks in one site phase.
 */
class PeerInPlaceTest {
    private static final String COBBLE = "minecraft:cobblestone";
    private static final int CELLS = 6;

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private long tick;

    private ScriptedBody a;
    private ScriptedBody b;

    private void start(Object... aItems) {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 24)), "minecraft:stone");
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < CELLS; x++) cells.put(new Cell(x, 65, 0), COBBLE);
        BuildRig rig = new BuildRig(world, hub);
        BuildJob job = rig.job(BuildRig.template(cells), BuildOptions.defaults());
        world.listen(job.changes());
        a = new ScriptedBody("a").pose(Puppet.at(new Cell(2, 65, 2))).inventory(Puppet.items(aItems));
        b = new ScriptedBody("b").pose(Puppet.at(new Cell(2, 65, 14))).inventory(Puppet.items(COBBLE, CELLS));
        hub.start(job, "minecraft:overworld", List.of(a, b));
    }

    /** Ticks the job; the first body's actions succeed the tick they are asked for, the second's are left to run. */
    private void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            hub.tick(++tick);
            Puppet.play(a, world);
        }
    }

    private static List<ScriptedBody.Call> buildWalks(ScriptedBody body) {
        return body.calls().stream()
            .filter(c -> c.op().equals("goTo") && ((WalkRules) c.args().get(1)).purpose().equals(WalkPurpose.BUILD)).toList();
    }

    @Test
    void aBodyDoesNotWalkToCellsAPeerStandingStillCanPlace() {
        start(COBBLE, CELLS);
        run(20);
        long placed = a.calls().stream().filter(c -> c.op().equals("placeBlock")).count();
        assertEquals(CELLS, placed, "the body beside the cells places them all: " + a.calls());
        List<ScriptedBody.Call> walks = buildWalks(b);
        assertTrue(walks.isEmpty(), "the far body walked for cells the near one places from where it stands: " + walks);
        assertTrue(b.calls().stream().noneMatch(c -> c.handle().status() == Action.Status.FAILED && "cancelled".equals(c.handle().reason())),
            "no walk of the far body was cancelled: " + b.calls());
    }

    /** A wall {@code wide} long and two high at z=0, from x=0. */
    private static Map<Cell, String> wall(int wide) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y <= 66; y++) for (int x = 0; x < wide; x++) cells.put(new Cell(x, y, 0), COBBLE);
        return cells;
    }

    private static SimBuild simWall(int wide, Map<String, Cell> bodies) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-16, 64, -16), new Cell(28, 64, 28)), "minecraft:stone");
        SimBuild b = new SimBuild(w, BuildRig.template(wall(wide)), BuildOptions.defaults(), List.of());
        int each = wide * 2;
        bodies.forEach((id, feet) -> b.add(id, feet, Map.of(COBBLE, each)));
        return b.start();
    }

    /**
     * Two players at one dense wall, each reaching much of it: both keep placing and neither waits while cells it
     * reaches are left. Leaving a teammate every cell it could reach handed a dense wall to one body (the structure
     * benches took 17-28% longer, one body idle 1075 ticks).
     */
    @Test
    void bothKeepPlacingAtOneDenseWall() {
        SimBuild alone = simWall(16, Map.of("a", new Cell(4, 65, 2)));
        SimResult one = alone.run(6000);
        assertEquals(JobStatus.DONE, alone.job.status(), "one body builds the wall: " + one + alone.job.snapshot());

        Map<String, Cell> two = new LinkedHashMap<>();
        two.put("a", new Cell(4, 65, 2));
        two.put("b", new Cell(10, 65, 3));
        SimBuild both = simWall(16, two);
        SimResult r = both.run(6000);
        assertEquals(JobStatus.DONE, both.job.status(), "two bodies build the wall: " + r + both.job.snapshot());
        for (String id : two.keySet()) {
            // each builds a fair share of the 32 cells: neither stands by while the other builds the wall
            assertTrue(both.job.stats().get(id).placed >= 32 / 3, id + " built its share:\n" + r);
        }
        assertTrue(r.ticks() < one.ticks(), "two bodies are quicker than one: " + r.ticks() + " vs " + one.ticks());
    }

    /**
     * The body standing at the wall, with cells of its own in reach, leaves the cells a teammate is walking to for it:
     * the walk is not cancelled under the walker by cells snatched from in front of it. The wall is long enough that
     * the walker gets there with work left: it builds its part.
     */
    @Test
    void aStandingBodyLeavesAWalkersCellsWhileItHasOthers() {
        Map<String, Cell> two = new LinkedHashMap<>();
        two.put("a", new Cell(4, 65, 2));
        two.put("b", new Cell(20, 65, 8));
        SimBuild both = simWall(24, two);
        SimResult r = both.run(8000);
        assertEquals(JobStatus.DONE, both.job.status(), "two bodies build the wall: " + r + both.job.snapshot());
        assertEquals(0, r.failures().getOrDefault("cancelled", 0), "no walk was cancelled under its walker: " + r);
        assertTrue(both.job.stats().get("b").placed >= Scout.MIN_PART, "the walker built its part:\n" + r);
    }

    @Test
    void aBodyWalksToCellsAPeerCannotPayFor() {
        start(); // the peer carries nothing: it cannot place them
        run(20);
        assertTrue(a.calls().stream().noneMatch(c -> c.op().equals("placeBlock")), "nothing to place with: " + a.calls());
        assertFalse(buildWalks(b).isEmpty(), "the far body walks to the cells: " + b.calls());
    }
}
