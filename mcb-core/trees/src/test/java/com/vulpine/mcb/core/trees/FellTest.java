package com.vulpine.mcb.core.trees;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** One tree comes down whole: from beside it, then from the cell the trunk stood in, whatever hides a log. */
class FellTest {
    private static final String LOG = "minecraft:oak_log[axis=y]", LEAF = "minecraft:oak_leaves[distance=1]", AIR = "minecraft:air";
    private static final Cell BASE = new Cell(0, 65, 0);

    private final MemoryWorld world = new MemoryWorld().fill(Box.of(new Cell(-10, 64, -10), new Cell(10, 64, 10)), "minecraft:grass_block")
        .fill(Box.of(new Cell(-10, 65, -10), new Cell(10, 90, 10)), AIR);
    private final ScriptedBody body = new ScriptedBody("b");
    private final List<String> did = new ArrayList<>();
    /** Cells whose break is refused, with the reason; a walk that must fail is listed by goal kind. */
    private final java.util.Map<Cell, String> refuse = new java.util.HashMap<>();
    private final Set<String> blockedWalks = new java.util.HashSet<>();

    private void trunk(int height) {
        for (int i = 0; i < height; i++) world.set(BASE.offset(0, i, 0), LOG);
    }

    private static Pose at(Cell c) {
        return new Pose(c.x() + 0.5, c.y(), c.z() + 0.5, 0, 0, true);
    }

    private Fell fell(WalkRules rules) {
        return new Fell(body, world, Trees.treeAt(world, BASE, c -> false), rules);
    }

    /** Plays the body until the task ends: breaks clear their cell, walks land where a navigator would. */
    private Task.Status play(Fell fell) {
        for (int tick = 1; tick < 400; tick++) {
            Task.Status s = fell.tick(tick);
            if (s != Task.Status.RUNNING) return s;
            ScriptedBody.Call call = body.calls().getLast();
            if (call.handle().status().terminal()) continue;
            if (call.op().equals("breakBlock")) {
                Cell c = (Cell) call.args().get(0);
                String why = refuse.get(c);
                did.add((why == null ? "break " : "refused ") + c.text());
                if (why != null) {
                    call.handle().fail(why, "");
                    continue;
                }
                world.set(c, AIR);
                if (c.equals(body.pose().cell().offset(0, -1, 0))) body.pose(at(c));
                call.handle().done("");
            } else {
                Goal goal = (Goal) call.args().get(0);
                String kind = goal.getClass().getSimpleName();
                did.add("walk " + kind);
                if (blockedWalks.contains(kind)) {
                    call.handle().fail("unreachable", "");
                    continue;
                }
                switch (goal) {
                    case Goal.StandOn on -> body.pose(at(on.cells().first()));
                    case Goal.Reach r -> body.pose(at(r.target().y() > BASE.y() + 5
                        ? new Cell(BASE.x(), r.target().y() - 3, BASE.z()) : BASE.offset(1, 0, 0)));
                    case Goal.ReachAny any -> throw new AssertionError("felling names its one block: " + any);
                    case Goal.Near n -> body.pose(at(BASE.offset(2, 0, 0)));
                }
                call.handle().done("");
            }
        }
        throw new AssertionError("never ended: " + did);
    }

    @Test
    void walksBesideTheTrunkAndBreaksItBottomUp() {
        trunk(4);
        body.pose(at(new Cell(8, 65, 8)));
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(List.of("walk Reach", "break 0,65,0", "break 0,66,0", "break 0,67,0", "break 0,68,0"), did);
    }

    @Test
    void logsOutOfReachAreBrokenFromTheTrunksOwnColumn() {
        trunk(7);
        body.pose(at(BASE.offset(2, 0, 0)));
        // two beside the trunk the eye is at 66.62: the log at 71 is out of its 4.5; from the column it is within reach
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals("walk StandOn", did.get(6));
        assertEquals(BASE, body.pose().cell());
        assertEquals("break 0,71,0", did.getLast());
    }

    @Test
    void aTallTreeIsClimbedByAReachWalkAndTheBodyComesDownByBreakingItsOwnPillar() {
        trunk(10);
        body.pose(at(BASE.offset(1, 0, 0)));
        Fell fell = fell(WalkRules.OPEN);
        refusePillarUntilClimbed();
        assertEquals(Task.Status.DONE, play(fell));
        assertTrue(did.contains("walk Reach"), did::toString);
        assertEquals(BASE.y(), body.pose().cell().y(), "it came back down");
        assertTrue(fell.left().isEmpty());
    }

    /** The navigator's pillar appears under a body that stands up in the trunk's column. */
    private void refusePillarUntilClimbed() {
        world.listen((c, was, now) -> {
            if (c.y() == BASE.y() + 9 && now.equals(AIR)) {
                for (int y = BASE.y(); y < body.pose().cell().y(); y++) world.set(new Cell(0, y, 0), "minecraft:dirt");
            }
        });
    }

    @Test
    void leavesInTheWayOfALogAreCutAndTheLogTriedAgain() {
        trunk(2);
        world.set(BASE.offset(1, 1, 0), LEAF);
        body.pose(at(BASE.offset(2, 0, 0)));
        refuse.put(BASE, "no_line_of_sight");
        world.listen((c, was, now) -> { if (c.equals(BASE.offset(1, 1, 0))) refuse.clear(); });
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        // logs in view come first; a log that broke may have opened the view, so the hidden one is asked again
        assertEquals(List.of("refused 0,65,0", "break 0,66,0", "refused 0,65,0", "break 1,66,0", "break 0,65,0"), did);
    }

