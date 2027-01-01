package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * What every stand search shares: the cells around a target, the clean-feet rule, the off-centre
 * eyes of a sound stand and the one ranking order (companion_body.stances, prop_stances).
 */
final class Stands {
    /** The eye offsets a sound stand must still work from (the motor stops within 0.2 of the centre). */
    private static final double[][] OFFSETS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private Stands() {}

    /** Cells within {@code r} of the target sideways and from {@code minDy} up to {@code maxDy} above it. */
    static List<Cell> around(Cell target, int r, int minDy, int maxDy) {
        var out = new ArrayList<Cell>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = minDy; dy <= maxDy; dy++) out.add(target.offset(dx, dy, dz));
            }
        }
        return out;
    }

    static int radius(double reach) {
        return (int) Math.ceil(reach);
    }

    static boolean isScaffolding(String state) {
        return state != null && BlockState.name(state).equals(ItemIds.SCAFFOLDING);
    }

    /**
     * No collision box in the feet cell (scaffolding does not count: the body climbs through it).
     * A stand in a carpet makes the body step up first, so it ranks behind clean ones; on a slab that fills the cell
     * from side to side it stands as on any floor.
     */
    static boolean cleanFeet(ReachWorld world, Cell feet) {
        String state = world.state(feet);
        return state == null || isScaffolding(state) || world.collision(feet).isEmpty()
            || !world.standable(feet) && world.walkable(feet);
    }

    /** The goal still works from all four eyes {@link Spots#SOUND_OFFSET} off the centre of the stand. */
    static boolean sound(ReachCheck check, Cell stand, Goal.Reach goal, Set<Cell> supports) {
        return sound(check.world().eyeAt(stand), eye -> check.check(eye, goal, supports).ok());
    }

    /** As {@link #sound(ReachCheck, Cell, Goal.Reach, Set)} for any test of an eye. */
    static boolean sound(Cell stand, java.util.function.Predicate<Vec> works) {
        return sound(ReachCheck.eyeAt(stand), works);
    }

    static boolean sound(Vec centre, java.util.function.Predicate<Vec> works) {
        for (double[] o : OFFSETS) {
            if (!works.test(centre.add(o[0] * Spots.SOUND_OFFSET, 0, o[1] * Spots.SOUND_OFFSET))) return false;
        }
        return true;
    }

    /** A stand with what ranks it. {@code covers} and {@code claimed} are 0 / false where a search has no such idea. */
    record Ranked(Cell stand, int walk, long distanceSquared, boolean clean, boolean claimed, int covers) {
        /** Steps to walk; a stand the flood did not reach counts by crow distance (it ranks last anyway). */
        double cost() {
            return walk >= 0 ? walk : Math.sqrt(distanceSquared);
        }
    }

    /**
     * Walkable first, clean feet, unclaimed, walking cost less three steps per cell also placed
     * (each saves about that much walking), cost, distance from the body, then the cell.
     */
    static final Comparator<Ranked> ORDER = Comparator
        .comparing((Ranked r) -> r.walk() < 0)
        .thenComparing(r -> !r.clean())
        .thenComparing(Ranked::claimed)
        .thenComparingDouble(r -> r.cost() - 3.0 * r.covers())
        .thenComparingDouble(Ranked::cost)
        .thenComparingLong(Ranked::distanceSquared)
        .thenComparing(Ranked::stand);
}
