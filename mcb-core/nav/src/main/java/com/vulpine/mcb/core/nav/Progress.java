package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.Set;

/**
 * Which partial routes of searches that ran out of nodes are worth walking. The measure is the planner's own estimate
 * of the ticks left to the nearest end, unweighted: the bar is the least of it at any place a plan started or a partial
 * route ended. A partial route is followed only when it ends {@link #GAIN} below the bar.
 *
 * <p>Why that ends: every partial route walked to its end lowers the bar by at least the gain and the estimate is never
 * below 0, so there are finitely many, and the body cannot swing between two places: the second visit to either is no
 * lower than the first. A route broken off half way (the world changed, the motor refused an edge) has not lowered the
 * bar: the clocks bound those, and only a route that promises to end lower than any before restarts them.
 *
 * <p>An estimate by the line alone (the terrain was too much to price) has a bar of its own: two numbers of two kinds
 * are never compared, and two finite counts are still finite. The bars are against one end: once that end is no stand
 * any more (dropped, taken, filled in) what is left is another walk and they start over, once for each end, so this too
 * happens finitely often.
 */
final class Progress {
    /** Nearer than this is not nearer: what the planner itself calls a partial route worth having. */
    static final double GAIN = RoutePlanner.PARTIAL_GAIN;

    private static final class Bar {
        double least = Double.POSITIVE_INFINITY, offered = Double.POSITIVE_INFINITY;
    }

    private Bar terrain = new Bar(), line = new Bar();
    /** What the route accepted last is measured by, and where it ends. */
    private Bar bar = terrain;
    private double left;
    private Cell toward;
    private final Set<Cell> given = new HashSet<>();

    /** The ends of the next plan: the bars start over when the end they were measured to is not among them. */
    void ends(Set<Cell> stands) {
        if (toward == null || stands.isEmpty() || stands.contains(toward)) return;
        if (given.add(toward)) {
            terrain = new Bar();
            line = new Bar();
        }
        toward = null;
    }

    /** Is this route worth walking? */
    boolean accepts(RoutePlanner.Partial p) {
        Bar of = p.byLine() ? line : terrain;
        of.least = Math.min(of.least, p.from());
        if (p.left() > of.least - GAIN) return false;
        bar = of;
        left = p.left();
        toward = new Cell(p.toward().x(), (int) Math.floor(p.toward().y()), p.toward().z());
        return true;
    }

    /** The route just accepted promises to end lower than any before it. */
    boolean record() {
        if (left > bar.offered - GAIN) return false;
        bar.offered = left;
        return true;
    }

    /** The partial route was walked to its end. */
    void walked() {
        bar.least = Math.min(bar.least, left);
    }
}
