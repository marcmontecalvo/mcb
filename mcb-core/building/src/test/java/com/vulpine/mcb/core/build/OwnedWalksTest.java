package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.OwnerJob;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The walks of a build job do not cut through what another running job owns, as a goto and a follower do not. */
class OwnedWalksTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final Cell CHEST = new Cell(12, 65, 0);
    /** The way to the chest: two cells of dirt in a bedrock wall across the whole floor. */
    private static final Set<Cell> PLUG = Set.of(new Cell(8, 65, 0), new Cell(8, 66, 0));

    private static SimWorld world() {
        return world("minecraft:dirt");
    }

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

    @Test
    void aBuildDigsThroughWhatNobodyOwns() {
        SimWorld w = world();
        SimBuild b = build(w).start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(PLUG, cut(w), "through the plug is the only way to the chest");
    }

    /** With no other way to the chest, the build waits on the owner (BuildWaitsTest) and does not end. */
    @Test
    void aBuildLeavesTheCellsAnotherJobOwns() {
        SimWorld w = world();
        SimBuild b = build(w);
        b.sim.start(new OwnerJob(PLUG), List.of());
        b.start();
        b.run(3000);
        assertEquals(Set.of(), cut(w), "the plug is another job's: " + b.job.snapshot());
        assertEquals(JobStatus.RUNNING, b.job.status(), String.valueOf(b.job.snapshot()));
        assertNull(b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
    }

    /**
     * When a chest is genuinely unreachable, the report names both the unreachable chest and the shortfall of items
     * still missing for the build (so a player can bring either or unblock the chest).
     */
    @Test
    void aBlockedBuildNamesBothTheUnreachableChestAndItsShortfall() {
        SimWorld w = world("minecraft:bedrock"); // nobody can cut it
        SimBuild b = build(w);
        b.start();
        b.run(3000);
        Map<String, Object> snap = b.job.snapshot();
        assertEquals("gather_failed", snap.get("stop"), String.valueOf(snap));
        assertEquals(List.of(CHEST.text()), snap.get("unreachable_chests"), String.valueOf(snap));
        assertEquals(Map.of(PLANKS, 4), snap.get("shortfall"), String.valueOf(snap));
        var told = b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_shortfall")).toList();
        assertEquals(1, told.size(), "shortfall event is still reported: " + b.sim.hub().events(0));
        var unreachable = b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_chest_unreachable")).toList();
        assertEquals(1, unreachable.size(), String.valueOf(b.sim.hub().events(0)));
        assertEquals(List.of(CHEST.text()), unreachable.get(0).data().get("chests"));
    }

    /**
     * A near chest holds only part of the planks; the other chest is behind bedrock. Both the unreachable chest and
     * the shortfall of the still-missing planks are reported.
     */
    @Test
    void aFetchThatGainedSomeAndCouldNotReachTheOtherChestReportsBoth() {
        SimWorld w = world("minecraft:bedrock");
        Cell near = new Cell(2, 65, -3);
        w.putContainer(near, "minecraft:chest", Map.of(PLANKS, 2));
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) cells.put(new Cell(x, 65, 4), PLANKS);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(near, CHEST));
        b.add("b0", new Cell(2, 65, 0), Map.of());
        b.start();
        b.run(3000);
        Map<String, Object> snap = b.job.snapshot();
        assertEquals("gather_failed", snap.get("stop"), String.valueOf(snap));
        assertEquals(List.of(CHEST.text()), snap.get("unreachable_chests"), String.valueOf(snap));
        assertEquals(Map.of(PLANKS, 2), snap.get("shortfall"), String.valueOf(snap));
        var told = b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_shortfall")).toList();
        assertEquals(1, told.size(), String.valueOf(b.sim.hub().events(0)));
    }

    @Test
    void aBuildWhoseChestWasReadNeverCallsItUnreachable() {
        SimWorld w = world();
        SimBuild b = build(w).start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"));
    }

    @Test
    void theWayIsTakenOnceTheOwnerHasEnded() {
        SimWorld w = world();
        SimBuild b = build(w);
        b.sim.start(new OwnerJob(PLUG), List.of());
        assertTrue(b.sim.hub().cancel(OwnerJob.ID, "over"));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(PLUG, cut(w));
    }

    @Test
    void aBuildAsksAboutTheDimensionItWorksIn() {
        SimWorld w = world();
        SimBuild b = build(w);
        b.sim.hub().register("owner", (request, context) -> new OwnerJob(PLUG));
        b.sim.hub().start(new JobRequest(OwnerJob.ID, "owner", Map.of()), new SimWorld().dimension("minecraft:the_nether"), List.of());
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(PLUG, cut(w), "the Nether's job keeps nothing of this world");
    }
}
