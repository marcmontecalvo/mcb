package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A build job reads its crew's chests near the template, including one learned while it runs, and keeps them standing. */
class BuildCrewTest {
    static final String PLANKS = BuildJobTest.PLANKS;
    static final String CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]";

    final MemoryWorld world = new MemoryWorld();
    final JobHub hub = new JobHub();
    final BuildRig rig = new BuildRig(world, hub);
    final CrewStock stock = rig.ledger.stock();
    long tick;

    BuildCrewTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), BuildJobTest.STONE);
    }

    BuildJob start(ScriptedBody... bodies) {
        BuildJob job = rig.job(BuildRig.template(BuildJobTest.row(3)), BuildOptions.defaults());
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(bodies));
        return job;
    }

    void step() {
        hub.tick(++tick);
    }

    private void seen(Cell chest, int planks) {
        world.set(chest, CHEST);
        stock.observe(chest, Map.of(PLANKS, planks), tick, "crewmate");
    }

    private static boolean walkedTo(ScriptedBody b, Cell c) {
        return b.calls().stream().anyMatch(k -> k.op().equals("goTo") && String.valueOf(k.args().get(0)).contains(c.toString()));
    }

    @Test
    void theScopeIsWithin64OfTheTemplateAndNotInsideIt() {
        Cell near = new Cell(12, 65, 12), far = new Cell(70, 65, 0), inside = new Cell(1, 65, 0);
        start(BuildJobTest.body("a", new Cell(1, 65, 2), PLANKS, 4));
        assertTrue(rig.ledger.inScope(near));
        assertTrue(rig.ledger.inScope(new Cell(66, 65, 0)), "64 out from the box's edge");
        assertFalse(rig.ledger.inScope(far));
        assertFalse(rig.ledger.inScope(inside));
    }

    @Test
    void aChestLearnedMidBuildIsUsedAndKeptStanding() {
        Cell chest = new Cell(12, 65, 12);
        ScriptedBody a = BuildJobTest.body("a", new Cell(0, 65, 3));
        BuildJob job = start(a);
        for (int i = 0; i < 3; i++) step();
        assertFalse(walkedTo(a, chest));
        assertFalse(job.owns(chest));

        seen(chest, 16);
        for (int i = 0; i < 3; i++) step();
        assertTrue(walkedTo(a, chest), a.calls().toString());
        assertTrue(job.owns(chest), "a crew's chest the job reads is protected like a supply chest");
        assertTrue(job.protectedCells().contains(chest));
        assertTrue(hub.ownedByOther("g", "minecraft:overworld", chest));
    }

    @Test
    void ownsReadsTheCrewsContainersOnceATick() {
        int[] reads = {0};
        WorldView counted = c -> {
            reads[0]++;
            return world.state(c);
        };
        JobHub own = new JobHub();
        BuildRig counting = new BuildRig(counted, own);
        for (int i = 0; i < 10; i++) {
            Cell c = new Cell(-10 + 2 * i, 65, 12);
            world.set(c, CHEST);
            counting.ledger.stock().observe(c, Map.of(PLANKS, 1), 0, "crewmate");
        }
        BuildJob job = counting.job(BuildRig.template(BuildJobTest.row(3)), BuildOptions.defaults());
        world.listen(job.changes());
        own.start(job, "minecraft:overworld", List.of(BuildJobTest.body("a", new Cell(1, 65, 2), PLANKS, 4)));
        own.tick(1);

        reads[0] = 0;
        for (int i = 0; i < 1000; i++) job.owns(new Cell(i % 40 - 20, 65, i / 40));
        assertTrue(reads[0] < 50, reads[0] + " world reads for 1000 cells asked in one tick");

        Cell learned = new Cell(12, 65, -10);
        world.set(learned, CHEST);
        counting.ledger.stock().observe(learned, Map.of(PLANKS, 1), 1, "crewmate");
        own.tick(2);
        assertTrue(job.owns(learned), "the next tick reads the crew's containers again");
    }

    @Test
    void aChestLearnedInTheMiddleOfATickIsKeptStandingAtOnce() {
        BuildJob job = start(BuildJobTest.body("a", new Cell(1, 65, 2), PLANKS, 4));
        step();
        Cell elsewhere = new Cell(-10, 65, 12);
        assertFalse(job.owns(elsewhere), "this tick's containers are read");
        Cell learned = new Cell(12, 65, -10);
        seen(learned, 3);
        assertTrue(job.owns(learned), "learned after that read, and no tick since");
        assertTrue(job.protectedCells().contains(learned));
        Cell told = new Cell(-8, 65, 12);
        world.set(told, CHEST);
        rig.ledger.addContainer(told);
        assertTrue(job.owns(told), "one the job is told of mid-tick as well");
    }

    @Test
    void bothHalvesOfADoubleChestAreKeptStanding() {
        Cell left = new Cell(12, 65, 12), right = new Cell(13, 65, 12); // a north-facing left half joins to its east
        world.set(left, "minecraft:chest[facing=north,type=left,waterlogged=false]");
        world.set(right, "minecraft:chest[facing=north,type=right,waterlogged=false]");
        BuildJob job = start(BuildJobTest.body("a", new Cell(1, 65, 2), PLANKS, 4));
        stock.observe(left, Map.of(PLANKS, 1), tick, "crewmate");
        assertEquals(1, rig.ledger.containers().size());
        step(); // the job reads its crew's containers once a tick
        assertTrue(job.owns(left) && job.owns(right));
    }
}
