package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A builder short of a material goes and gets it (the host's gather), and says why when it cannot. */
class BuildHandoffTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String STONE = "minecraft:cobblestone";

    private final SimWorld world = new SimWorld();

    BuildHandoffTest() {
        world.fill(Box.of(new Cell(-14, 64, -14), new Cell(60, 64, 18)), "minecraft:stone");
    }

    private static Map<Cell, String> wall(int length, String state) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < length; x++) for (int y = 65; y <= 66; y++) cells.put(new Cell(x, y, 0), state);
        return cells;
    }

    /** One gather errand: ticks for {@code takes}, then brings {@code brings} (or fails with {@code failure}). */
    private static final class Errand implements Task {
        private final Runnable bring;
        private final String failure;
        private int left = 25;
        private Status status = Status.RUNNING;

        Errand(Runnable bring, String failure) {
            this.bring = bring;
            this.failure = failure;
        }

        @Override public Status tick(long tick) {
            if (status != Status.RUNNING) return status;
            if (--left > 0) return status;
            if (failure != null) return status = Status.FAILED;
            bring.run();
            return status = Status.DONE;
        }

        @Override public String reason() { return status == Status.FAILED ? failure : ""; }

        @Override public void cancel() { if (status == Status.RUNNING) status = Status.FAILED; }
    }

    /** What the host's restock was asked, and a supply that brings {@code brings} each time (the first {@code failures} fail). */
    private static final class Host {
        final List<Map<String, Integer>> asked = new ArrayList<>();
        final List<Set<Cell>> protectedSeen = new ArrayList<>();
        final List<Set<String>> keepSeen = new ArrayList<>();
        final SimBuild[] build = new SimBuild[1];
        int failures;

        Restock restock(String item, int brings) {
            return (body, items, protectedCells, keep) -> {
                asked.add(Map.copyOf(items));
                protectedSeen.add(Set.copyOf(protectedCells));
                keepSeen.add(Set.copyOf(keep));
                boolean fail = failures > 0;
                if (fail) failures--;
                return new Errand(() -> build[0].sim.bodies().stream().filter(s -> s.id().equals(body.id())).findFirst()
                    .orElseThrow().items().add(item, brings), fail ? "no_source" : null);
            };
        }
    }

    private SimBuild build(Host host, Map<Cell, String> cells, String item, int brings, int carries) {
        SimBuild b = new SimBuild(world, BuildRig.template(cells), BuildOptions.defaults(), List.of(), host.restock(item, brings));
        host.build[0] = b;
        b.add("a", new Cell(-6, 65, 4), Map.of(item, carries));
        return b.start();
    }

    @Test
    void aBuilderShortOfMaterialGetsItAndFinishes() {
        Host host = new Host();
        Map<Cell, String> cells = wall(8, PLANKS);
        SimBuild b = build(host, cells, PLANKS, 10, 6);
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(1, host.asked.size());
        assertEquals(10, host.asked.get(0).get(PLANKS));
        assertTrue(host.protectedSeen.get(0).containsAll(cells.keySet()), "the house is never gathered away");
        assertTrue(host.keepSeen.get(0).contains(PLANKS), "what the build still places is never given away");
    }

    @Test
    void aBuilderOutOfStoneMidWallGetsStoneAndFinishes() {
        Host host = new Host();
        SimBuild b = build(host, wall(12, STONE), STONE, 15, 9);
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(24, b.job.board().progress().correct());
        assertEquals(1, host.asked.size());
        assertTrue(host.asked.get(0).containsKey(STONE));
    }

    @Test
    void aFailedErrandIsTriedAgainAndFinishesWhenTheSecondWorks() {
        Host host = new Host();
        host.failures = 1;
        SimBuild b = build(host, wall(8, PLANKS), PLANKS, 10, 6);
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(2, host.asked.size());
    }

    /** Material unobtainable: the 2nd identical failure ends the job with the reason named, no more trying. */
    @Test
    void materialUnobtainableEndsWithANamedReason() {
        Host host = new Host();
        host.failures = 99;
        SimBuild b = build(host, wall(8, PLANKS), PLANKS, 10, 6);
        b.run(6000);
        assertEquals(JobStatus.FAILED, b.job.status());
        assertEquals("gather_failed", b.job.snapshot().get("stop"));
        assertEquals(2, host.asked.size());
        assertTrue(String.valueOf(b.job.snapshot().get("stall_reason")).contains("no_source"), String.valueOf(b.job.snapshot()));
        assertEquals(6, b.job.board().progress().correct());
    }
}