    @Test
    void aHiddenLogDoesNotStopTheOnesAboveIt() {
        trunk(3);
        world.set(BASE.offset(1, 0, 0), "minecraft:stone");
        body.pose(at(BASE.offset(2, 1, 0)));
        refuse.put(BASE, "no_line_of_sight");
        world.listen((c, was, now) -> { if (c.equals(BASE.offset(0, 2, 0))) refuse.clear(); });
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(List.of("refused 0,65,0", "break 0,66,0", "refused 0,65,0", "break 0,67,0", "break 0,65,0"), did);
    }

    @Test
    void protectedLogsAndLeavesAreNeverBroken() {
        trunk(3);
        Fell fell = fell(WalkRules.OPEN.withProtected(Set.of(BASE.offset(0, 2, 0), BASE.offset(1, 0, 0))));
        world.set(BASE.offset(1, 0, 0), LEAF);
        body.pose(at(BASE.offset(1, 0, 0)));
        assertEquals(Task.Status.DONE, play(fell));
        assertEquals(LOG, world.state(BASE.offset(0, 2, 0)));
        assertEquals(LEAF, world.state(BASE.offset(1, 0, 0)));
    }

    @Test
    void walksKeepToTheGivenRules() {
        trunk(1);
        WalkRules rules = WalkRules.OPEN.withNoFallDamage();
        body.pose(at(new Cell(9, 65, 9)));
        Fell fell = fell(rules);
        fell.tick(1);
        assertSame(rules, body.calls().getLast().args().get(1));
        assertEquals(Goal.reachToBreak(BASE), body.calls().getLast().args().get(0));
    }

    @Test
    void aTreeWithNoSpotToSeeItIsWalkedUpToAndCutIntoFromThere() {
        trunk(2);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int y = 65; y <= 67; y++) {
            Cell c = new Cell(dx, y, dz);
            if (!Trees.isLog(world.state(c)) && Math.abs(dx) + Math.abs(dz) < 4) world.set(c, LEAF);
        }
        body.pose(at(new Cell(9, 65, 9)));
        blockedWalks.add("Reach");
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(List.of("walk Reach", "walk Near"), did.subList(0, 2));
    }

    @Test
    void aTreeNobodyCanReachFailsWithTheReasonAndSaysWhatIsLeft() {
        trunk(2);
        body.pose(at(new Cell(9, 65, 9)));
        blockedWalks.addAll(Set.of("Reach", "Near", "StandOn"));
        Fell fell = fell(WalkRules.OPEN);
        assertEquals(Task.Status.FAILED, play(fell));
        assertEquals("unreachable", fell.reason());
        assertEquals(List.of(BASE, BASE.offset(0, 1, 0)), fell.left());
        assertEquals(Task.Status.FAILED, fell.tick(500));
    }

    @Test
    void aLogRefusedForEverIsTriedFromEachPlaceAndThenReported() {
        trunk(1);
        body.pose(at(BASE.offset(2, 0, 0)));
        refuse.put(BASE, "entity_in_way");
        Fell fell = fell(WalkRules.OPEN);
        assertEquals(Task.Status.FAILED, play(fell));
        assertEquals("entity_in_way", fell.reason());
    }

    @Test
    void aTreeSomebodyElseFellsMidwayIsDone() {
        trunk(3);
        body.pose(at(new Cell(8, 65, 8)));
        Fell fell = fell(WalkRules.OPEN);
        fell.tick(1);
        for (int i = 0; i < 3; i++) world.set(BASE.offset(0, i, 0), AIR);
        body.pose(at(BASE.offset(1, 0, 0)));
        body.last().done("");
        assertEquals(Task.Status.DONE, fell.tick(2));
        assertEquals(1, body.calls().size());
    }

    @Test
    void eachCellIsBrokenWithTheToolItsOwnerNames() {
        trunk(2);
        body.pose(at(BASE.offset(1, 0, 0)));
        Fell fell = new Fell(body, world, Trees.treeAt(world, BASE, c -> false), WalkRules.OPEN, c -> c.equals(BASE) ? "minecraft:stone_axe" : null);
        fell.tick(1);
        assertEquals(List.of(BASE, "minecraft:stone_axe"), body.calls().getLast().args());
        assertSame(body.last(), fell.action());
        world.set(BASE, AIR);
        body.last().done("");
        fell.tick(2);
        assertEquals(java.util.Arrays.asList(BASE.offset(0, 1, 0), null), body.calls().getLast().args());
        world.set(BASE.offset(0, 1, 0), AIR);
        body.last().done("");
        assertEquals(Task.Status.DONE, fell.tick(3));
        assertNull(fell.action());
    }

    @Test
    void cancelStopsTheBody() {
        trunk(3);
        body.pose(at(new Cell(8, 65, 8)));
        Fell fell = fell(WalkRules.OPEN);
        fell.tick(1);
        fell.cancel();
        assertFalse(body.busy());
        assertEquals(Task.Status.FAILED, fell.tick(2));
        assertEquals("cancelled", fell.reason());
        fell.cancel();
    }

    @Test
    void theTargetBeingWorkedOnIsNamedForTheStallRule() {
        trunk(1);
        body.pose(at(BASE.offset(1, 0, 0)));
        Fell fell = fell(WalkRules.OPEN);
        fell.tick(1);
        assertEquals("breakBlock", fell.op());
        assertEquals(BASE, fell.target());
    }
}
