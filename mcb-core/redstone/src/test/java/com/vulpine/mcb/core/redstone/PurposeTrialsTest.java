package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.redstone.purpose.Scene;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Bodies find out whether the machines of a build do what they are for. */
class PurposeTrialsTest {
    private static final String LEVER = "minecraft:lever[face=floor,facing=north,powered=%s]", LAMP = "minecraft:redstone_lamp[lit=%s]", HOPPER = "minecraft:hopper[enabled=true,facing=down]",
            CHEST = "minecraft:chest[facing=north,type=single,waterlogged=false]";
    private static final Cell A = new Cell(0, 64, 0), LIT = new Cell(1, 64, 0), B = new Cell(20, 64, 0), DARK = new Cell(21, 64, 0), TOP = new Cell(40, 66, 0), LOW = new Cell(40, 64, 0);
    private final MemoryWorld world = new MemoryWorld();
    private final Map<Cell, String> plan = new LinkedHashMap<>();
    private final Map<Cell, Map<String, Integer>> chests = Map.of(TOP, new LinkedHashMap<>(), LOW, new LinkedHashMap<>(Map.of("minecraft:cobblestone", 9)));

    PurposeTrialsTest() {
        drawn(A, LEVER.formatted(false));
        drawn(LIT, LAMP.formatted(false));
        drawn(B, LEVER.formatted(true));
        drawn(DARK, LAMP.formatted(true));
        drawn(TOP, CHEST);
        drawn(TOP.offset(0, -1, 0), HOPPER);
        drawn(LOW, CHEST);
        drawn(new Cell(60, 64, 0), "minecraft:repeater[delay=1,facing=north,locked=false,powered=false]");
        drawn(new Cell(61, 64, 0), "minecraft:note_block[instrument=harp,note=0,powered=false]");
    }

    private void drawn(Cell c, String state) {
        plan.put(c, state);
        world.set(c, state);
    }

    /** The first lever lights its lamp, the wire of the second is cut, and what is put into the upper chest comes into the lower one. */
    private ScriptedBody body(String id) {
        ScriptedBody body = new ScriptedBody(id);
        body.inventory(new Inventory(Map.of("minecraft:cobblestone", 64), 30));
        body.onCall(call -> {
            Cell c = call.args().getFirst() instanceof Cell at ? at : null;
            if (call.op().equals("useBlock")) {
                boolean on = !"true".equals(BlockState.property(world.state(c), "powered"));
                world.set(c, LEVER.formatted(on));
                if (c.equals(A)) world.set(LIT, LAMP.formatted(on));
            }
            if (call.op().equals("container")) {
                @SuppressWarnings("unchecked")
                Map<String, Integer> items = (Map<String, Integer>) call.args().get(2);
                if (call.args().get(1) == Body.ContainerOp.DEPOSIT) items.forEach((item, n) -> chests.get(LOW).merge(item, n, Integer::sum));
                if (call.args().get(1) == Body.ContainerOp.WITHDRAW) items.forEach((item, n) -> chests.get(c).merge(item, -n, Integer::sum));
                call.handle().transfer(null, "", chests.get(c), items);
                return;
            }
            call.handle().done("");
        });
        return body;
    }

    private CheckCircuitsJob job(boolean slow) {
        return new CheckCircuitsJob("c", plan, world, 40).telling(Map.of()).proving(new Scene(world, (x, y, z, r) -> List.of(), (x, y, z, r) -> List.of()), slow, null);
    }

    private static Map<?, ?> row(CheckCircuitsJob job, String is, int x) {
        return ((List<?>) job.snapshot().get("purposes")).stream().map(r -> (Map<?, ?>) r).filter(r -> r.get("is").equals(is) && ((List<?>) r.get("at")).getFirst().equals(x)).findFirst().orElseThrow();
    }

    @Test
    void eachMachineIsToldWithWhetherItDoesItsJob() {
        CheckCircuitsJob job = job(false);
        job.join(body("b1"));
        job.join(body("b2"));
        for (int t = 0; t < 6_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(true, row(job, "lights", 0).get("works"));
        assertEquals(false, row(job, "lights", 20).get("works"));
        assertTrue(row(job, "lights", 20).get("saw").toString().contains("no lamp changes"));
        assertEquals(true, row(job, "item mover", 40).get("works"), row(job, "item mover", 40).toString());
        assertEquals(Map.of("minecraft:cobblestone", 9), chests.get(LOW)); // what was put in is taken out again
        assertNull(row(job, "unknown", 60).get("works"));
        assertEquals("nobody knows what it should do", row(job, "unknown", 60).get("saw"));
        assertEquals(LEVER.formatted(false), world.state(A));
        assertEquals(LEVER.formatted(true), world.state(B));
    }

    @Test
    void withoutBeingAskedNobodyTouchesAnything() {
        ScriptedBody body = body("b1");
        CheckCircuitsJob job = new CheckCircuitsJob("c", plan, world, 40).telling(Map.of());
        job.join(body);
        for (int t = 0; t < 1_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status());
        assertTrue(body.calls().isEmpty());
        assertEquals("not tried", row(job, "lights", 0).get("saw"));
    }

    @Test
    void whatNobodyGetsToIsNotCalledBroken() {
        ScriptedBody body = new ScriptedBody("b1");
        body.onCall(call -> call.handle().fail("unreachable", "no way there"));
        CheckCircuitsJob job = job(false);
        job.join(body);
        for (int t = 0; t < 3_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status());
        assertNull(row(job, "lights", 0).get("works"));
        assertTrue(row(job, "lights", 0).get("saw").toString().contains("unreachable"));
    }

    @Test
    void whatABodyThatLeavesHadBegunIsDoneByTheNext() {
        ScriptedBody first = new ScriptedBody("b1"), second = body("b2");
        CheckCircuitsJob job = job(false);
        job.join(first);
        for (int t = 0; t < 150; t++) job.tick(t);
        assertEquals("proving", job.snapshot().get("stage"));
        job.join(second);
        job.leave("b1");
        for (int t = 150; t < 6_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(true, row(job, "lights", 0).get("works"));
        CheckCircuitsJob stopped = job(false);
        stopped.join(first);
        for (int t = 0; t < 150; t++) stopped.tick(t);
        stopped.suspend("b1", "guard");
        stopped.tick(150);
        stopped.resume("b1");
        stopped.cancel("stop");
        assertEquals(JobStatus.CANCELLED, stopped.status());
    }

    @Test
    void whatARequestSaysIsRead() {
        assertTrue(CheckCircuitsJob.asks(Map.of("prove", true), "prove"));
        assertThrows(IllegalArgumentException.class, () -> CheckCircuitsJob.asks(Map.of("prove", "yes"), "prove"));
    }
}
