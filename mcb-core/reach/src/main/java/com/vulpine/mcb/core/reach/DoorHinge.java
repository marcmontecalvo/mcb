package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * On which side a door placed now gets its hinge (vanilla DoorBlock.getHinge). Full blocks and a door beside it decide;
 * only where they are even does the half of the block that is clicked.
 */
public final class DoorHinge {
    private DoorHinge() {}

    /** Whether this lower door half can get the hinge it names from some click, as the blocks beside it are. True for anything else. */
    public static boolean possible(ReachWorld world, Cell cell, String state) {
        BlockState door = BlockState.parse(state);
        String hinge = door.property("hinge");
        Face facing = Face.of(door.property("facing"));
        if (hinge == null || facing == null || !"lower".equals(door.property("half"))) return true;
        Cell left = turnedLeft(facing).step(cell);
        Cell right = turnedLeft(facing).opposite().step(cell);
        int toRight = full(world, right) + full(world, right.offset(0, 1, 0)) - full(world, left) - full(world, left.offset(0, 1, 0));
        boolean leftDoor = lowerDoor(world, left);
        boolean rightDoor = lowerDoor(world, right);
        if (leftDoor && !rightDoor || toRight > 0) return hinge.equals("right");
        if (rightDoor && !leftDoor || toRight < 0) return hinge.equals("left");
        return true;
    }

    private static Face turnedLeft(Face facing) {
        return switch (facing) {
            case NORTH -> Face.WEST; case WEST -> Face.SOUTH; case SOUTH -> Face.EAST; default -> Face.NORTH;
        };
    }

    private static int full(ReachWorld world, Cell cell) {
        return world.state(cell) != null && world.collision(cell).equals(List.of(Box3.FULL)) ? 1 : 0;
    }

    private static boolean lowerDoor(ReachWorld world, Cell cell) {
        String state = world.state(cell);
        return state != null && BlockState.name(state).endsWith("_door") && "lower".equals(BlockState.property(state, "half"));
    }
}
