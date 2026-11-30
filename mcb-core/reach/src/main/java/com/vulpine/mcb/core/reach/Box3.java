package com.vulpine.mcb.core.reach;

/** An axis-aligned box in a cell's own coordinates (0..1 per axis; a fence's collision goes to 1.5). */
public record Box3(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
    public static final Box3 FULL = new Box3(0, 0, 0, 1, 1, 1);

    public Box3 {
        if (minX > maxX || minY > maxY || minZ > maxZ) throw new IllegalArgumentException("inverted box");
    }

    /** A box in sixteenths, as vanilla's {@code Block.box} writes shapes. */
    public static Box3 px(double x0, double y0, double z0, double x1, double y1, double z1) {
        return new Box3(x0 / 16, y0 / 16, z0 / 16, x1 / 16, y1 / 16, z1 / 16);
    }

    public double min(int axis) {
        return switch (axis) { case 0 -> minX; case 1 -> minY; default -> minZ; };
    }

    public double max(int axis) {
        return switch (axis) { case 0 -> maxX; case 1 -> maxY; default -> maxZ; };
    }
}
