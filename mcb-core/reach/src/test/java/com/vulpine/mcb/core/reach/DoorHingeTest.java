package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** Vanilla's rule for a door's hinge: blocks and doors beside it first, the click only where they are even. */
class DoorHingeTest {
    private static final Cell AT = new Cell(4, 64, 4);
    private static final String STONE = "minecraft:stone";

    private static String door(String facing, String half, String hinge) {
        return "minecraft:oak_door[facing=" + facing + ",half=" + half + ",hinge=" + hinge + ",open=false,powered=false]";
    }

    private static void only(String hinge, String facing, MemoryWorld world) {
        var reach = ReachFixtures.world(world);
        assertEquals(!"right".equals(hinge), DoorHinge.possible(reach, AT, door(facing, "lower", "left")), "left");
        assertEquals(!"left".equals(hinge), DoorHinge.possible(reach, AT, door(facing, "lower", "right")), "right");
    }

    @Test
    void theClickDecidesBetweenEvenSides() {
        only("either", "south", new MemoryWorld());
        only("either", "south", new MemoryWorld().set(AT.offset(1, 0, 0), STONE).set(AT.offset(-1, 0, 0), STONE));
        only("either", "south", new MemoryWorld().set(AT.offset(1, 0, 0), STONE).set(AT.offset(-1, 1, 0), STONE));
    }

    @Test
    void theHingeGoesToTheSideWithMoreFullBlocks() {
        only("left", "south", new MemoryWorld().set(AT.offset(1, 0, 0), STONE));
        only("right", "south", new MemoryWorld().set(AT.offset(-1, 1, 0), STONE));
        only("left", "north", new MemoryWorld().set(AT.offset(-1, 0, 0), STONE));
        only("left", "west", new MemoryWorld().set(AT.offset(0, 0, 1), STONE));
        only("left", "east", new MemoryWorld().set(AT.offset(0, 0, -1), STONE));
        only("either", "south", new MemoryWorld().set(AT.offset(1, 0, 0), "minecraft:oak_slab[type=bottom,waterlogged=false]"));
    }

    @Test
    void aDoorBesideItPutsTheHingeOnTheFarSide() {
        only("right", "south", new MemoryWorld().set(AT.offset(1, 0, 0), door("south", "lower", "left")));
        only("left", "south", new MemoryWorld().set(AT.offset(-1, 0, 0), door("south", "lower", "right")));
        only("either", "south", new MemoryWorld().set(AT.offset(-1, 0, 0), door("south", "upper", "right")));
    }

    @Test
    void whatIsNoDoorIsNotAsked() {
        var world = ReachFixtures.world(new MemoryWorld().set(AT.offset(1, 0, 0), STONE));
        assertTrue(DoorHinge.possible(world, AT, STONE));
        assertTrue(DoorHinge.possible(world, AT, door("south", "upper", "right")));
        assertTrue(DoorHinge.possible(world, AT, "minecraft:oak_trapdoor[facing=south,half=bottom,open=false]"));
    }
}
