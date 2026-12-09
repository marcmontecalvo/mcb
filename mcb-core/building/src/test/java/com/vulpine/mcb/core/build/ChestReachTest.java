package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.OwnerJob;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.SimWorld.DropMode;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * End-to-end chest reachability cases from issue #92 (P20 / P20b): bots move to chests by clearing lid blockers
 * (including on the other half of a double chest), pillaring up to floating chests (grabbing nearby dirt/stone
 * when empty-handed), and walking through front doors instead of giving up on reachable chests.
 */
class ChestReachTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final String STONE = "minecraft:stone";
    private static final String DIRT = "minecraft:dirt";
    private static final String COBBLE = "minecraft:cobblestone";

    private static SimWorld flatStone() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 63, -12), new Cell(18, 64, 12)), STONE);
        return w;
    }

    private static Map<Cell, String> fourPlanks() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 4; x++) cells.put(new Cell(x, 65, 4), PLANKS);
        return cells;
    }

    @Test
    void aDoubleChestBlockedOnTheOtherHalfIsOpenedDuringFetch() {
        SimWorld w = flatStone();
        Cell left = new Cell(10, 65, 0), right = new Cell(11, 65, 0);
        w.putContainer(left, "minecraft:chest[facing=north,type=left,waterlogged=false]", Map.of(PLANKS, 16));
        w.putContainer(right, "minecraft:chest[facing=north,type=right,waterlogged=false]", Map.of());
        Cell otherLid = right.offset(0, 1, 0);
        w.set(otherLid, DIRT);
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanks()), BuildOptions.defaults(), List.of(left));
        b.rig.ledger.observe(left, Map.of(PLANKS, 16), 0, "earlier");
        b.add("b0", new Cell(2, 65, 0), Map.of(DIRT, 16));
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(otherLid));
        assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"));
        assertTrue(b.sim.hub().events(0).stream().noneMatch(e -> e.type().equals("job_chest_unreachable")));
    }

    @Test
    void aDoubleChestBlockedOnTheOtherHalfIsClearedAndOpenedDuringSurvey() {
        SimWorld w = flatStone();
        Cell hole = new Cell(0, 64, 4);
        w.set(hole, "minecraft:air");
        Cell left = new Cell(10, 65, 0), right = new Cell(11, 65, 0);
        w.putContainer(left, "minecraft:chest[facing=north,type=left,waterlogged=false]", Map.of(DIRT, 8, PLANKS, 16));
        w.putContainer(right, "minecraft:chest[facing=north,type=right,waterlogged=false]", Map.of());
        Cell otherLid = right.offset(0, 1, 0);
        w.set(otherLid, DIRT);
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanks()), BuildOptions.defaults(), List.of(left));
        b.add("b0", new Cell(2, 65, 0), Map.of());
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(otherLid));
        assertEquals(DIRT, w.state(hole));
        assertTrue(b.sim.hub().events(0).stream().noneMatch(e -> e.type().equals("job_chest_unreachable")));
    }

    @Test
    void anUnreadChestWithCobblestoneOnItsLidIsClearedDuringSurvey() {
        SimWorld w = flatStone();
        Cell hole = new Cell(0, 64, 4);
        w.set(hole, "minecraft:air");
        Cell chest = new Cell(10, 65, 0);
        w.putContainer(chest, "minecraft:chest", Map.of(DIRT, 8, PLANKS, 16));
        w.set(chest.offset(0, 1, 0), COBBLE);
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanks()), BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(2, 65, 0), Map.of("minecraft:wooden_pickaxe", 1));
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(chest.offset(0, 1, 0)));
        assertTrue(Set.of(DIRT, COBBLE).contains(w.state(hole)), String.valueOf(w.state(hole)));
        assertTrue(b.rig.ledger.container(chest).orElseThrow().known());
        assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"));
        assertTrue(b.sim.hub().events(0).stream().noneMatch(e -> e.type().equals("job_chest_unreachable")));
    }

    @Test
    void aFloatingChestTenBlocksUpIsReachedByPillaringWithCarriedDirt() {
        for (boolean blockedLid : new boolean[] {false, true}) {
            SimWorld w = flatStone();
            Cell chest = new Cell(6, 75, 0);
            w.putContainer(chest, "minecraft:chest", Map.of(PLANKS, 16));
            if (blockedLid) w.set(chest.offset(0, 1, 0), DIRT);
            SimBuild b = new SimBuild(w, BuildRig.template(fourPlanks()), BuildOptions.defaults(), List.of(chest));
            b.add("b0", new Cell(2, 65, 0), Map.of(DIRT, 20));
            b.start();
            b.run(6000);
            assertEquals(JobStatus.DONE, b.job.status(),
                "blockedLid=" + blockedLid + " " + b.job.snapshot());
            assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"));
        }
    }

    @ParameterizedTest
    @EnumSource(DropMode.class)
    void aFloatingChestTenBlocksUpWithEmptyInventoryGrabsNearbyDirtAndPillarsUp(DropMode mode) {
        SimWorld w = flatStone().drops(mode);
        // Replace top surface patch around (-6..-2, 64, -2..2) with dirt over y=63 stone floor
        w.fill(Box.of(new Cell(-6, 64, -2), new Cell(-2, 64, 2)), DIRT);
        Cell chest = new Cell(6, 75, 0);
        w.putContainer(chest, "minecraft:chest", Map.of(PLANKS, 16));
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanks()), BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(0, 65, 0), Map.of());
        b.start();
        b.run(8000);
        assertEquals(JobStatus.DONE, b.job.status(),
            "mode=" + mode + " " + b.job.snapshot());
        assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"));
    }

    @Test
    void aChestInsideAnotherJobsHouseWithAFrontDoorIsReachedThroughTheDoor() {
        SimWorld w = flatStone();
        Set<Cell> houseCells = new HashSet<>();
        for (int x = 8; x <= 12; x++) {
            for (int z = -2; z <= 2; z++) {
                houseCells.add(new Cell(x, 64, z));
                w.set(new Cell(x, 68, z), COBBLE);
                houseCells.add(new Cell(x, 68, z));
                if (x == 8 || x == 12 || z == -2 || z == 2) {
                    for (int y = 65; y <= 67; y++) {
                        w.set(new Cell(x, y, z), COBBLE);
                        houseCells.add(new Cell(x, y, z));
                    }
                }
            }
        }
        Cell doorLow = new Cell(8, 65, 0), doorHigh = new Cell(8, 66, 0);
        w.set(doorLow, "minecraft:oak_door[facing=west,half=lower,hinge=left,open=false]");
        w.set(doorHigh, "minecraft:oak_door[facing=west,half=upper,hinge=left,open=false]");
        Cell chest = new Cell(10, 65, 0);
        w.putContainer(chest, "minecraft:chest", Map.of(PLANKS, 16));
        Set<Cell> solidWalls = new HashSet<>(houseCells);
        solidWalls.remove(doorLow);
        solidWalls.remove(doorHigh);
        solidWalls.removeIf(c -> c.y() == 64);

        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanks()), BuildOptions.defaults(), List.of(chest));
        b.sim.start(new OwnerJob(houseCells), List.of());
        b.add("b0", new Cell(2, 65, 0), Map.of());
        b.start();
        b.run(6000);

        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell wall : solidWalls) assertEquals(COBBLE, w.state(wall), "wall untouched: " + wall);
    }

    @Test
    void aSurveyHinderedByAnotherJobWaitsWithoutMarkingTheChestUnreachable() {
        SimWorld w = flatStone();
        w.fill(Box.of(new Cell(8, 64, -12), new Cell(8, 75, 12)), "minecraft:bedrock");
        Set<Cell> plug = Set.of(new Cell(8, 65, 0), new Cell(8, 66, 0));
        plug.forEach(c -> w.set(c, DIRT));
        Cell hole = new Cell(0, 64, 4);
        w.set(hole, "minecraft:air");
        Cell chest = new Cell(12, 65, 0);
        w.putContainer(chest, "minecraft:chest", Map.of(DIRT, 8, PLANKS, 16));
        SimBuild b = new SimBuild(w, BuildRig.template(fourPlanks()), BuildOptions.defaults(), List.of(chest));
        b.sim.start(new OwnerJob(plug), List.of());
        b.add("b0", new Cell(2, 65, 0), Map.of());
        b.start();
        b.run(400);
        assertEquals(JobStatus.RUNNING, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(), b.job.snapshot().get("unreachable_chests"));
        assertTrue(b.sim.hub().events(0).stream().noneMatch(e -> e.type().equals("job_chest_unreachable")));

        b.sim.hub().cancel(OwnerJob.ID, "done");
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(DIRT, w.state(hole));
    }
}
