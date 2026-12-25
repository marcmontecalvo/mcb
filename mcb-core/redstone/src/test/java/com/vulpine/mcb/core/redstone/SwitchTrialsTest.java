package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Bodies use the levers and buttons of a build and see what reacts. */
class SwitchTrialsTest {
    private static final String LEVER = "minecraft:lever[face=floor,facing=north,powered=%s]", LAMP = "minecraft:redstone_lamp[lit=%s]",
            BUTTON = "minecraft:stone_button[face=floor,facing=north,powered=false]";
    private static final Cell A = new Cell(0, 64, 0), LIT = new Cell(1, 64, 0), B = new Cell(20, 64, 0), DARK = new Cell(21, 64, 0);
    private final MemoryWorld world = new MemoryWorld();
    private final Map<Cell, String> plan = new LinkedHashMap<>();

    SwitchTrialsTest() {
        drawn(A, LEVER.formatted(false));
        drawn(LIT, LAMP.formatted(false));
        drawn(B, LEVER.formatted(true));
        drawn(DARK, LAMP.formatted(true));
        drawn(new Cell(40, 64, 0), BUTTON); // for its looks
        drawn(new Cell(60, 64, 0), LEVER.formatted(false)); // a handle of two levers, on nothing that hears them
        drawn(new Cell(60, 66, 0), LEVER.formatted(true));
    }

    private void drawn(Cell c, String state) {
        plan.put(c, state);
        world.set(c, state);
    }

    /** The first lever lights its lamp; the wire of the second is cut. */
    private ScriptedBody body(String id) {
        ScriptedBody body = new ScriptedBody(id);
        body.onCall(call -> {
            if (call.op().equals("useBlock")) {
                Cell c = (Cell) call.args().getFirst();
                boolean on = !"true".equals(BlockState.property(world.state(c), "powered"));
                world.set(c, LEVER.formatted(on));
                if (c.equals(A)) world.set(LIT, LAMP.formatted(on));
            }
            call.handle().done("");
        });
        return body;
    }

    private Map<?, ?> run(CheckCircuitsJob job) {
        for (int t = 0; t < 3_000 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        return (Map<?, ?>) job.snapshot().get("switches");
    }

    private CheckCircuitsJob job() {
        return new CheckCircuitsJob("c", plan, world, 40).usingSwitches(() -> new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()));
    }

    @Test
    void whatReactsAndWhatDoesNotIsToldAndEveryLeverIsPutBack() {
        CheckCircuitsJob job = job();
        ScriptedBody body = body("b1");
        job.join(body);
        Map<?, ?> told = run(job);
        assertEquals(2, told.get("used"));
        assertEquals(1, told.get("react"));
        assertEquals(List.of(List.of(20, 64, 0)), told.get("dead"));
        assertEquals(List.of(), told.get("unreached"));
        assertEquals(2, told.get("for_looks"));
        for (var e : plan.entrySet()) assertEquals(e.getValue(), world.state(e.getKey()));
        assertEquals(4, body.calls().stream().filter(c -> c.op().equals("useBlock")).count());
        assertTrue(((Goal.Reach) body.calls().getFirst().args().getFirst()).target().equals(A));
        assertEquals(true, job.snapshot().get("as_drawn"));
    }

    @Test
    void twoBodiesShareTheMachines() {
        CheckCircuitsJob job = job();
        ScriptedBody one = body("b1"), two = body("b2");
        job.join(one);
        job.join(two);
        assertEquals(2, run(job).get("used"));
        assertEquals(2, one.calls().stream().filter(c -> c.op().equals("useBlock")).count());
        assertEquals(2, two.calls().stream().filter(c -> c.op().equals("useBlock")).count());
    }

    @Test
    void aSwitchNobodyGetsToIsNamedAfterTheSecondTime() {
        CheckCircuitsJob job = job();
        ScriptedBody body = new ScriptedBody("b1");
        body.onCall(call -> call.handle().fail("unreachable", ""));
        job.join(body);
        Map<?, ?> told = run(job);
        assertEquals(0, told.get("used"));
        assertEquals(List.of(Map.of("pos", List.of(0, 64, 0), "why", "unreachable"), Map.of("pos", List.of(20, 64, 0), "why", "unreachable")), told.get("unreached"));
        assertEquals(4, body.calls().size());
    }

    @Test
    void aBodyThatLeavesHandsItsMachineOn() {
        CheckCircuitsJob job = job();
        ScriptedBody gone = new ScriptedBody("b1"); // it never gets there
        job.join(gone);
        for (int t = 0; t < 200; t++) job.tick(t);
        assertFalse(job.status().terminal());
        ScriptedBody next = body("b2");
        job.join(next);
        job.leave("b1");
        assertEquals(2, run(job).get("used"));
    }

    @Test
    void withoutBeingAskedNobodyTouchesAnything() {
        CheckCircuitsJob job = new CheckCircuitsJob("c", plan, world, 40);
        ScriptedBody body = body("b1");
        job.join(body);
        for (int t = 0; t < 500; t++) job.tick(t);
        assertTrue(body.calls().isEmpty());
        assertFalse(job.snapshot().containsKey("switches"));
    }
}
