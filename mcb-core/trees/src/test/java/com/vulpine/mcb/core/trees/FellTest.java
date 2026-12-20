package com.vulpine.mcb.core.trees;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkPurpose;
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
    /** Cells whose next break only is refused, with the reason; the one after goes through. */
    private final java.util.Map<Cell, String> refuseOnce = new java.util.HashMap<>();
    private final Set<String> blockedWalks = new java.util.HashSet<>();
    /** The first walk of a goal kind ends with this reason; the next of that kind goes through. */
    private final java.util.Map<String, String> hinderedWalks = new java.util.HashMap<>();
    /** The first walk of a goal kind puts these blocks down, in order, and ends standing on the last. */
    private final java.util.Map<String, List<Cell>> footholds = new java.util.HashMap<>();
    private static final String DIRT = "minecraft:dirt";
    /** What the walks' footholds are: dirt, or whatever else the body carries (the logs it just cut). */
    private String footholdBlock = DIRT;

    private void trunk(int height) {
        for (int i = 0; i < height; i++) world.set(BASE.offset(0, i, 0), LOG);
    }

    private static Pose at(Cell c) {
        return new Pose(c.x() + 0.5, c.y(), c.z() + 0.5, 0, 0, true);
    }

    /** Cells the body cannot break from anywhere, as an unbreakable or unloaded one. */
    private final Set<Cell> unbreakable = new java.util.HashSet<>();

    private Fell fell(WalkRules rules) {
        return new Fell(body, world, Trees.treeAt(world, BASE, c -> false), rules, c -> null, this::sees);
    }

    /** A small model of the body's verdict: in reach of the arm, and the first block on a line to some point of the cell is the cell. */
    private boolean sees(Pose p, Cell cell) {
        if (unbreakable.contains(cell)) return false;
        double eye = p.y() + 1.62;
        double dx = Math.max(0, Math.max(cell.x() - p.x(), p.x() - (cell.x() + 1)));
        double dy = Math.max(0, Math.max(cell.y() - eye, eye - (cell.y() + 1)));
        double dz = Math.max(0, Math.max(cell.z() - p.z(), p.z() - (cell.z() + 1)));
        if (dx * dx + dy * dy + dz * dz > Goal.DEFAULT_REACH * Goal.DEFAULT_REACH) return false;
        for (double ox : new double[] {0.1, 0.5, 0.9}) for (double oy : new double[] {0.1, 0.5, 0.9}) for (double oz : new double[] {0.1, 0.5, 0.9}) {
            if (firstBlock(p, eye, cell.x() + ox, cell.y() + oy, cell.z() + oz).equals(cell)) return true;
        }
        return false;
    }

    private Cell firstBlock(Pose p, double eye, double tx, double ty, double tz) {
        double lx = tx - p.x(), ly = ty - eye, lz = tz - p.z();
        int steps = (int) Math.ceil(Math.sqrt(lx * lx + ly * ly + lz * lz) / 0.02);
        Cell last = null;
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            last = new Cell((int) Math.floor(p.x() + lx * t), (int) Math.floor(eye + ly * t), (int) Math.floor(p.z() + lz * t));
            if (!world.state(last).equals(AIR)) return last;
        }
        return last;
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
                String why = refuseOnce.containsKey(c) ? refuseOnce.remove(c) : refuse.get(c);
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
                if (hinderedWalks.containsKey(kind)) {
                    call.handle().fail(hinderedWalks.remove(kind), "");
                    continue;
                }
                if (blockedWalks.contains(kind)) {
                    call.handle().fail("unreachable", "");
                    continue;
                }
                List<Cell> put = footholds.remove(kind);
                if (put != null) {
                    for (Cell c : put) {
                        world.set(c, footholdBlock);
                        call.handle().placed(c);
                    }
                    body.pose(at(put.getLast().offset(0, 1, 0)));
                    call.handle().done("");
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

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkAnotherBodyOrTheClockCutShortIsMadeAgainNotWrittenOff(String reason) {
        trunk(4);
        body.pose(at(new Cell(8, 65, 8)));
        hinderedWalks.put("Reach", reason);
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(List.of("walk Reach", "walk Reach", "break 0,65,0", "break 0,66,0", "break 0,67,0", "break 0,68,0"), did);
    }

    @Test
    void aWalkThatMadeNoProgressIsStillNotMadeAgain() {
        trunk(4);
        body.pose(at(new Cell(8, 65, 8)));
        hinderedWalks.put("Reach", "stuck");
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(List.of("walk Reach", "walk Near"), did.subList(0, 2));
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

    /** Water runs into the trunk's cells {@code from..1} above the base as they are broken. */
    private void flood(int from, String water) {
        world.listen((c, was, now) -> {
            int up = c.y() - BASE.y();
            if (now.equals(AIR) && c.x() == BASE.x() && c.z() == BASE.z() && up >= from && up <= 1) world.set(c, water);
        });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"minecraft:water[level=0]", "minecraft:kelp_plant",
        "minecraft:oak_fence[waterlogged=true]"})
    void theColumnOfASubmergedTreeIsNeverStoodIn(String water) {
        trunk(7);
        flood(0, water);
        body.pose(at(BASE.offset(2, 0, 0)));
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertFalse(did.contains("walk StandOn"), did::toString);
    }

    @Test
    void aColumnWithWaterAtHeadHeightIsNotStoodInEither() {
        trunk(7);
        flood(1, "minecraft:water[level=0]");
        body.pose(at(BASE.offset(2, 0, 0)));
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertFalse(did.contains("walk StandOn"), did::toString);
    }

    @Test
    void aColumnTheNavigatorCouldNotReachIsNotAskedForAgainAfterMoreLogsFall() {
        trunk(12);
        body.pose(at(BASE.offset(2, 0, 0)));
        blockedWalks.add("StandOn");
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(1, java.util.Collections.frequency(did, "walk StandOn"), did::toString);
    }

    @Test
    void aColumnWalkCutShortByAnotherBodyIsMadeAgain() {
        trunk(7);
        body.pose(at(BASE.offset(2, 0, 0)));
        hinderedWalks.put("StandOn", "body_in_way");
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(2, java.util.Collections.frequency(did, "walk StandOn"), did::toString);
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

    @Test
    void aFootholdTheWalkPlacedOutsideTheTrunkIsTakenDownAfterTheFellTopFirst() {
        trunk(4);
        body.pose(at(new Cell(8, 65, 8)));
        Cell low = new Cell(2, 65, 0), high = new Cell(2, 66, 0);
        footholds.put("Reach", List.of(low, high));
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(List.of("walk Reach", "break 0,65,0", "break 0,66,0", "break 0,67,0", "break 0,68,0",
            "break 2,66,0", "break 2,65,0"), did);
        assertEquals(AIR, world.state(low));
        assertEquals(AIR, world.state(high));
        assertEquals(low, body.pose().cell(), "it came down with its pillar");
    }

    /**
     * Run 20261220T053638146319Z (raw_iron_two, bot 2): the walk pillared up the emptied trunk column with the
     * acacia logs the body had just cut, the feller took that pillar for the tree's own logs and broke it, and the
     * same climb was planned again for 270 s. Its own pillar is not tree: the logs above come first, then the
     * pillar comes down under the feet.
     */
    @Test
    void aPillarOfLogsTheWalkPutInTheTrunkColumnIsNotTakenForTheTree() {
        trunk(10);
        body.pose(at(BASE.offset(1, 0, 0)));
        footholdBlock = LOG;
        footholds.put("Reach", List.of(BASE, BASE.offset(0, 1, 0), BASE.offset(0, 2, 0), BASE.offset(0, 3, 0)));
        Fell fell = fell(WalkRules.OPEN);
        assertEquals(Task.Status.DONE, play(fell));
        assertEquals(1, java.util.Collections.frequency(did, "walk Reach"), did::toString);
        List<String> after = did.subList(did.indexOf("walk Reach") + 1, did.size());
        assertEquals(List.of("break 0,72,0", "break 0,73,0", "break 0,74,0",
            "break 0,68,0", "break 0,67,0", "break 0,66,0", "break 0,65,0"), after);
        assertEquals(BASE, body.pose().cell(), "it came down with its pillar");
        assertTrue(fell.left().isEmpty());
        assertTrue(fell.leftStanding().isEmpty());
    }

    @Test
    void aBlockAWalkPutDownFarFromTheTreeIsLeftWhereItIs() {
        trunk(4);
        body.pose(at(new Cell(8, 65, 8)));
        Cell bridge = new Cell(9, 65, 9);
        footholds.put("Reach", List.of(bridge));
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(DIRT, world.state(bridge), "a block on the way, not at the tree");
        assertFalse(did.contains("break 9,65,9"), did::toString);
    }

    @Test
    void aFootholdTheBodyCannotTakeDownIsLeftAndTheTreeIsStillFelled() {
        trunk(4);
        body.pose(at(new Cell(8, 65, 8)));
        Cell stuck = new Cell(2, 65, 0);
        footholds.put("Reach", List.of(stuck));
        unbreakable.add(stuck);
        Fell fell = fell(WalkRules.OPEN);
        assertEquals(Task.Status.DONE, play(fell));
        assertEquals(DIRT, world.state(stuck));
        assertEquals("walk Reach", did.getLast(), "walked up to it once, then left it");
        assertEquals(List.of(stuck), fell.leftStanding());
    }

    @Test
    void aFootholdThatIsKeptIsNeverTakenDown() {
        trunk(4);
        body.pose(at(new Cell(8, 65, 8)));
        Cell kept = new Cell(2, 65, 0);
        footholds.put("Reach", List.of(kept));
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN.withProtected(Set.of(kept)))));
        assertEquals(DIRT, world.state(kept));
        assertFalse(did.contains("break 2,65,0"), did::toString);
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
    void theLeafOnTheWayToAHiddenLogIsCutAndNothingIsSentToFindOutWhetherTheLogIsSeen() {
        trunk(2);
        world.set(BASE.offset(1, 1, 0), LEAF);
        body.pose(at(BASE.offset(2, 0, 0)));
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        // the leaf hides both logs from here; nothing is a probe, and the leaf is cut once
        assertEquals(List.of("break 1,66,0", "break 0,65,0", "break 0,66,0"), did);
    }

    @Test
    void aHiddenLogDoesNotStopTheOnesAboveItAndWhatIsNotSoftIsNotCut() {
        trunk(3);
        world.set(BASE.offset(1, 0, 0), "minecraft:stone");
        world.set(BASE.offset(1, 1, 0), "minecraft:stone");
        body.pose(at(BASE.offset(2, 0, 0)));
        Fell fell = fell(WalkRules.OPEN);
        assertEquals(Task.Status.FAILED, play(fell));
        assertEquals(List.of("break 0,67,0", "walk Reach", "walk Near"), did.subList(0, 3));
        assertEquals("minecraft:stone", world.state(BASE.offset(1, 0, 0)));
        assertEquals(List.of(BASE, BASE.offset(0, 1, 0)), fell.left());
    }

    @Test
    void aLeafThatIsNotOnAnyLineToTheLogIsLeftStanding() {
        trunk(1);
        world.set(BASE.offset(1, 0, 0), "minecraft:stone");
        world.set(BASE.offset(2, 2, 0), LEAF);
        body.pose(at(BASE.offset(2, 0, 0)));
        play(fell(WalkRules.OPEN));
        assertEquals(LEAF, world.state(BASE.offset(2, 2, 0)));
        assertFalse(did.contains("break 2,67,0"), did::toString);
    }

    @Test
    void aLeafTheBodyCannotBreakFromHereIsNotChosenToCutALogFree() {
        trunk(1);
        world.set(BASE.offset(1, 0, 0), LEAF);
        unbreakable.add(BASE.offset(1, 0, 0));
        body.pose(at(BASE.offset(2, 0, 0)));
        play(fell(WalkRules.OPEN));
        assertFalse(did.contains("break 1,65,0"), did::toString);
        assertFalse(did.stream().anyMatch(s -> s.startsWith("refused")), did::toString);
    }

    @Test
    void aLogInPlainViewIsBrokenFirstWhateverLeafStandsNearIt() {
        trunk(2);
        world.set(BASE.offset(1, 2, 0), LEAF);
        body.pose(at(BASE.offset(2, 0, 0)));
        Fell fell = fell(WalkRules.OPEN);
        fell.tick(1);
        assertEquals(java.util.Arrays.asList(BASE, null), body.calls().getLast().args());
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
        // the caller's rules, with the log still standing protected as well: a walk never breaks a log of the tree;
        // tagged as a felling walk
        assertEquals(rules.withProtected(Set.of(BASE)).withPurpose(WalkPurpose.FELL),
                body.calls().getLast().args().get(1));
        assertEquals(Goal.reachToBreak(BASE), body.calls().getLast().args().get(0));
    }

    @Test
    void walksNeverBreakALogOfTheTreeAndKeepTheCallersProtectedCells() {
        trunk(3);
        Cell mine = new Cell(5, 65, 5);
        body.pose(at(new Cell(9, 65, 9)));
        Fell fell = fell(WalkRules.OPEN.withProtected(Set.of(mine)));
        fell.tick(1);
        WalkRules given = (WalkRules) body.calls().getLast().args().get(1);
        assertEquals(Set.of(mine, BASE, BASE.offset(0, 1, 0), BASE.offset(0, 2, 0)), given.protectedCells());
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
    void aRefusalThatClearsIsTriedAgainFromTheSameStand() {
        trunk(2);
        body.pose(at(BASE.offset(2, 0, 0)));
        refuseOnce.put(BASE, "entity_in_way");
        Fell fell = fell(WalkRules.OPEN);
        assertEquals(Task.Status.DONE, play(fell));
        assertEquals(List.of("refused 0,65,0", "break 0,65,0", "break 0,66,0"), did);
        assertTrue(fell.left().isEmpty());
    }

    @Test
    void aCoveringLeafThatTimesOutOnceIsCutOnTheSecondTryFromTheSameStand() {
        trunk(2);
        world.set(BASE.offset(1, 1, 0), LEAF);
        body.pose(at(BASE.offset(2, 0, 0)));
        refuseOnce.put(BASE.offset(1, 1, 0), "timeout");
        assertEquals(Task.Status.DONE, play(fell(WalkRules.OPEN)));
        assertEquals(List.of("refused 1,66,0", "break 1,66,0", "break 0,65,0", "break 0,66,0"), did);
    }

    @Test
    void aTransientRefusalTwiceInARowFromOneStandIsRefused() {
        trunk(1);
        body.pose(at(BASE.offset(2, 0, 0)));
        refuse.put(BASE, "timeout");
        Fell fell = fell(WalkRules.OPEN);
        assertEquals(Task.Status.FAILED, play(fell));
        assertEquals("timeout", fell.reason());
        assertEquals(List.of("refused 0,65,0", "refused 0,65,0", "walk Reach"), did.subList(0, 3));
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
        Fell fell = new Fell(body, world, Trees.treeAt(world, BASE, c -> false), WalkRules.OPEN, c -> c.equals(BASE) ? "minecraft:stone_axe" : null, this::sees);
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
