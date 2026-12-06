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

    /** Every log of the scene's column the walk (not a break of the task) took down, and the cells of the scene still logs. */
    private final List<String> walkBroke = new ArrayList<>();
    private List<Cell> logsStanding() {
        List<Cell> out = new ArrayList<>();
        for (int y = 60; y <= 80; y++) {
            for (int x = 85; x <= 95; x++) {
                for (int z = -51; z <= -41; z++) {
                    Cell c = new Cell(x, y, z);
                    if (LOG.equals(world.state(c))) out.add(c);
                }
            }
        }
        return out;
    }

    private void play(Fell fell) {
        List<Cell> before = logsStanding();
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
            boolean walking = fell.action() != null && !fell.op().equals("breakBlock");
            sim.step();
            List<Cell> after = logsStanding();
            if (walking) {
                for (Cell c : before) if (!after.contains(c)) walkBroke.add(c.text());
            }
            before = after;
        }
        throw new AssertionError("never ended: " + refusals + broken);
    }

    /** The body is sealed in a bedrock tunnel whose only way on is through a log that is not the task's to break. */
    @Test
    void aTreeWhoseOnlyStandIsThroughALogFailsWithoutBreakingItByWalking() {
        world.fill(new Box(new Cell(80, 67, -56), new Cell(100, 67, -36)), GRASS);
        world.fill(new Box(new Cell(84, 67, -47), new Cell(89, 70, -45)), "minecraft:bedrock");
        world.fill(new Box(new Cell(85, 68, -46), new Cell(89, 69, -46)), AIR);
        Cell blocker = new Cell(87, 68, -46), blockerTop = new Cell(87, 69, -46);
        world.set(blocker, LOG);
        world.set(blockerTop, LOG);
        for (int y = 69; y <= 71; y++) world.set(new Cell(90, y, -46), LOG);
        SimBody body = sim.addBody("b", new Cell(85, 68, -46));
        Tree tree = Trees.treeAt(world, new Cell(90, 69, -46), c -> false);
        Fell fell = new Fell(body, world, tree, WalkRules.OPEN.withProtected(java.util.Set.of(blocker, blockerTop)),
            (pose, cell) -> new ReachCheck(sim.reachWorld()).breakFrom(ReachCheck.eye(pose), cell).ok());
        play(fell);
        assertEquals(Task.Status.FAILED, status);
        assertTrue(!fell.reason().isEmpty(), "the failure names a reason");
        assertEquals(LOG, world.state(blocker), "the log in the way is still there");
        assertEquals(LOG, world.state(blockerTop), "the log in the way is still there");
        assertEquals(List.of(), walkBroke, "the walk never breaks a log to get to a stand");
        assertEquals(List.of(), broken, "no log of the tree is cut from the sealed tunnel");
    }

    @Test
    void logsBehindLeavesAreNeverProbedTheLeafInTheWayIsCutFirst() {
        Fell fell = scene(new Cell(86, 68, -49));
        play(fell);
        assertEquals(Task.Status.DONE, status);
        assertEquals(List.of(), refusals, "no break was sent to find out whether a log can be seen");
        for (int y = 69; y <= 71; y++) assertEquals(AIR, world.state(new Cell(90, y, -46)));
        assertTrue(fell.left().isEmpty());
        assertEquals(List.of(), walkBroke, "a walk to reach a log never takes a log down on the way");
        assertEquals(List.of(), logsStanding(), "no log of the scene stands after Fell is done");
        // two refused probes and 249 ticks before the body's verdict was asked first; the top log is no longer in
        // reach from here, and the task now breaks it itself (the walk used to take it down) after a walk round; the
        // two blocks that walk put down by the trunk to stand on come down again after the logs (#31)
        assertTrue(ticks <= 410, "ticks " + ticks);
        assertEquals(List.of("88,69,-47", "90,69,-46", "90,70,-46", "90,71,-46", "89,68,-46", "90,68,-46"), broken);
        assertEquals(List.of(), fell.leftStanding(), "nothing the walks put down by the tree is left");
    }
}
