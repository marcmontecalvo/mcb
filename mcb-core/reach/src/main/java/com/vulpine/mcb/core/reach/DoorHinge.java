package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * On which side a door placed now gets its hinge (vanilla DoorBlock.getHinge). Full blocks and a door beside it decide;
 * only where they are even does the half of the block that is clicked.
 */
public final class DoorHinge {
    private static final double MIDDLE = 1e-6;

    private DoorHinge() {}

    /** Whether this lower door half can get the hinge it names from some click, as the blocks beside it are. True for anything else. */
    public static boolean possible(ReachWorld world, Cell cell, String state) {
        BlockState door = BlockState.parse(state);
        String forced = forced(world, cell, door);
        return forced == null || forced.equals(door.property("hinge"));
    }

    /** Whether a click at {@code hit} gives the door in {@code cell} the hinge it names. True for anything else. */
    static boolean made(ReachWorld world, Cell cell, BlockState door, Vec hit) {
        if (!lowerHalf(door)) return true;
        String forced = forced(world, cell, door);
        if (forced != null) return forced.equals(door.property("hinge"));
        // how far toward the left of the doorway, seen the way the door faces: exactly the middle is not promised
        double left = switch (Face.of(door.property("facing"))) {
            case SOUTH -> hit.x() - cell.x();
            case NORTH -> cell.x() + 1 - hit.x();
            case WEST -> hit.z() - cell.z();
            default -> cell.z() + 1 - hit.z();
        } - 0.5;
        return "left".equals(door.property("hinge")) ? left > MIDDLE : left < -MIDDLE;
    }

    private static boolean lowerHalf(BlockState door) {
        return door.name().endsWith("_door") && door.property("hinge") != null && Face.of(door.property("facing")) != null
                && "lower".equals(door.property("half"));
    }

    /** The hinge that the blocks and doors beside it decide; null when the click does, or for anything but a lower door half. */
    private static String forced(ReachWorld world, Cell cell, BlockState door) {
        if (!lowerHalf(door)) return null;
        Face facing = Face.of(door.property("facing"));
        Cell left = turnedLeft(facing).step(cell);
        Cell right = turnedLeft(facing).opposite().step(cell);
        int toRight = full(world, right) + full(world, right.offset(0, 1, 0)) - full(world, left) - full(world, left.offset(0, 1, 0));
        boolean leftDoor = lowerDoor(world, left);
        boolean rightDoor = lowerDoor(world, right);
        if (leftDoor && !rightDoor || toRight > 0) return "right";
        if (rightDoor && !leftDoor || toRight < 0) return "left";
        return null;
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
