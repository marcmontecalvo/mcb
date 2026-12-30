package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Comparator;
import java.util.Set;

/**
 * Which nether portal a body comes out of, by the game's own rule: from where it stands in one, eight blocks of overworld are
 * one of the nether and the height stays as it is. Of the portals up to 16 blocks from there in the nether, or 128 in the
 * overworld, on each axis and at any height, it is the one with the nearest cell; of two as near the lower. With none the game
 * makes one.
 */
public final class PortalLinks {
    private static final int SCALE = 8, IN_NETHER = 16, IN_OVERWORLD = 128;
    /** The far side of a cell, for who stands right at it. */
    private static final double EDGE = 1 - 1e-6;

    private PortalLinks() {}

    /** Where the game looks for the other end. */
    public static Cell target(boolean toNether, double x, double y, double z) {
        double scale = toNether ? 1.0 / SCALE : SCALE;
        return new Cell((int) Math.floor(x * scale), (int) Math.floor(y), (int) Math.floor(z * scale));
    }

    /** The one of {@code there} a body at that place comes out of, each given by its cells; null when the game would make a new one. */
    public static Set<Cell> exit(boolean toNether, double x, double y, double z, Collection<Set<Cell>> there) {
        Cell target = target(toNether, x, y, z);
        int reach = toNether ? IN_NETHER : IN_OVERWORLD;
        Set<Cell> best = null;
        long bestFar = 0;
        int bestY = 0;
        for (Set<Cell> portal : there) {
            for (Cell c : portal) {
                long dx = c.x() - target.x(), dy = c.y() - target.y(), dz = c.z() - target.z();
                if (Math.abs(dx) > reach || Math.abs(dz) > reach) continue;
                long far = dx * dx + dy * dy + dz * dz;
                if (best != null && (far > bestFar || far == bestFar && c.y() >= bestY)) continue;
                best = portal;
                bestFar = far;
                bestY = c.y();
            }
        }
        return best;
    }

    /** From everywhere a body can stand in {@code from} it comes out of {@code to}, which is one of {@code there}. */
    public static boolean leads(Set<Cell> from, boolean toNether, Set<Cell> to, Collection<Set<Cell>> there) {
        int floor = from.stream().min(Comparator.comparingInt(Cell::y)).orElseThrow().y();
        for (Cell c : from) {
            if (c.y() != floor) continue;
            for (double x : new double[] {0, EDGE}) for (double z : new double[] {0, EDGE}) {
                if (!to.equals(exit(toNether, c.x() + x, c.y(), c.z() + z, there))) return false;
            }
        }
        return true;
    }
}
