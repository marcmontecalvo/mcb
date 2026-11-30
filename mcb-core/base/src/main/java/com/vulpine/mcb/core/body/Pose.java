package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.Cell;

/** Where a body is and which way it faces (feet position, degrees). */
public record Pose(double x, double y, double z, float yaw, float pitch, boolean onGround) {
    /** The block the feet are in. */
    public Cell cell() {
        return new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    /** Distance from the feet to the bottom-centre of a cell (where a body stands on it). */
    public double distanceTo(Cell c) {
        double dx = x - (c.x() + 0.5), dy = y - c.y(), dz = z - (c.z() + 0.5);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
