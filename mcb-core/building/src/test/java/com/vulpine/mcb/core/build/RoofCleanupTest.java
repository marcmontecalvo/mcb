package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Roof cleanup regressions (Fix 25): way-out cells must not hide behind deferred cleanup tasks, and
 * ground workers must not globally defer roof tasks covered or reachable by elevated teammates.
 */
class RoofCleanupTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String STONE = "minecraft:stone";
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final BuildRig rig = new BuildRig(world, hub);
    private long tick;

    RoofCleanupTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), STONE);
    }

    private BuildJob start(Map<Cell, String> cells, ScriptedBody... bodies) {
        BuildJob job = rig.job(BuildRig.template(cells), BuildOptions.defaults());
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(bodies));
        return job;
    }

    private void step() {
        hub.tick(++tick);
    }

    /** Way-out scaffolds must not stay hidden behind deferred non-way tasks, and must clear from ways when broken. */
    @Test
    void wayDownScaffoldsAreNotStarvedByDeferredNonWayTasksAndClearWhenBroken() {
        Cell done = new Cell(0, 65, 0);
        Cell deferredOther = new Cell(8, 65, 0);
        Cell wayCell = new Cell(2, 65, 0);
        world.set(done, PLANKS);
        world.set(deferredOther, SCAFFOLD);
        world.set(wayCell, SCAFFOLD);
        ScriptedBody a = BuildJobTest.body("a", new Cell(2, 65, 1));
        BuildJob job = start(Map.of(done, PLANKS), a);
        job.adoptScaffolds(List.of(deferredOther, wayCell));
        job.crew().scaffolding.add(ScaffoldPlans.Plan.out("a", List.of(wayCell)));
        job.crew().deferrals.noStance(deferredOther, 1);

        // Tick 1 finishes the already-standing OUT plan and transitions STRUCTURE -> CLEANUP.
        step();
        assertEquals(Phase.CLEANUP, job.crew().phase(), String.valueOf(job.snapshot()));
        assertTrue(job.crew().scaffolding.way(wayCell));

        // Tick 2: deferredOther is still deferred, so a must break wayCell rather than hiding it under `more`.
        step();
        assertFalse(a.calls().isEmpty(), "worker must act on wayCell rather than idling behind deferred task");
        assertEquals("breakBlock", a.calls().getLast().op(), String.valueOf(a.calls()));
        assertEquals(wayCell, a.calls().getLast().args().get(0));

        Puppet.play(a, world);
        assertEquals(BlockState.AIR, world.state(wayCell));
        assertFalse(job.crew().scaffolding.way(wayCell), "broken way-out cell must be removed from ScaffoldPlans.ways");
    }

    /**
     * A ground worker deciding before a teammate on an elevated ledge must not globally defer a cleanup block
     * that the teammate covers, holds a standing DOWN plan for, or can directly reach.
     */
    @Test
    void unreachedDoesNotGloballyDeferTaskWhenTeammateCoversOrReachesIt() {
        Cell done = new Cell(0, 65, 0);
        world.set(done, PLANKS);
        // Elevated platform at y=71 (feet y=72) with one-way stepped drop-offs back to ground y=65 (so b is not marooned,
        // yet ground worker a at y=65 cannot climb up to reach y=72).
        for (int x = 1; x <= 7; x++) {
            for (int z = 1; z <= 7; z++) {
                world.set(new Cell(x, 71, z), STONE);
            }
        }
        world.set(new Cell(8, 69, 3), STONE);
        world.set(new Cell(9, 67, 3), STONE);

        Cell t1 = new Cell(4, 72, 4);
        Cell t2 = new Cell(3, 72, 5);
        Cell towerCell = new Cell(5, 72, 4);
        Cell t3GroundOnly = new Cell(12, 76, 12);
        world.set(new Cell(12, 75, 12), STONE);
        world.set(t1, SCAFFOLD);
        world.set(t2, SCAFFOLD);
        world.set(towerCell, SCAFFOLD);
        world.set(t3GroundOnly, SCAFFOLD);

        // Add ground worker `a` BEFORE elevated worker `b` so `a` decides first each tick.
        ScriptedBody a = BuildJobTest.body("a", new Cell(0, 65, 8));
        ScriptedBody b = BuildJobTest.body("b", new Cell(3, 72, 4));
        BuildJob job = start(Map.of(done, PLANKS), a, b);
        job.adoptScaffolds(List.of(t1, t2, t3GroundOnly, towerCell));

        // Tick 1 transitions STRUCTURE -> CLEANUP before any worker breaks high scaffolds.
        step();
        Puppet.play(a, world);
        Puppet.play(b, world);
        assertEquals(Phase.CLEANUP, job.crew().phase(), String.valueOf(job.snapshot()));

        // Case 1 & 2: b holds standing DOWN plan + Scout.cover for t1, has direct reach to t2 (without cover), while t3 is unreachable by both.
        job.crew().scaffolding.add(ScaffoldPlans.Plan.down("b", t1, List.of(towerCell)));
        assertEquals(List.of(), job.crew().scaffolding.tasks(job.crew(), tick + 1));
        assertTrue(job.crew().claims().claim(Scout.cover(t1), "b", tick + 1));
        assertTrue(job.crew().scaffolding.held(job.crew(), tick + 1).contains(towerCell));

        step();
        assertFalse(job.crew().deferrals.stanceless(t1, tick), "covered + standing DOWN target t1 must not be deferred");
        assertFalse(job.crew().deferrals.stanceless(t2, tick), "peer-reachable target t2 must not be deferred");
        assertTrue(job.crew().deferrals.stanceless(t3GroundOnly, tick), "globally unreachable t3 must still be deferred");
        assertTrue(job.crew().scaffolding.held(job.crew(), tick).contains(towerCell),
            "a must not evict b's standing plan via global no_stance");

        // b (ticking after a on the same tick) must act on t1 or t2 instead of breaking its own towerCell.
        String bOp = b.calls().getLast().op();
        Cell bTarget = (Cell) b.calls().getLast().args().get(0);
        assertEquals("breakBlock", bOp);
        assertTrue(bTarget.equals(t1) || bTarget.equals(t2), "b should break t1 or t2, not towerCell; broke " + bTarget);

        // Hold b's break running for WAIT_TICKS so idle ground worker a hits shareDone while t2 remains open for b.
        for (int i = 0; i <= BuildJob.WAIT_TICKS; i++) step();
        assertTrue(job.workers().get("a").shareDone(), "ground worker must report shareDone when remaining work is peer-reached");

        Puppet.play(b, world);
        for (int i = 0; i < 20 && (!BlockState.AIR.equals(world.state(t1)) || !BlockState.AIR.equals(world.state(t2))); i++) {
            step();
            Puppet.play(a, world);
            Puppet.play(b, world);
        }
        assertEquals(BlockState.AIR, world.state(t1), "t1 should be broken by b");
        assertEquals(BlockState.AIR, world.state(t2), "t2 should be broken by b");
        assertEquals(JobStatus.RUNNING, job.status());

        // Case 3: when both workers are on the ground and neither can reach elevated t4, a must defer t4 as no_stance.
        b.pose(Puppet.at(new Cell(0, 65, 9)));
        Cell t4 = new Cell(-8, 76, -8);
        world.set(new Cell(-8, 75, -8), STONE);
        world.set(t4, SCAFFOLD);
        job.adoptScaffolds(List.of(t4));
        step();
        assertTrue(job.crew().deferrals.stanceless(t4, tick), "target unreachable from all workers must be deferred");
    }

    /**
     * An elevated non-marooned teammate who carries no materials (or lacks assignment permission) cannot
     * place an elevated cell, so it must never block the ground material holder from deferring {@code no_stance}.
     */
    @Test
    void unaffordableElevatedPeerDoesNotBlockGroundNoStance() {
        Cell groundDone = new Cell(0, 65, 0);
        world.set(groundDone, PLANKS);
        for (int x = 1; x <= 7; x++) {
            for (int z = 1; z <= 7; z++) {
                world.set(new Cell(x, 71, z), STONE);
            }
        }
        world.set(new Cell(8, 69, 3), STONE);
        world.set(new Cell(9, 67, 3), STONE);

        Cell elevated = new Cell(4, 72, 4);
        ScriptedBody a = BuildJobTest.body("a", new Cell(0, 65, 8), PLANKS, 4);
        ScriptedBody b = BuildJobTest.body("b", new Cell(3, 72, 4));
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(groundDone, PLANKS, elevated, PLANKS)),
            BuildOptions.defaults().withUntil(BuildOptions.UNTIL_STRUCTURE), rig.ctx, Phase.STRUCTURE);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(a, b));

        step();
        assertEquals(Phase.STRUCTURE, job.crew().phase(), String.valueOf(job.snapshot()));
        assertTrue(job.crew().deferrals.stanceless(elevated, tick),
            "elevated peer without materials must not block ground worker from deferring elevated PLACE as no_stance");
    }
}
