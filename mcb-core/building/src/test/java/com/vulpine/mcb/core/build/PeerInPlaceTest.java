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
import com.vulpine.mcb.core.job.JobHub;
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

    @Test
    void aBodyWalksToCellsAPeerCannotPayFor() {
        start(); // the peer carries nothing: it cannot place them
        run(20);
        assertTrue(a.calls().stream().noneMatch(c -> c.op().equals("placeBlock")), "nothing to place with: " + a.calls());
        assertFalse(buildWalks(b).isEmpty(), "the far body walks to the cells: " + b.calls());
    }
}
