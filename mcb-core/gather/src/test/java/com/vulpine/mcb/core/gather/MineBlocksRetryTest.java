package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A break the body refuses is what a player meets when a block is just out of reach, a mob stands in front of it or
 * something is in the way: they step to another side and try again, or take away what is in the way. Only a second
 * refusal gives the block up.
 */
class MineBlocksRetryTest {
    private static final String SAND = "minecraft:sand";
    private static final Cell BLOCK = new Cell(2, 64, 0);
    private static final Cell FIRST_STANCE = new Cell(0, 64, 0);
    private final GatherRig rig = new GatherRig();
    private final ScriptedBody body = new ScriptedBody("bot");

    private void start(Object... protectedCells) {
        rig.hub.register(GatherJob.KIND, GatherJob.factory(rig.pack, ReachFixtures::world));
        var cells = java.util.Arrays.stream(protectedCells).map(c -> (Cell) c).map(c -> List.of(c.x(), c.y(), c.z())).toList();
        rig.hub.start(new JobRequest("g", GatherJob.KIND, Map.of("want", Map.of(SAND, 1), "starter_tools", false,
            "explore_cap", 0, "protected_cells", cells)), rig, List.of(body));
    }

    private Cell breaking() {
        assertEquals("breakBlock", body.calls().getLast().op());
        return (Cell) body.calls().getLast().args().getFirst();
    }

    private Goal walk() {
        assertEquals("goTo", body.calls().getLast().op());
        return (Goal) body.calls().getLast().args().getFirst();
    }

    private long count(String op) { return body.calls().stream().filter(c -> c.op().equals(op)).count(); }

    private void at(double x, double z) { body.pose(new Pose(x, 64, z, 0, 0, true)); }

    /**
     * Something came between the eye and the block after the break was chosen (a block fell or was placed there): the
     * body names it when it refuses.
     */
    private void blockedBy(Cell blocker, String block) {
        rig.world.set(blocker, block);
        body.last().failBlocked("no_line_of_sight", "", blocker);
    }

    /** The block is gone and its sand picked up. */
    private void mined() {
        rig.world.set(BLOCK, "minecraft:air");
        body.inventory(new Inventory(Map.of(SAND, 1), 30));
    }

    /** Refused for {@code why} where it stands: the body walks to another side of the same block and breaks it there. */
    private void triedAgainFromAnotherStance(String why) {
        rig.put(BLOCK.x(), BLOCK.y(), BLOCK.z(), SAND);
        start();
        rig.tick();
        assertEquals(BLOCK, breaking());
        body.last().fail(why, "");
        rig.tick();
        assertEquals(Goal.reachToBreak(BLOCK, Set.of(FIRST_STANCE)), walk(), why);
        at(3.5, 1.5);
        body.last().done("");
        rig.tick();
        assertEquals(BLOCK, breaking(), why);
        body.last().done("");
        mined();
        assertEquals("done", rig.run(200).stop());
    }

    /** A swimmer bobs: in water, and as often as not off the ground. */
    private void afloatAt(double x, double z) {
        body.pose(new Pose(x, 64, z, 0, 0, false));
        body.inWater(true);
    }

    @Test
    void aFloatingBodyBreaksWhatItReaches() {
        rig.put(BLOCK.x(), BLOCK.y(), BLOCK.z(), SAND);
        afloatAt(0.5, 0.5);
        start();
        rig.tick();
        assertEquals(BLOCK, breaking());
        assertEquals(0, count("goTo"));
    }

    /** The walk's arrival counts a floating body as there, so the break starts there: no walking again and again. */
    @Test
    void aWalkThatEndsAfloatBreaksFromThere() {
        Cell far = new Cell(9, 64, 0);
        rig.put(far.x(), far.y(), far.z(), SAND);
        start();
        rig.tick();
        walk();
        afloatAt(7.5, 0.5);
        body.last().done("");
        rig.run(3);
        assertEquals(far, breaking());
        assertEquals(1, count("goTo"));
    }

    @Test
    void aBreakRefusedOutOfReachIsTriedAgainFromAnotherStance() {
        triedAgainFromAnotherStance("out_of_reach");
    }

    @Test
    void anEntityInTheWayRetriesTheSameBlockFromAnotherStance() {
        triedAgainFromAnotherStance("entity_in_way");
    }

    @Test
    void aBlockRefusedFromTwoStancesIsGivenUp() {
        rig.put(BLOCK.x(), BLOCK.y(), BLOCK.z(), SAND);
        start();
        rig.tick();
        body.last().fail("out_of_reach", "");
        rig.tick();
        at(3.5, 1.5);
        body.last().done("");
        rig.tick();
        assertEquals(BLOCK, breaking());
        body.last().fail("out_of_reach", "");
        rig.run(5);
        assertEquals("missing", rig.stop());
        assertEquals(List.of(Map.of("item", SAND, "reason", "no_reachable_source")), rig.missing());
        assertEquals(2, count("breakBlock"));
    }

    @Test
    void noOtherStanceGivesTheBlockUp() {
        rig.put(BLOCK.x(), BLOCK.y(), BLOCK.z(), SAND);
        start();
        rig.tick();
        body.last().fail("out_of_reach", "");
        rig.tick();
        body.last().fail("no_spot", "");
        rig.run(5);
        assertEquals("missing", rig.stop());
        assertEquals(1, count("breakBlock"));
    }

    @Test
    void aSolidBlockerNamedByNoLineOfSightIsBrokenFirst() {
        Cell blocker = new Cell(1, 65, 0);
        rig.put(BLOCK.x(), BLOCK.y(), BLOCK.z(), SAND);
        start();
        rig.tick();
        assertEquals(BLOCK, breaking());
        blockedBy(blocker, "minecraft:dirt");
        rig.tick();
        assertEquals(blocker, breaking(), "what is in the way comes away first");
        body.last().done("");
        rig.world.set(blocker, "minecraft:air");
        rig.tick();
        assertEquals(BLOCK, breaking(), "then the block, from the same stance");
        assertEquals(0, count("goTo"));
        body.last().done("");
        mined();
        assertEquals("done", rig.run(200).stop());
    }

    @Test
    void aBlockerThatIsNotOursToBreakIsWalkedAround() {
        Cell blocker = new Cell(1, 65, 0);
        rig.put(BLOCK.x(), BLOCK.y(), BLOCK.z(), SAND);
        start(blocker);
        rig.tick();
        blockedBy(blocker, "minecraft:dirt");
        rig.tick();
        assertEquals(Goal.reachToBreak(BLOCK, Set.of(FIRST_STANCE)), walk());
        assertEquals(1, count("breakBlock"));
    }

    @Test
    void anUnbreakableBlockerIsWalkedAround() {
        Cell blocker = new Cell(1, 65, 0);
        rig.put(BLOCK.x(), BLOCK.y(), BLOCK.z(), SAND);
        start();
        rig.tick();
        blockedBy(blocker, "minecraft:bedrock");
        rig.tick();
        assertEquals(Goal.reachToBreak(BLOCK, Set.of(FIRST_STANCE)), walk());
    }

    @Test
    void aBreakThatFailsForAnotherReasonIsGivenUpAtOnce() {
        rig.put(BLOCK.x(), BLOCK.y(), BLOCK.z(), SAND);
        start();
        rig.tick();
        body.last().fail("unbreakable", "");
        rig.run(5);
        assertEquals("missing", rig.stop());
        assertEquals(0, count("goTo"));
    }
}
