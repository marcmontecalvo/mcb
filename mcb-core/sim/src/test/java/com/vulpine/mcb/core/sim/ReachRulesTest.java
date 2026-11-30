package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReachRulesTest {
    private static final String PACK_PROPERTY = "mcb.golden";
    private static final Goal.Purpose BREAK = Goal.Purpose.BREAK;
    private static final Goal.Purpose PLACE = Goal.Purpose.PLACE;
    private static final Goal.Purpose USE = Goal.Purpose.USE;

    private final ReachRules rules = ReachRules.fromPack(pack(), 4.5);
    private final BasicRules basic = new BasicRules(4.5);

    static Path pack() {
        return Path.of(System.getProperty(PACK_PROPERTY)).resolve("reach").resolve("pack");
    }

    private static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    /** Stone floor at y=0, air above, 21x21 around the origin. */
    private static SimWorld flat() {
        SimWorld w = new SimWorld(new Box(c(-10, 0, -10), c(10, 10, 10)));
        w.fill(new Box(c(-10, 0, -10), c(10, 0, 10)), "minecraft:stone");
        return w;
    }

    // ---- agreement on whole-cube worlds ----

    @Test
    void agreeOnStandingAndPassingInAPlainWorld() {
        SimWorld w = flat();
        w.set(c(3, 1, 3), "minecraft:stone").set(c(3, 2, 3), "minecraft:stone");
        for (Cell cell : new Box(c(-3, 0, -3), c(5, 4, 5))) {
            assertEquals(basic.standable(w, cell), rules.standable(w, cell), "standable " + cell.text());
            assertEquals(basic.passable(w, cell), rules.passable(w, cell), "passable " + cell.text());
        }
        assertTrue(rules.standable(w, c(0, 1, 0)));
        assertFalse(rules.standable(w, c(0, 2, 0)), "nothing under the feet");
        assertFalse(rules.standable(w, c(0, 0, 0)), "feet inside stone");
        assertFalse(rules.standable(w, c(3, 1, 3)));
        assertTrue(rules.passable(w, c(0, 1, 0)));
        assertFalse(rules.passable(w, c(0, 0, 0)));
    }

    @Test
    void unloadedCellsAreNeverStandableOrPassable() {
        SimWorld w = SimWorld.sparse().set(c(0, 0, 0), "minecraft:stone").set(c(0, 1, 0), "minecraft:air");
        assertFalse(rules.passable(w, c(0, 2, 0)));
        assertFalse(rules.standable(w, c(0, 1, 0)), "head cell not loaded");
        w.set(c(0, 2, 0), "minecraft:air");
        assertTrue(rules.standable(w, c(0, 1, 0)));
    }

    @Test
    void agreeOnReachThroughOpenAirAndWalls() {
        SimWorld w = flat();
        // A wall two high at x=2 hides everything behind it, to both sets of rules.
        w.fill(new Box(c(2, 1, -2), c(2, 2, 2)), "minecraft:stone");
        w.set(c(4, 1, 0), "minecraft:stone").set(c(6, 1, 0), "minecraft:stone").set(c(0, 1, 3), "minecraft:stone");
        Cell feet = c(0, 1, 0);
        List<Cell> targets = List.of(c(0, 0, 0), c(0, 1, 3), c(1, 1, 0), c(2, 1, 0), c(2, 2, 0), c(4, 1, 0), c(6, 1, 0), c(0, 0, 3));
        for (Cell target : targets) {
            for (Goal.Purpose purpose : new Goal.Purpose[] {BREAK, USE}) {
                assertEquals(basic.reach(w, feet, target, purpose), rules.reach(w, feet, target, purpose),
                    purpose + " " + target.text());
            }
        }
        assertNull(rules.reach(w, feet, c(0, 1, 3), BREAK));
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, rules.reach(w, feet, c(4, 1, 0), BREAK), "behind the wall");
        assertEquals(SimReasons.OUT_OF_REACH, rules.reach(w, feet, c(6, 1, 0), BREAK));
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, rules.reach(w, feet, c(0, 0, 3), BREAK), "through the floor");
    }

    @Test
    void agreeOnPlacingAgainstTheFloor() {
        SimWorld w = flat();
        assertNull(basic.reach(w, c(0, 1, 0), c(2, 1, 0), PLACE));
        assertNull(rules.reach(w, c(0, 1, 0), c(2, 1, 0), PLACE));
        assertEquals(SimReasons.OUT_OF_REACH, rules.reach(w, c(0, 1, 0), c(8, 1, 0), PLACE));
    }

    // ---- where the real rules must differ ----

    @Test
    void aWallHidesTheTargetOnlyWhenEveryPointOfItIsHidden() {
        SimWorld w = flat();
        w.set(c(2, 1, 0), "minecraft:stone").set(c(3, 1, 0), "minecraft:stone");
        // One block high wall: the eye (y 2.62) looks over it at the top face of the next block.
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, basic.reach(w, c(0, 1, 0), c(3, 1, 0), BREAK), "centre ray");
        assertNull(rules.reach(w, c(0, 1, 0), c(3, 1, 0), BREAK), "top face is in plain sight");
        // Two high: now no point is visible.
        w.set(c(2, 2, 0), "minecraft:stone");
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, rules.reach(w, c(0, 1, 0), c(3, 1, 0), BREAK));
    }

    @Test
    void reachIsMeasuredToTheNearestPointNotTheCentre() {
        SimWorld w = flat();
        w.set(c(4, 1, 2), "minecraft:stone").set(c(6, 1, 0), "minecraft:stone");
        // Eye (0.5, 2.62, 0.5): the centre of (4,1,2) is 4.65 away, but its near top edge is 3.9.
        assertEquals(SimReasons.OUT_OF_REACH, basic.reach(w, c(0, 1, 0), c(4, 1, 2), BREAK));
        assertNull(rules.reach(w, c(0, 1, 0), c(4, 1, 2), BREAK), "a corner within the arm is enough");
        assertEquals(SimReasons.OUT_OF_REACH, rules.reach(w, c(0, 1, 0), c(6, 1, 0), BREAK), "past the limit");
        assertEquals(SimReasons.OUT_OF_REACH, rules.reach(w, c(0, 1, 0), c(6, 1, 0), USE));
    }

    @Test
    void aShorterArmReachesLess() {
        SimWorld w = flat().set(c(4, 1, 0), "minecraft:stone");
        ReachRules shortArm = ReachRules.fromPack(pack(), 3.0);
        assertNull(rules.reach(w, c(0, 1, 0), c(4, 1, 0), BREAK));
        assertEquals(SimReasons.OUT_OF_REACH, shortArm.reach(w, c(0, 1, 0), c(4, 1, 0), BREAK));
    }

    @Test
    void aBottomSlabIsHalfACellHighNotAFullOne() {
        SimWorld w = flat().set(c(0, 1, 0), "minecraft:oak_slab[type=bottom,waterlogged=false]");
        assertTrue(basic.standable(w, c(0, 2, 0)), "stand-in: a slab is a full cube");
        assertFalse(rules.standable(w, c(0, 2, 0)), "feet would hang half a block above the slab");
        assertFalse(rules.passable(w, c(0, 1, 0)));
        // A top slab does reach the cell's top, so it holds feet one cell up.
        SimWorld top = flat().set(c(0, 1, 0), "minecraft:oak_slab[type=top,waterlogged=false]");
        assertTrue(rules.standable(top, c(0, 2, 0)));
    }

    @Test
    void aLowBlockDoesNotHideWhatIsBehindItFromAHighEye() {
        String slab = "minecraft:oak_slab[type=bottom,waterlogged=false]";
        String stairs = "minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]";
        for (String low : new String[] {slab, stairs}) {
            SimWorld w = flat().set(c(2, 1, 0), low).set(c(3, 1, 0), "minecraft:stone");
            assertEquals(SimReasons.NO_LINE_OF_SIGHT, basic.reach(w, c(0, 1, 0), c(3, 1, 0), BREAK), low);
            assertNull(rules.reach(w, c(0, 1, 0), c(3, 1, 0), BREAK), low);
        }
    }

    @Test
    void stairsHoldFeetOneCellUp() {
        SimWorld w = flat().set(c(0, 1, 0), "minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]");
        assertFalse(rules.standable(w, c(0, 1, 0)), "inside the stair block");
        assertTrue(rules.standable(w, c(0, 2, 0)), "on its tall half");
    }

    @Test
    void aChestHasItsOwnHeight() {
        SimWorld w = flat().set(c(0, 1, 0), "minecraft:chest[facing=north,type=single,waterlogged=false]");
        assertTrue(basic.standable(w, c(0, 2, 0)), "stand-in: a full cube to stand on");
        assertFalse(rules.standable(w, c(0, 2, 0)), "a chest is 14/16 high: the feet would hang above it");
        assertFalse(rules.passable(w, c(0, 1, 0)));
    }

    @Test
    void doorsAndLaddersCollideEvenWhenYouCanUseThem() {
        SimWorld open = flat().set(c(0, 1, 0), "minecraft:oak_door[facing=east,half=lower,hinge=left,open=true,powered=false]");
        assertTrue(basic.passable(open, c(0, 1, 0)));
        assertFalse(rules.passable(open, c(0, 1, 0)), "an open door is a thin panel on one side");
        SimWorld closed = flat().set(c(0, 1, 0), "minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]");
        assertFalse(basic.passable(closed, c(0, 1, 0)));
        assertFalse(rules.passable(closed, c(0, 1, 0)));
        SimWorld ladder = flat().set(c(0, 1, 0), "minecraft:ladder[facing=north,waterlogged=false]");
        assertTrue(basic.passable(ladder, c(0, 1, 0)));
        assertFalse(rules.passable(ladder, c(0, 1, 0)), "a ladder has a collision plate");
    }

    @Test
    void waterCanBeOccupiedButNotStoodOn() {
        SimWorld w = flat().set(c(0, 1, 0), "minecraft:water[level=0]");
        assertFalse(basic.passable(w, c(0, 1, 0)));
        assertTrue(rules.passable(w, c(0, 1, 0)), "a body swims through it");
        assertFalse(basic.standable(w, c(0, 1, 0)));
        assertTrue(rules.standable(w, c(0, 1, 0)), "wading with the floor under the feet");
        assertFalse(rules.standable(w, c(0, 2, 0)), "the surface does not hold feet");
    }

    // ---- what the verdicts map to ----

    @Test
    void questionsThatAreNotAboutPositionDoNotRefuseTheSpot() {
        SimWorld w = flat().set(c(1, 1, 0), "minecraft:stone");
        // Placing into an occupied cell, breaking air, using air: the body's own checks report those.
        assertNull(rules.reach(w, c(0, 1, 0), c(1, 1, 0), PLACE));
        assertNull(rules.reach(w, c(0, 1, 0), c(2, 1, 0), BREAK));
        assertNull(rules.reach(w, c(0, 1, 0), c(2, 1, 0), USE));
        w.set(c(2, 1, 0), "minecraft:bedrock");
        assertNull(rules.reach(w, c(0, 1, 0), c(2, 1, 0), BREAK));
    }

    @Test
    void aRayThroughCellsNobodyLoadedCannotBeJudgedSoItIsNotSeen() {
        SimWorld w = SimWorld.sparse();
        w.fill(new Box(c(-1, 0, -1), c(4, 4, 1)), "minecraft:air");
        w.set(c(3, 1, 0), "minecraft:stone");
        assertNull(rules.reach(w, c(0, 1, 0), c(3, 1, 0), BREAK), "everything loaded");
        for (Cell cell : new Box(c(1, 0, -1), c(2, 4, 1))) w.unload(cell);
        assertEquals(SimReasons.NO_LINE_OF_SIGHT, rules.reach(w, c(0, 1, 0), c(3, 1, 0), BREAK));
    }
}
