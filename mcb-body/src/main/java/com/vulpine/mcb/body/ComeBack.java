package com.vulpine.mcb.body;

import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Where a body that comes back to the world is put. Pure: tested by {@code ComeBackTest}. */
final class ComeBack {
    /** Sixteenths of a block looked at over the place itself. */
    private static final int UP = 32;
    /** How far round it the next free place is looked for. */
    private static final int ROUND = 8;

    private ComeBack() { }

    /**
     * The first {@code free} height at or up to two blocks over {@code at}. A body is kept by the cell it stood in: one that stood
     * on a garden wall, a block and a half high, came back inside the wall and could not get out
     * (live run 20261230T144216356966Z). Where others have built over it meanwhile, the nearest cell that is free and that it
     * {@code stands} in: one came back inside a chest with another on it, and stood there for good (giant base, December 31).
     */
    static Vec3 to(Vec3 at, Predicate<Vec3> free, Predicate<Vec3> stands) {
        for (int up = 0; up <= UP; up++) {
            var spot = at.add(0, up / 16.0, 0);
            if (free.test(spot)) return spot;
        }
        var floor = new Vec3(at.x, Math.floor(at.y), at.z);
        Vec3 best = null;
        for (int dx = -ROUND; dx <= ROUND; dx++) {
            for (int dy = -ROUND; dy <= ROUND; dy++) {
                for (int dz = -ROUND; dz <= ROUND; dz++) {
                    var spot = floor.add(dx, dy, dz);
                    if (best != null && spot.distanceToSqr(at) >= best.distanceToSqr(at)) continue;
                    if (free.test(spot) && stands.test(spot)) best = spot;
                }
            }
        }
        return best == null ? at : best;
    }
}
