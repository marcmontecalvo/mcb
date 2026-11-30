package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;

/** The six faces of a cell, named as Minecraft's {@code Direction} serializes them. */
public enum Face {
    DOWN(0, -1, 0), UP(0, 1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1), WEST(-1, 0, 0), EAST(1, 0, 0);

    public final int dx, dy, dz;

    Face(int dx, int dy, int dz) {
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
    }

    /** 0 = x, 1 = y, 2 = z. */
    public int axis() {
        return dx != 0 ? 0 : dy != 0 ? 1 : 2;
    }

    /** +1 when the face points toward increasing coordinates. */
    public int sign() {
        return dx + dy + dz;
    }

    public boolean horizontal() {
        return dy == 0;
    }

    public Face opposite() {
        return switch (this) {
            case DOWN -> UP; case UP -> DOWN; case NORTH -> SOUTH; case SOUTH -> NORTH; case WEST -> EAST; case EAST -> WEST;
        };
    }

    public Cell step(Cell c) {
        return c.offset(dx, dy, dz);
    }

    /** "up", "north", ...: the blockstate and event spelling. */
    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    /** The face named by a property value ("north"), or null when it names none. */
    public static Face of(String id) {
        if (id == null) return null;
        for (Face f : values()) if (f.id().equals(id)) return f;
        return null;
    }
}
