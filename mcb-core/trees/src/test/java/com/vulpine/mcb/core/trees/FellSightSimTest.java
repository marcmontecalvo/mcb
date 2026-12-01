package com.vulpine.mcb.core.trees;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A tree whose logs are behind leaves, felled by a simulated body that judges every break as the game does. */
class FellSightSimTest {
    private static final String LOG = "minecraft:oak_log[axis=y]", AIR = "minecraft:air", GRASS = "minecraft:grass_block";
    private static final String LEAF = "minecraft:oak_leaves[distance=1,persistent=true,waterlogged=false]";

    private final SimWorld world = new SimWorld();
    private final Simulation sim = new Simulation(world);
    private final List<String> refusals = new ArrayList<>();
    private final List<String> broken = new ArrayList<>();
    private Task.Status status;
    private long ticks;

    /** The numbers of a live run: logs of a trunk at (90, 69..71, -46), leaves between it and a body to the west. */
    private Fell scene(Cell feet) {
        world.fill(new Box(new Cell(80, 67, -56), new Cell(100, 67, -36)), GRASS);
        for (int y = 69; y <= 71; y++) world.set(new Cell(90, y, -46), LOG);
        world.set(new Cell(88, 69, -47), LEAF);
        world.set(new Cell(88, 70, -48), LEAF);
        SimBody body = sim.addBody("b", feet);
        Tree tree = Trees.treeAt(world, new Cell(90, 69, -46), c -> false);
        return felling(body, tree);
    }

    private Fell felling(SimBody body, Tree tree) {
        return new Fell(body, world, tree, WalkRules.OPEN,
            (pose, cell) -> new ReachCheck(sim.reachWorld()).breakFrom(ReachCheck.eye(pose), cell).ok());
    }

    private void play(Fell fell) {
        for (int tick = 1; tick < 600; tick++) {
            status = fell.tick(tick);
            Fell.Ended ended = fell.ended();
            if (ended != null && ended.op().equals("breakBlock")) {
                if (ended.ok()) broken.add(ended.target().text());
                else refusals.add(ended.reason());
            }
            if (status != Task.Status.RUNNING) {
                ticks = tick;
                return;
            }
            sim.step();
        }
        throw new AssertionError("never ended: " + refusals + broken);
    }

    @Test
    void logsBehindLeavesAreNeverProbedTheLeafInTheWayIsCutFirst() {
        Fell fell = scene(new Cell(86, 68, -49));
        play(fell);
        assertEquals(Task.Status.DONE, status);
        assertEquals(List.of(), refusals, "no break was sent to find out whether a log can be seen");
        for (int y = 69; y <= 71; y++) assertEquals(AIR, world.state(new Cell(90, y, -46)));
        assertTrue(fell.left().isEmpty());
        // two refused probes and 249 ticks before the body's verdict was asked first
        assertTrue(ticks <= 249, "ticks " + ticks);
        // the top log is no longer in reach from here: the walk to it takes it down
        assertEquals(List.of("88,69,-47", "90,69,-46", "90,70,-46"), broken);
    }
}
