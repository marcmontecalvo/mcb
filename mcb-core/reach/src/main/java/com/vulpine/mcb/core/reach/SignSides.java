package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;

/** SignBlockEntity.getSlotPlayerIsFacing: a sign shows whoever uses it the side they stand on, whatever face they click. */
final class SignSides {
    /** Right in the sign's own plane the side turns on a hair: that near it counts as neither. */
    private static final double MARGIN = 0.05;

    private SignSides() {}

    static boolean sees(boolean front, String state, Vec eye, Cell sign) {
        double turn = Math.toRadians(turn(state)), x = 0.5, z = 0.5;
        double towardX = -Math.sin(turn), towardZ = Math.cos(turn);
        if (BlockState.name(state).endsWith("_wall_sign")) { // its board is on the wall behind it
            x -= towardX * 7 / 16;
            z -= towardZ * 7 / 16;
        }
        double before = (eye.x() - sign.x() - x) * towardX + (eye.z() - sign.z() - z) * towardZ;
        return front ? before > MARGIN : before < -MARGIN;
    }

    /** Where the front looks, as a yaw: 0 is south, 90 west. */
    private static double turn(String state) {
        String rotation = BlockState.property(state, "rotation");
        if (rotation != null) return Integer.parseInt(rotation) * 22.5;
        String facing = BlockState.property(state, "facing");
        return switch (facing == null ? "south" : facing) {
            case "west" -> 90;
            case "north" -> 180;
            case "east" -> 270;
            default -> 0;
        };
    }
}
