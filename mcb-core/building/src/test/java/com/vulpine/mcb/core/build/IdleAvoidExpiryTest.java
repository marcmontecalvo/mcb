package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body that is idle only because every stand it could use is being left alone picks the work up again the tick the
 * last of them lapses, whatever else was avoided or lapsed on that tick, and does not look again before.
 */
class IdleAvoidExpiryTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final Cell CELL = new Cell(0, 65, 0), FEET = new Cell(0, 65, 2);
    private static final long LAPSE = Deferrals.AVOID_TICKS;

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final BuildRig rig = new BuildRig(world, hub);
    private final ScriptedBody body = new ScriptedBody("a").pose(Puppet.at(FEET)).inventory(Puppet.items(PLANKS, 4));
    private final BuildJob job;
    private long tick;

    IdleAvoidExpiryTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        job = rig.job(BuildRig.template(Map.of(CELL, PLANKS)), BuildOptions.defaults());
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(body));
    }

    /** Every stand anywhere near the cell is left alone from {@code at}, bar the ones {@code except} names. */
    private void avoidAll(long at, Cell... except) {
        List<Cell> spared = List.of(except);
        for (int x = -8; x <= 8; x++) {
            for (int y = 64; y <= 67; y++) {
                for (int z = -8; z <= 8; z++) {
                    Cell stand = new Cell(x, y, z);
                    if (!spared.contains(stand)) job.crew().deferrals.avoid(CELL, stand, at);
                }
            }
        }
    }

    private long calls(String op) {
        return body.calls().stream().filter(k -> k.op().equals(op)).count();
    }

    private void step() {
        hub.tick(++tick);
        Puppet.play(body, world);
    }

    private void until(long at) {
        while (tick < at) step();
    }

    @Test
    void aBodyThatHadOnlyAvoidedStandsWorksOnceTheyLapse() {
        avoidAll(0);
        until(LAPSE - 1);
        assertEquals(0, calls("placeBlock") + calls("goTo"), "everything it could do was left alone: " + body.calls());
        assertEquals("idle", bodyState());
        for (int i = 0; i < 3; i++) step(); // the tick they lapse and the ones after
        assertTrue(calls("placeBlock") + calls("goTo") > 0, "it took the work up: " + body.calls());
        while (!job.status().terminal() && tick < 2 * LAPSE) step();
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals(PLANKS, world.state(CELL));
    }

    /**
     * Another body leaves a stand alone on the very tick the last stand of this one's lapses: the number of stands
     * being avoided is the same as before, and the body must still look again.
     */
    @Test
    void aBodyIsWokenByTheLastAvoidLapsingOnTheTickAnotherBodyAvoidsAnotherStand() {
        avoidAll(0);
        until(100); // the stands but one are left alone for another LAPSE; the one stays as it was
        avoidAll(100, FEET);
        until(LAPSE - 1);
        assertEquals(0, calls("placeBlock") + calls("goTo"), body.calls().toString());
        // tick LAPSE: the stand at its feet lapses, and (meanwhile) another body's walk blames a stand far away
        job.crew().deferrals.avoid(new Cell(100, 65, 100), new Cell(101, 65, 100), LAPSE);
        for (int i = 0; i < 3; i++) step();
        assertTrue(calls("placeBlock") + calls("goTo") > 0, "it took the work up when its stand lapsed: " + body.calls());
        while (!job.status().terminal() && tick < 3 * LAPSE) step();
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
    }

    private String bodyState() {
        Map<?, ?> bodies = (Map<?, ?>) job.snapshot().get("bodies");
        return String.valueOf(((Map<?, ?>) bodies.get("a")).get("state"));
    }
}
