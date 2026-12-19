package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Where a hand-off happens: the registry the reservation goes in, the ground as the hand-off sees it (the unfiltered
 * view: it reads what it reserved), where a body may stand ({@code null}: the giver never steps aside), which cells hold
 * a liquid ({@code null}: not known, the giver throws straight at the receiver) and how both walk.
 */
public record HandoffSite(Handoffs registry, DropView drops, Predicate<Cell> standable, Predicate<Cell> liquid, WalkRules walk) {
    /** A stack this close (flat, blocks) to a body takes it. */
    static final double RANGE = 1.0;
    /** A stack this close to the giver comes back to it once the pickup delay is over. */
    static final double SUCK = 1.8;
    /** The giver stands this far from where the items landed, at least and at most. */
    static final double CLEAR = 3, CLEAR_MAX = 4.5;
    /**
     * A level throw from a standing player comes down this far ahead of it, give or take (item velocity 0.3 from the
     * eyes, gravity 0.04, drag 0.98: about 3.3 blocks to the floor, more where it slides or floats on): the stretch a
     * toss may land on, and the steps it is read in.
     */
    static final double LANDS_FROM = 3, LANDS_TO = 4.5, LANDS_STEP = 0.5;
    /** The giver may aim this many cells off the receiver's, to land its toss on dry ground. */
    static final int AIM_OFF = 2;

    public HandoffSite {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(drops, "drops");
        Objects.requireNonNull(walk, "walk");
    }

    /** A site that knows of no liquid. */
    public HandoffSite(Handoffs registry, DropView drops, Predicate<Cell> standable, WalkRules walk) {
        this(registry, drops, standable, null, walk);
    }

    /**
     * Where the giver aims a level throw at the receiver standing in {@code place}: the receiver's own cell, a block
     * over the giver's feet, unless the stretch it lands on holds liquid (a stack that lands in water floats off, a
     * stack in lava burns) and a heading at a cell near the receiver lands it on ground a body can stand on instead,
     * as a player hands something over onto the floor beside the other. The nearest such cell to the receiver; the
     * receiver's own when none is.
     */
    Cell aim(Pose giver, Cell place) {
        int y = giver.cell().y() + 1;
        Cell direct = new Cell(place.x(), y, place.z());
        if (liquid == null || landsDry(giver, place, place)) return direct;
        Cell best = null;
        double nearest = Double.MAX_VALUE;
        for (int x = -AIM_OFF; x <= AIM_OFF; x++) {
            for (int z = -AIM_OFF; z <= AIM_OFF; z++) {
                Cell at = place.offset(x, 0, z);
                double off = Math.hypot(x, z);
                if (off == 0 || off >= nearest || !landsDry(giver, place, at)) continue;
                best = at;
                nearest = off;
            }
        }
        return best == null ? direct : new Cell(best.x(), y, best.z());
    }

    /** What lies in the cells a throw at {@code at} comes down on, around {@code place}'s height, is dry ground to stand on. */
    private boolean landsDry(Pose giver, Cell place, Cell at) {
        double dx = at.x() + .5 - giver.x(), dz = at.z() + .5 - giver.z();
        double far = Math.hypot(dx, dz);
        if (far < 1e-6) return true;
        Cell last = null;
        for (double r = LANDS_FROM; r <= LANDS_TO + 1e-9; r += LANDS_STEP) {
            Cell column = new Cell((int) Math.floor(giver.x() + dx / far * r), place.y(), (int) Math.floor(giver.z() + dz / far * r));
            if (column.equals(last)) continue;
            last = column;
            boolean ground = standable == null;
            for (int up = -1; up <= 1; up++) {
                Cell c = column.offset(0, up, 0);
                if (liquid.test(c)) return false;
                ground |= standable.test(c);
            }
            if (!ground) return false;
        }
        return true;
    }

    /**
     * How far under and over a body's feet the game's pickup reaches a stack: the player's box (1.8 tall) grown by 0.5
     * up and down meets the item's (0.25 tall) from 0.75 below the feet to 2.3 above them. A stack a full block down,
     * in a hole or at the foot of a step, is out of reach from above.
     */
    static final double REACH_BELOW = 0.75, REACH_ABOVE = 2.3;

    /** The drop is within {@code flat} blocks of the body, level enough for the game to pick it up. */
    static boolean within(Body body, Drop drop, double flat) {
        var p = body.pose();
        double dy = drop.y() - p.y();
        return Math.hypot(drop.x() - p.x(), drop.z() - p.z()) <= flat && dy > -REACH_BELOW && dy < REACH_ABOVE;
    }

    /** Places to stand {@link #CLEAR} to {@link #CLEAR_MAX} blocks from a cell, level or a step off; none without a standable test. */
    TreeSet<Cell> stands(Cell from) {
        var found = new TreeSet<Cell>();
        if (standable == null) return found;
        int r = (int) Math.ceil(CLEAR_MAX);
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                double d = Math.hypot(x, z);
                if (d < CLEAR || d > CLEAR_MAX) continue;
                for (int y = -1; y <= 1; y++) {
                    Cell c = from.offset(x, y, z);
                    if (standable.test(c)) found.add(c);
                }
            }
        }
        return found;
    }
}
