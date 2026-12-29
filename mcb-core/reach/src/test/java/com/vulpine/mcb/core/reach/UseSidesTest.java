package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Goal.Purpose;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.Arrays;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Blocks a click does different things on from different sides: signs, and shelves with their slots in front. */
class UseSidesTest {
    private static final Cell AT = new Cell(0, 64, 0);
    private static final Vec SOUTH = new Vec(0.5, 65.62, 2.5), NORTH = new Vec(0.5, 65.62, -1.5), EAST = new Vec(2.5, 65.62, 0.5), WEST = new Vec(-1.5, 65.62, 0.5);

    private static String from(String state, Vec eye, Purpose purpose) {
        var world = new MemoryWorld().fill(new Box(new Cell(-5, 60, -5), new Cell(5, 70, 5)), "minecraft:air").set(AT, state);
        return new ReachCheck(ReachFixtures.world(world)).check(eye, new Goal.Reach(AT, purpose, null, Set.of()), Set.of()).reason();
    }

    private static void sides(String state, Vec front, Vec back) {
        assertEquals(from(state, front, Purpose.USE), from(state, front, Purpose.USE_FRONT), "from before " + state);
        assertEquals("no_line_of_sight", from(state, back, Purpose.USE_FRONT), "from behind " + state);
        assertEquals(from(state, back, Purpose.USE), from(state, back, Purpose.USE_BACK), "the back from behind " + state);
        assertEquals("no_line_of_sight", from(state, front, Purpose.USE_BACK), "the back from before " + state);
    }

    @Test
    void aSignIsReadFromTheSideItsWordsAreOn() {
        sides("minecraft:oak_sign[rotation=0,waterlogged=false]", SOUTH, NORTH);
        sides("minecraft:oak_sign[rotation=4,waterlogged=false]", WEST, EAST);
        sides("minecraft:spruce_hanging_sign[attached=false,rotation=8,waterlogged=false]", NORTH, SOUTH);
        sides("minecraft:oak_wall_sign[facing=east,waterlogged=false]", EAST, WEST);
        sides("minecraft:oak_wall_hanging_sign[facing=north,waterlogged=false]", NORTH, SOUTH);
    }

    @Test
    void besideASignNeitherSideIsSure() {
        String sign = "minecraft:oak_sign[rotation=0,waterlogged=false]";
        assertEquals("no_line_of_sight", from(sign, EAST, Purpose.USE_FRONT));
        assertEquals("no_line_of_sight", from(sign, EAST, Purpose.USE_BACK));
    }

    @Test
    void aShelfIsUsedFromItsFront() {
        String shelf = "minecraft:chiseled_bookshelf[facing=south]";
        assertEquals(from("minecraft:stone", SOUTH, Purpose.USE), from(shelf, SOUTH, Purpose.USE));
        assertEquals("no_line_of_sight", from(shelf, NORTH, Purpose.USE));
    }

    private static String fill(Vec eye, Cell wall, int... slots) {
        var world = new MemoryWorld().fill(new Box(new Cell(-5, 60, -5), new Cell(5, 70, 5)), "minecraft:air")
            .set(AT, "minecraft:chiseled_bookshelf[facing=south]");
        if (wall != null) world.set(wall, "minecraft:stone");
        var check = new ReachCheck(ReachFixtures.world(world));
        var asked = Arrays.stream(slots).boxed().toList();
        String reason = check.fillFrom(eye, AT, asked).reason();
        assertEquals(reason, check.check(eye, Work.fill(AT, asked).goal(), Set.of()).reason(), "the goal says the same");
        return reason;
    }

    /** Slots count from the top left as one looks at the front: here west is left. */
    @Test
    void aShelfIsFilledFromWhereEachOfTheSlotsIsSeen() {
        Vec before = new Vec(0.5, 64.5, 3.5), east = new Vec(3.9, 64.5, 1.7);
        assertEquals("ok", fill(before, null, 0, 1, 2, 3, 4, 5));
        assertEquals("no_line_of_sight", fill(NORTH, null, 0));
        Cell beside = new Cell(1, 64, 1); // hides the right of the front from an eye further east
        assertEquals("ok", fill(east, null, 0, 1, 2, 3, 4, 5));
        assertEquals("no_line_of_sight", fill(east, beside, 2));
        assertEquals("out_of_reach", fill(new Vec(0.5, 64.5, 6.5), null, 0));
    }

    private static String hang(Cell cell, String side, Vec eye) {
        var world = new MemoryWorld().fill(new Box(new Cell(-5, 60, -5), new Cell(5, 70, 5)), "minecraft:air").set(AT, "minecraft:stone")
            .set(new Cell(0, 64, 1), "minecraft:oak_button[face=wall,facing=south,powered=false]");
        return new ReachCheck(ReachFixtures.world(world)).check(eye, Work.hang(cell, side).goal(), Set.of()).reason();
    }

    @Test
    void aFrameHangsOnTheSideItLooksToFromCloseBy() {
        Cell before = new Cell(0, 64, 1);
        assertEquals(from("minecraft:stone", SOUTH, Purpose.USE), hang(before, "south", SOUTH), "past the button in the same cell");
        assertEquals("no_line_of_sight", hang(before, "south", NORTH), "from behind the wall");
        assertEquals("no_support_face", hang(before, "north", SOUTH), "nothing to hang it on");
        assertEquals("out_of_reach", hang(before, "south", new Vec(0.5, 65.62, 4.6)), "an item goes in from three blocks, not four and a half");
        assertEquals(from("minecraft:stone", SOUTH, Purpose.USE), hang(new Cell(0, 65, 0), "up", SOUTH), "a stand on top");
    }
}
