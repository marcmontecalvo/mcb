package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A wall along x at z 0 with an iron door at 0,64,0; whoever comes from the north stands at z -1. */
class DoorSwitchesTest {
    private static final Cell DOOR = new Cell(0, 64, 0), NORTH = new Cell(0, 64, -1), SOUTH = new Cell(0, 64, 1);
    private static final String BUTTON = "minecraft:stone_button[face=wall,facing=%s,powered=false]", STONE = "minecraft:smooth_stone";
    private final MemoryWorld world = new MemoryWorld();

    DoorSwitchesTest() {
        for (int x = -20; x <= 20; x++) {
            for (int z = -5; z <= 5; z++) world.set(new Cell(x, 63, z), STONE);
            for (int y = 64; y <= 67; y++) world.set(new Cell(x, y, 0), STONE);
        }
        world.set(DOOR, "minecraft:iron_door[facing=south,half=lower,hinge=left,open=false,powered=false]");
        world.set(DOOR.offset(0, 1, 0), "minecraft:iron_door[facing=south,half=upper,hinge=left,open=false,powered=false]");
    }

    private ReachWorld reach() {
        return new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());
    }

    private List<Cell> switches() {
        assertEquals(DoorSwitches.of(reach(), DOOR), DoorSwitches.of(reach(), DOOR.offset(0, 1, 0)), "either half is the door");
        return DoorSwitches.of(reach(), DOOR);
    }

    private boolean from(Cell feet) {
        return DoorSwitches.openedFrom(reach(), switches(), feet);
    }

    @Test
    void aButtonOnTheBlockBesideTheDoorOpensItFromItsOwnSide() {
        Cell button = new Cell(1, 65, -1);
        world.set(button, BUTTON.formatted("north"));
        assertEquals(List.of(button), switches());
        assertTrue(from(NORTH));
        assertFalse(from(SOUTH), "nobody reaches through a shut door");
    }

    @Test
    void aButtonOneBlockFurtherOnOpensNothing() {
        world.set(new Cell(2, 65, -1), BUTTON.formatted("north"));
        assertEquals(List.of(), switches());
    }

    @Test
    void aPlateBeforeTheDoorOpensItForWhoeverStandsOnIt() {
        world.set(NORTH, "minecraft:stone_pressure_plate[powered=false]");
        assertEquals(List.of(NORTH), switches());
        assertTrue(from(NORTH));
        assertFalse(from(SOUTH));
        assertFalse(from(NORTH.offset(0, 0, -1)), "no hand presses a plate");
    }

    @Test
    void dustCarriesALeversPowerToTheDoor() {
        // on top of the wall: a lever on the wall's face, dust over the block behind it, along to the block over the door
        Cell lever = new Cell(4, 66, -1);
        world.set(lever, "minecraft:lever[face=wall,facing=north,powered=false]");
        for (int x = 0; x <= 4; x++) {
            world.set(new Cell(x, 67, 0), "minecraft:redstone_wire[east=side,north=none,power=0,south=none,west=side]");
        }
        assertEquals(List.of(lever), switches());
        world.set(new Cell(2, 67, 0), "minecraft:air");
        assertEquals(List.of(), switches(), "the dust is cut");
    }

    @Test
    void dustClimbsAStepAndEndsAfterFifteen() {
        String dust = "minecraft:redstone_wire[east=side,north=none,power=0,south=none,west=side]";
        // beside the wall, on the floor: from a lever on the floor to the block beside the door
        world.set(new Cell(1, 64, 1), "minecraft:redstone_wire[east=side,north=side,power=0,south=none,west=none]");
        world.set(new Cell(2, 64, 1), STONE);
        world.set(new Cell(2, 65, 1), dust);
        for (int x = 3; x <= 15; x++) world.set(new Cell(x, 64, 1), dust);
        Cell lever = new Cell(16, 64, 1);
        world.set(lever, "minecraft:lever[face=floor,facing=north,powered=false]");
        assertEquals(List.of(lever), switches());
        world.set(lever, dust);
        world.set(new Cell(17, 64, 1), "minecraft:lever[face=floor,facing=north,powered=false]");
        assertEquals(List.of(), switches(), "one more is too far");
    }

    @Test
    void glassPassesNothingOnAndASwitchThatIsOnIsNoHelp() {
        Cell lever = new Cell(1, 65, -1);
        world.set(lever, "minecraft:lever[face=wall,facing=north,powered=true]");
        assertEquals(List.of(), switches());
        world.set(lever, "minecraft:lever[face=wall,facing=north,powered=false]");
        assertEquals(List.of(lever), switches());
        world.set(new Cell(1, 65, 0), "minecraft:glass");
        assertEquals(List.of(), switches());
    }

    @Test
    void aTorchIsNotFollowed() {
        world.set(new Cell(1, 65, 0), "minecraft:redstone_wall_torch[facing=west,lit=false]");
        world.set(new Cell(2, 65, -1), "minecraft:lever[face=wall,facing=north,powered=false]");
        assertEquals(List.of(), switches());
    }
}
