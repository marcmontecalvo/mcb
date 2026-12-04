package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.OwnerJob;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * A build whose only way to its chest crosses another running job's cells waits for that job: it does not end, it says
 * what it waits on once, and it goes on when that job ends or its cells change. A chest nobody can reach still ends it.
 */
class BuildWaitsTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final Cell CHEST = new Cell(12, 65, 0);
    /** The way to the chest: two cells of dirt in a bedrock wall across the whole floor. */
    private static final Set<Cell> PLUG = Set.of(new Cell(8, 65, 0), new Cell(8, 66, 0));

    private static SimWorld world(String plug) {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-4, 64, -12), new Cell(18, 64, 12)), "minecraft:stone");
        w.fill(Box.of(new Cell(8, 64, -12), new Cell(8, 75, 12)), "minecraft:bedrock");
        PLUG.forEach(c -> w.set(c, plug));
        w.putContainer(CHEST, "minecraft:chest", Map.of(PLANKS, 64));
        return w;
    }

    private static SimBuild build(SimWorld w) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) cells.put(new Cell(x, 65, 4), PLANKS);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        b.add("b0", new Cell(2, 65, 0), Map.of());
        return b;
    }

    private static Set<Cell> cut(SimWorld w) {
        var cut = new HashSet<Cell>();
        for (Cell c : PLUG) if (!"minecraft:dirt".equals(w.state(c))) cut.add(c);
        return cut;
    }

    private static List<JobEvent> waitingEvents(SimBuild b) {
        return b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_waiting")).toList();
    }

    private static List<String> texts(Set<Cell> cells) {
        return new TreeSet<>(cells).stream().map(Cell::text).toList();
    }

    @Test
    void aBuildDoesNotEndWhileItWaitsOnAnotherJob() {
        SimWorld w = world("minecraft:dirt");
        SimBuild b = build(w);
        b.sim.start(new OwnerJob(PLUG), List.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.RUNNING, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(Set.of(), cut(w), "the plug is not touched");
        assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"), "a chest behind a job is not unreachable");
        assertTrue(b.sim.hub().events(0).stream().noneMatch(e -> e.type().equals("job_chest_unreachable")));
        assertEquals(true, b.job.snapshot().get("held"), "nothing else to do: the job is held by the wait");
    }

    @Test
    void aBuildIsHeldOnlyWhileNobodyWorks() {
        SimWorld w = world("minecraft:dirt");
        SimBuild b = build(w);
        b.sim.start(new OwnerJob(PLUG), List.of());
        b.start();
        b.run(3000);
        assertEquals(true, b.job.snapshot().get("held"), String.valueOf(b.job.snapshot()));
        assertTrue(b.sim.hub().cancel(OwnerJob.ID, "over"));
        b.run(2);
        assertEquals(false, b.job.snapshot().get("held"), "the wait is lifted and the body goes: " + b.job.snapshot());
    }

    @Test
    void theSnapshotAndTheEventNameTheJobAndTheCellsOnce() {
        SimWorld w = world("minecraft:dirt");
        SimBuild b = build(w);
        b.sim.start(new OwnerJob(PLUG), List.of());
        b.start();
        b.run(6000);
        var told = waitingEvents(b);
        assertEquals(1, told.size(), "once per wait, not every tick: " + told);
        assertEquals(OwnerJob.ID, told.get(0).data().get("on"));
        assertEquals(texts(PLUG), told.get(0).data().get("cells"));
        List<?> waits = (List<?>) b.job.snapshot().get("waits");
        assertEquals(1, waits.size(), String.valueOf(b.job.snapshot()));
        Map<?, ?> one = (Map<?, ?>) waits.get(0);
        assertEquals(OwnerJob.ID, one.get("on"));
        assertEquals(texts(PLUG), one.get("cells"));
    }

    @Test
    void theWorkGoesOnAndTheJobFinishesWhenTheOtherJobEnds() {
        SimWorld w = world("minecraft:dirt");
        SimBuild b = build(w);
        b.sim.start(new OwnerJob(PLUG), List.of());
        b.start();
        b.run(3000);
        assertEquals(JobStatus.RUNNING, b.job.status());
        assertTrue(b.sim.hub().cancel(OwnerJob.ID, "over"));
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(PLUG, cut(w), "through the plug once it was let go");
        assertEquals(List.of(), b.job.snapshot().get("waits"));
    }

    @Test
    void theWorkGoesOnWhenTheOtherJobsCellsChange() {
        SimWorld w = world("minecraft:dirt");
        SimBuild b = build(w);
        OwnerJob owner = new OwnerJob(PLUG);
        b.sim.start(owner, List.of());
        b.start();
        b.run(3000);
        assertEquals(JobStatus.RUNNING, b.job.status());
        owner.release(PLUG);
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(PLUG, cut(w));
    }

    @Test
    void aChangeThatLeavesTheWayShutIsAskedAgainAndSaidAgain() {
        SimWorld w = world("minecraft:dirt");
        SimBuild b = build(w);
        OwnerJob owner = new OwnerJob(PLUG);
        b.sim.start(owner, List.of());
        b.start();
        b.run(3000);
        assertEquals(1, waitingEvents(b).size());
        owner.touch();
        b.run(3000);
        assertEquals(JobStatus.RUNNING, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(2, waitingEvents(b).size(), "a new stamp is a new wait: " + waitingEvents(b));
        assertNotEquals(waitingEvents(b).get(0).data().get("stamp"), waitingEvents(b).get(1).data().get("stamp"));
    }

    /**
     * The chest sits in a bedrock pocket whose one open face is another job's wall: no stand reaches it but one dug out
     * of their cells. That is a wait on them too, not a chest with no spot.
     */
    @Test
    void aChestWhoseOnlyStandIsInAnotherJobsCellsIsAWaitToo() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-4, 64, -12), new Cell(18, 64, 12)), "minecraft:stone");
        Cell chest = new Cell(6, 65, 0);
        for (Cell c : List.of(new Cell(6, 64, 0), new Cell(6, 65, -1), new Cell(6, 66, -1), new Cell(6, 65, 1),
            new Cell(6, 66, 1), new Cell(7, 65, 0), new Cell(7, 66, 0), new Cell(6, 67, 0))) {
            w.set(c, "minecraft:bedrock");
        }
        Set<Cell> wall = Set.of(new Cell(5, 65, 0), new Cell(5, 66, 0));
        wall.forEach(c -> w.set(c, "minecraft:dirt"));
        w.putContainer(chest, "minecraft:chest", Map.of(PLANKS, 64));
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) cells.put(new Cell(x, 65, 4), PLANKS);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(1, 65, -3), Map.of());
        b.sim.start(new OwnerJob(wall), List.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.RUNNING, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(true, b.job.snapshot().get("held"), String.valueOf(b.job.snapshot()));
        Map<?, ?> one = (Map<?, ?>) ((List<?>) b.job.snapshot().get("waits")).get(0);
        assertEquals(OwnerJob.ID, one.get("on"));
        assertTrue(texts(wall).containsAll((List<?>) one.get("cells")), String.valueOf(one));
        assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"));
        wall.forEach(c -> assertEquals("minecraft:dirt", w.state(c), "their wall is not cut"));
    }

    @Test
    void aChestNobodyCanReachStillEndsTheBuildBlocked() {
        SimWorld w = world("minecraft:bedrock");
        SimBuild b = build(w);
        b.sim.start(new OwnerJob(PLUG), List.of());
        b.start();
        b.run(6000);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("gather_failed", b.job.snapshot().get("stop"));
        assertEquals(List.of(), waitingEvents(b), "another job's cells are not why");
    }

    @Test
    void aWayThroughNobodysCellsIsNotAWait() {
        SimWorld w = world("minecraft:dirt");
        SimBuild b = build(w).start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), waitingEvents(b));
        assertFalse(((List<?>) b.job.snapshot().get("waits")).iterator().hasNext());
        assertEquals(false, b.job.snapshot().get("held"));
    }
}
