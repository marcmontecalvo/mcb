package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A body tries the clock: it walks to the lever and throws it, and a lamp blinks while the lever is on. */
class TryDeviceJobTest {
    private static final Cell LEVER = new Cell(0, 65, 0), LAMP = new Cell(4, 65, 0);
    private final MemoryWorld world = new MemoryWorld();
    private final ScriptedBody body = new ScriptedBody("b1");
    private boolean on;

    private TryDeviceJob job() {
        lever(false);
        lamp(false);
        return new TryDeviceJob("t", new Standing(Devices.get("repeater_clock"), new Cell(0, 64, 0), 0, false), world, (x, y, z, r) -> List.of());
    }

    private void lever(boolean powered) {
        on = powered;
        world.set(LEVER, "minecraft:lever[face=floor,facing=north,powered=" + powered + "]");
    }

    private void lamp(boolean lit) {
        world.set(LAMP, "minecraft:redstone_lamp[lit=" + lit + "]");
    }

    private void run(TryDeviceJob job, int ticks) {
        for (int t = 0; t < ticks && !job.status().terminal(); t++) {
            lamp(on && t / 18 % 2 == 0);
            job.tick(t);
        }
    }

    private void plays() {
        body.onCall(call -> {
            if (call.op().equals("useBlock")) lever(!on);
            call.handle().done("");
        });
    }

    /** The lever of the 8 x 8 door is on a platform with no way up: a creative bot that tried it later stood below (December 25). */
    @Test
    void aCreativeBodyDoesNotWalkThere() {
        plays();
        com.vulpine.mcb.core.body.Body creative = (com.vulpine.mcb.core.body.Body) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[] {com.vulpine.mcb.core.body.Body.class}, (proxy, method, args) -> method.getName().equals("creative") ? true : method.invoke(body, args));
        TryDeviceJob job = job().flying(() -> new com.vulpine.mcb.core.reach.ReachWorld(world, com.vulpine.mcb.core.reach.ShapeTable.vanilla(),
            com.vulpine.mcb.core.reach.BlockTable.vanilla()));
        job.join(creative);
        run(job, 300);
        assertTrue(body.calls().stream().noneMatch(c -> c.args().getFirst() instanceof Goal.Reach), body.calls().toString());
        assertTrue(body.calls().stream().anyMatch(c -> c.op().equals("useBlock")), body.calls().toString());
        TryDeviceJob walks = job();
        walks.join(creative);
        run(walks, 300);
        assertTrue(body.calls().stream().anyMatch(c -> c.args().getFirst() instanceof Goal.Reach));
    }

    @Test
    void itThrowsTheLeverTwiceAndSaysTheClockWorks() {
        plays();
        TryDeviceJob job = job();
        job.join(body);
        run(job, 2_000);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(List.of("goTo", "useBlock", "goTo", "useBlock"), body.calls().stream().map(ScriptedBody.Call::op).toList());
        assertEquals(LEVER, ((Goal.Reach) body.calls().getFirst().args().getFirst()).target());
        assertEquals(3, job.snapshot().get("done"));
        assertEquals(3, job.snapshot().get("total"));
    }

    @Test
    void aClockThatDoesNotTickFailsWithWhatWasSeen() {
        body.onCall(call -> call.handle().done("")); // the click changes nothing
        TryDeviceJob job = job();
        job.join(body);
        run(job, 2_000);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("does_not_work", job.snapshot().get("reason"));
        assertTrue(job.snapshot().get("detail").toString().contains("turned 0 times"), job.snapshot().toString());
    }

    @Test
    void aSwitchNobodyGetsToIsToldAfterTheSecondTime() {
        body.onCall(call -> call.handle().fail("unreachable", "no way there"));
        TryDeviceJob job = job();
        job.join(body);
        run(job, 2_000);
        assertEquals("unreachable", job.snapshot().get("reason"));
        assertEquals(2, body.calls().size());
    }

    @Test
    void aBodyThatIsTakenAwayAfterItsClickDoesNotClickAgain() {
        body.onCall(call -> {
            if (call.op().equals("goTo")) call.handle().done("");
            else lever(!on);
        });
        TryDeviceJob job = job();
        job.join(body);
        run(job, 60);
        assertTrue(on);
        job.suspend("b1", "guard");
        body.cancel();
        job.resume("b1");
        run(job, 100);
        assertEquals(1, body.calls().stream().filter(c -> c.op().equals("useBlock")).count());
    }

    @Test
    void withNobodyLeftItFailsAndCancelledItStopsTheBody() {
        TryDeviceJob job = job();
        job.join(body);
        run(job, 60);
        job.cancel("stop");
        assertEquals(JobStatus.CANCELLED, job.status());
        assertEquals("cancelled", body.last().reason());
        TryDeviceJob alone = job();
        alone.join(body);
        alone.leave("b1");
        alone.tick(1);
        assertEquals("no_bodies", alone.snapshot().get("reason"));
    }

    @Test
    void whatTheBodyDoesNotCarryIsNotTried() {
        TryDeviceJob job = new TryDeviceJob("t", new Standing(Devices.get("item_sorter"), new Cell(0, 64, 0), 0, false), world, (x, y, z, r) -> List.of());
        body.onCall(call -> call.handle().done(""));
        job.join(body);
        for (int t = 0; t < 500; t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(List.of("a mixed load is sorted", "and so is a second one"), job.snapshot().get("untried"));
    }

    @Test
    void aRequestNamesTheDeviceAndWhereItStands() {
        var asked = Map.<String, Object>of("device", "repeater_clock", "origin", List.of(0, 64, 0), "rotation", 90);
        assertEquals("try_device", TryDeviceJob.read("t", asked, world, (x, y, z, r) -> List.of()).kind());
        for (var wrong : List.of(Map.<String, Object>of("device", "x", "origin", List.of(0, 64, 0)),
                Map.<String, Object>of("device", "repeater_clock"),
                Map.<String, Object>of("device", "repeater_clock", "origin", List.of(0, 64, 0), "rotation", 45))) {
            assertThrows(IllegalArgumentException.class, () -> TryDeviceJob.read("t", wrong, world, (x, y, z, r) -> List.of()));
        }
    }
}
