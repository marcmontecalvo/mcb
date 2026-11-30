package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** BreakTask.start and BodyBuild.use / nearestHit, as reach predicts them. */
class ReachCheckBreakTest {
    private static final Cell STAND = new Cell(0, 64, 0);
    private static final Vec EYE = ReachCheck.eyeAt(STAND);
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new Box(new Cell(-8, 63, -8), new Cell(8, 63, 8)), "minecraft:stone");
    }

    private static ReachCheck check(MemoryWorld w) {
        return new ReachCheck(ReachFixtures.world(w));
    }

    @Test
    void breaksABlockInFrontOfTheEye() {
        var target = new Cell(0, 64, 2);
        var verdict = check(flat().set(target, "minecraft:stone")).breakFrom(EYE, target);
        assertTrue(verdict.ok(), verdict.reason());
        assertNull(verdict.click());
        // the nearest visible point: the north face of the block, not a far face
        assertEquals(2.0, verdict.hit().z(), 1e-9);
        assertTrue(verdict.hit().distance(EYE) < 1.7);
    }

    @Test
    void airAndBareFluidAreNothingToBreakOrUse() {
        var w = flat().set(new Cell(0, 64, 2), "minecraft:water[level=0]").set(new Cell(1, 64, 2), "minecraft:lava[level=3]");
        var c = check(w);
        assertEquals("nothing_to_break", c.breakFrom(EYE, new Cell(0, 64, 3)).reason());
        assertEquals("nothing_to_break", c.breakFrom(EYE, new Cell(0, 64, 2)).reason());
        assertEquals("nothing_to_use", c.useFrom(EYE, new Cell(1, 64, 2)).reason());
        assertEquals("nothing_to_use", c.useFrom(EYE, new Cell(0, 64, 3)).reason());
    }

    @Test
    void bedrockIsUnbreakableButCanBeUsed() {
        var target = new Cell(0, 64, 2);
        var c = check(flat().set(target, "minecraft:bedrock"));
        assertEquals("unbreakable", c.breakFrom(EYE, target).reason());
        assertTrue(c.useFrom(EYE, target).ok(), "use has no hardness rule");
    }

    @Test
    void anUnloadedTargetIsUnknownNotAir() {
        var target = new Cell(0, 64, 2);
        var c = check(flat().unload(target));
        assertEquals("unknown", c.breakFrom(EYE, target).reason());
        assertEquals("unknown", c.useFrom(EYE, target).reason());
        assertEquals("unknown", c.placeFrom(EYE, target, "minecraft:stone", Set.of()).reason());
    }

    @Test
    void farBlocksAreOutOfReach() {
        var target = new Cell(0, 64, 7);
        assertEquals("out_of_reach", check(flat().set(target, "minecraft:stone")).breakFrom(EYE, target).reason());
    }

    @Test
    void reachIsMeasuredFromTheEyeToThePointNotTheCentre() {
        // the block's centre is 5.0 from the eye, the middle of its near face 4.4
        var eye = new Vec(0.5, 64.5, 0.6);
        var target = new Cell(0, 64, 5);
        var verdict = check(flat().set(target, "minecraft:stone")).breakFrom(eye, target);
        assertTrue(verdict.ok(), verdict.reason());
        assertTrue(verdict.hit().distance(eye) <= ReachCheck.REACH);
        assertEquals(4.5, ReachCheck.REACH);
    }

    @Test
    void aWallInTheWayIsNoLineOfSight() {
        var target = new Cell(0, 64, 3);
        var w = flat().set(target, "minecraft:stone").fill(new Box(new Cell(-2, 64, 2), new Cell(2, 66, 2)), "minecraft:stone");
        assertEquals("no_line_of_sight", check(w).breakFrom(EYE, target).reason());
    }

    @Test
    void grassBetweenEyeAndTrunkOccludesIt() {
        // run 20261110T003408754165Z: vines, leaves and grass have an outline: all 24 tree breaks refused
        var target = new Cell(0, 64, 3);
        var w = flat().set(target, "minecraft:oak_log[axis=y]")
            .fill(new Box(new Cell(-3, 64, 2), new Cell(3, 66, 2)), "minecraft:oak_leaves[distance=1,persistent=true,waterlogged=false]");
        assertEquals("no_line_of_sight", check(w).breakFrom(EYE, target).reason());
    }

    @Test
    void fluidsDoNotStopTheRay() {
        // ClipContext.Fluid.NONE
        var target = new Cell(0, 64, 3);
        var w = flat().set(target, "minecraft:stone").fill(new Box(new Cell(-2, 64, 2), new Cell(2, 66, 2)), "minecraft:water[level=0]");
        assertTrue(check(w).breakFrom(EYE, target).ok());
    }

    @Test
    void anUnloadedCellOnEveryRayIsUnknownNotBlocked() {
        var target = new Cell(0, 64, 3);
        var w = flat().set(target, "minecraft:stone").fill(new Box(new Cell(-3, 64, 2), new Cell(3, 66, 2)), "minecraft:stone");
        for (Cell c : new Box(new Cell(-3, 64, 2), new Cell(3, 66, 2))) w.unload(c);
        assertEquals("unknown", check(w).breakFrom(EYE, target).reason());
    }

    @Test
    void theHitIsOnTheOutlineNotTheCubeForAChest() {
        // BodyBuild.hits samples the shape's own plane: a chest top is at 0.875 (run 20261116T220215760808Z)
        var target = new Cell(0, 64, 1);
        var verdict = check(flat().set(target, "minecraft:chest[facing=north,type=single,waterlogged=false]")).useFrom(EYE, target);
        assertTrue(verdict.ok(), verdict.reason());
        assertTrue(verdict.hit().y() <= 64.875 + 1e-9, "never above the chest");
    }

    @Test
    void scaffoldingLegsLetARayThroughWhenNotHoldingIt() {
        // not holding scaffolding the outline is the top plate and four posts: a ray through the middle passes
        var eye = new Vec(0.5, 64.5, 0.5);
        var target = new Cell(3, 64, 0);
        var w = flat().set(target, "minecraft:stone").set(new Cell(1, 64, 0), SCAFFOLD).set(new Cell(2, 64, 0), SCAFFOLD);
        assertTrue(check(w).breakFrom(eye, target).ok());
    }

    @Test
    void theEyeInsideAnOutlineSeesOnlyThatBlock() {
        // VoxelShape.clip: a ray that starts inside a shape hits it there; the target is behind it
        var eye = new Vec(0.5, 64.5, 0.5);
        var target = new Cell(0, 64, 2);
        var w = flat().set(target, "minecraft:stone").set(new Cell(0, 64, 0), "minecraft:chest[facing=north,type=single,waterlogged=false]");
        assertEquals("no_line_of_sight", check(w).breakFrom(eye, target).reason());
    }

    @Test
    void checkDispatchesOnThePurpose() {
        var target = new Cell(0, 64, 2);
        var c = check(flat().set(target, "minecraft:stone"));
        assertTrue(c.check(EYE, (Goal.Reach) Goal.reachToBreak(target), Set.of()).ok());
        assertTrue(c.check(EYE, (Goal.Reach) Goal.reachToUse(target), Set.of()).ok());
        assertEquals("occupied", c.check(EYE, (Goal.Reach) Goal.reachToPlace(target, "minecraft:stone"), Set.of()).reason());
    }

    @Test
    void eyeAndCrowdingHelpers() {
        var pose = new com.vulpine.mcb.core.body.Pose(0.5, 64, 0.5, 0, 0, true);
        assertEquals(new Vec(0.5, 65.62, 0.5), ReachCheck.eye(pose));
        assertTrue(ReachCheck.crowded(pose, new Cell(0, 64, 0)));
        assertFalse(ReachCheck.crowded(pose, new Cell(3, 64, 0)));
        assertNotNull(ReachCheck.eyeAt(STAND));
    }
}
