package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClearBoxJobTest {
    private static final Map<String, Integer> TOOLS =
        T.items("minecraft:iron_shovel", 1, "minecraft:iron_pickaxe", 1);

    private static Simulation dirtSim(Box dirt) {
        Simulation sim = T.flat();
        sim.world().fill(dirt, T.DIRT);
        return sim;
    }

    @Test
    void aSingleBodyClearsASmallBox() {
        Box box = new Box(c(3, 1, 3), c(4, 1, 4));
        Simulation sim = dirtSim(box);
        sim.addBody("b1", c(1, 1, 3), TOOLS);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(box));
        sim.start(job);
        assertEquals("clear", job.id());
        assertEquals("clear_box", job.kind());
        assertEquals(4, job.snapshot().get("left"));
        SimResult r = sim.runJobs(2000);
        assertTrue(r.finished());
        assertEquals(JobStatus.DONE, job.status());
        for (Cell cell : box) assertEquals(T.AIR, sim.world().state(cell));
        assertEquals(0, job.snapshot().get("left"));
        assertEquals(4, job.snapshot().get("broken"));
        assertEquals(List.of(), job.snapshot().get("given_up"));
        assertEquals(List.of("b1"), job.snapshot().get("workers"));
    }

    @Test
    void anEmptyBoxIsDoneAtOnce() {
        Simulation sim = T.flat();
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(new Box(c(3, 1, 3), c(4, 1, 4))));
        sim.addBody("b1", c(1, 1, 3));
        sim.start(job);
        sim.step();
        assertEquals(JobStatus.DONE, job.status());
        sim.step();
        assertEquals(JobStatus.DONE, job.status());
    }

    @Test
    void twoBodiesNeverClaimTheSameCell() {
        Box box = new Box(c(3, 1, 2), c(6, 1, 5));
        Simulation sim = dirtSim(box);
        sim.addBody("b1", c(1, 1, 2), TOOLS);
        sim.addBody("b2", c(1, 1, 5), TOOLS);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(box));
        sim.start(job);
        boolean bothWorked = false;
        for (int i = 0; i < 3000 && job.status() == JobStatus.RUNNING; i++) {
            sim.step();
            Set<ClaimKey> a = new HashSet<>(job.claims().keysOf("b1", sim.tick()));
            List<ClaimKey> b = job.claims().keysOf("b2", sim.tick());
            bothWorked |= !a.isEmpty() && !b.isEmpty();
            for (ClaimKey k : b) assertFalse(a.contains(k), "double claim " + k + " at " + sim.tick());
        }
        assertTrue(bothWorked);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(16, job.snapshot().get("broken"));
        assertTrue(sim.result().bodies().get("b1").actions() > 0);
        assertTrue(sim.result().bodies().get("b2").actions() > 0);
    }

    @Test
    void aCellNobodyCanReachIsGivenUpAfterThreeFailures() {
        Simulation sim = T.flat();
        Cell sealed = c(10, 2, 5);
        sim.world().fill(new Box(c(9, 1, 4), c(11, 3, 6)), "minecraft:bedrock"); // what could be cut through is no seal
        sim.world().set(sealed, T.DIRT);
        Box easy = new Box(c(3, 1, 3), c(3, 1, 3));
        sim.world().set(c(3, 1, 3), T.DIRT);
        sim.addBody("b1", c(1, 1, 3), TOOLS);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(easy, new Box(sealed, sealed)));
        sim.start(job);
        SimResult r = sim.runJobs(3000);
        assertTrue(r.finished());
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(1, job.snapshot().get("broken"));
        assertEquals(List.of(sealed.text()), job.snapshot().get("given_up"));
        assertEquals(0, job.snapshot().get("left"));
        assertEquals(3, r.failures().get(SimReasons.NO_SPOT), r.table());
        // 100 ticks of per-worker skipping between attempts: three tries cannot fit in less.
        assertTrue(r.ticks() >= 200, "ticks " + r.ticks());
    }

    @Test
    void leavingCancelsTheTaskAndReleasesTheClaims() {
        Box box = new Box(c(8, 1, 3), c(8, 1, 3));
        Simulation sim = dirtSim(box);
        sim.addBody("b1", c(1, 1, 3), TOOLS);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(box));
        sim.start(job);
        sim.step();
        assertEquals(1, job.claims().keysOf("b1", sim.tick()).size());
        assertTrue(sim.body("b1").busy());
        sim.hub().leave("clear", "b1");
        assertEquals(List.of(), job.claims().keysOf("b1", sim.tick()));
        assertEquals(List.of(), job.snapshot().get("workers"));
        sim.step();
        assertFalse(sim.body("b1").busy());
        assertEquals(JobStatus.RUNNING, job.status());
        // Leaving twice, or a worker that never joined, is harmless.
        job.leave("b1");
        job.leave("ghost");
    }

    @Test
    void aBodyThatJoinsLaterTakesPartAndRejoiningKeepsOneWorker() {
        Box box = new Box(c(3, 1, 3), c(4, 1, 3));
        Simulation sim = dirtSim(box);
        SimBody b1 = sim.addBody("b1", c(1, 1, 3), TOOLS);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(box));
        sim.start(job, List.of());
        assertEquals(List.of(), job.snapshot().get("workers"));
        T.steps(sim, 5);
        assertEquals(2, job.snapshot().get("left"));
        job.join(b1);
        assertEquals(List.of("b1"), job.snapshot().get("workers"));
        sim.runJobs(500);
        assertEquals(JobStatus.DONE, job.status());
    }

    @Test
    void cancelStopsEveryTaskAndEndsCancelled() {
        Box box = new Box(c(8, 1, 3), c(8, 1, 4));
        Simulation sim = dirtSim(box);
        sim.addBody("b1", c(1, 1, 3), TOOLS);
        sim.addBody("b2", c(1, 1, 4), TOOLS);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(box));
        sim.start(job);
        sim.step();
        assertTrue(sim.body("b1").busy());
        job.cancel("test");
        assertEquals(JobStatus.CANCELLED, job.status());
        assertEquals(List.of(), job.claims().keysOf("b1", sim.tick()));
        sim.step();
        assertFalse(sim.body("b1").busy());
        assertFalse(sim.body("b2").busy());
        job.tick(sim.tick() + 1);
        assertEquals(JobStatus.CANCELLED, job.status());
        assertEquals(2, job.snapshot().get("left"));
    }

    @Test
    void aPersonBreakingCellsMidJobIsFine() {
        Box box = new Box(c(8, 1, 2), c(9, 1, 5));
        Simulation sim = dirtSim(box);
        sim.addBody("b1", c(1, 1, 3), TOOLS);
        sim.addBody("b2", c(1, 1, 4), TOOLS);
        SimHuman p = SimHuman.scripted("p", c(12, 1, 8));
        for (Cell cell : box) p.at(6).breakBlock(cell);
        sim.addHuman(p);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(box));
        sim.start(job);
        SimResult r = sim.runJobs(2000);
        assertTrue(r.finished());
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(0, job.snapshot().get("left"));
        assertEquals(List.of(), job.snapshot().get("given_up"));
        // Cells a person broke under a running task are neither failures nor the job's breaks.
        assertTrue((int) job.snapshot().get("broken") < 8);
    }

    @Test
    void overlappingBoxesCountEachCellOnce() {
        Simulation sim = dirtSim(new Box(c(3, 1, 3), c(4, 1, 3)));
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(),
            List.of(new Box(c(3, 1, 3), c(4, 1, 3)), new Box(c(4, 1, 3), c(4, 1, 3))));
        assertEquals(2, job.snapshot().get("left"));
    }

    @Test
    void aSuspendedWorkerGivesItsCellBackAndTheOtherClearsTheBox() {
        Box box = new Box(c(3, 1, 2), c(6, 1, 5));
        Simulation sim = dirtSim(box);
        sim.addBody("b1", c(1, 1, 2), TOOLS);
        sim.addBody("b2", c(1, 1, 5), TOOLS);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(box));
        sim.start(job);
        sim.step();
        assertEquals(1, job.claims().keysOf("b1", sim.tick()).size());
        StopTicket ofb1 = Held.by(sim.hub(), "defend", "b1");
        sim.step();
        assertEquals(List.of(), job.claims().keysOf("b1", sim.tick()), "its cell is free for the other");
        assertFalse(sim.body("b1").busy());
        long acted = sim.result().bodies().get("b1").actions();
        assertTrue(sim.runJobs(3000).finished());
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(16, job.snapshot().get("broken"));
        assertEquals(List.of(), job.snapshot().get("given_up"), "giving the cell back is no failure");
        assertEquals(acted, sim.result().bodies().get("b1").actions(), "a suspended body is not driven");
        assertEquals(List.of("b1", "b2"), job.snapshot().get("workers"), "and it stays of the job");
    }

    @Test
    void theJobWaitsForASuspendedBodyAndItWorksAgainWhenResumed() {
        Box box = new Box(c(3, 1, 3), c(4, 1, 3));
        Simulation sim = dirtSim(box);
        sim.addBody("b1", c(1, 1, 3), TOOLS);
        ClearBoxJob job = new ClearBoxJob("clear", sim.world(), List.of(box));
        sim.start(job);
        sim.step();
        StopTicket ofb1 = Held.by(sim.hub(), "defend", "b1");
        sim.step();
        T.steps(sim, 50);
        assertEquals(JobStatus.RUNNING, job.status());
        assertEquals(2, job.snapshot().get("left"));
        ofb1.cancel();
        assertTrue(sim.runJobs(2000).finished());
        assertEquals(JobStatus.DONE, job.status());
    }
}
