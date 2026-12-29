package com.vulpine.mcb.body;

/**
 * A flight rolled forward over the skyline: where a body that holds a look comes to, and what it meets on the way. The
 * body's height does not matter, for all that is under a column's top is taken for solid.
 */
final class GlidePath {
    enum End { ALOFT, DOWN, WALL, UNKNOWN }

    /**
     * How it ended, after how many ticks, and the flight there.
     *
     * @param margin the least height over the ground on the way
     * @param ground what the body came down on
     * @param sink the speed it sank at when the last tick began: the game forgets a fall then, unless it is a fast one
     *     ({@code Entity.checkFallDistanceAccumulation})
     */
    record Outcome(End end, int ticks, Glide at, double margin, int ground, double sink) {
        /** It touches down without a fall that counts. */
        boolean soft() { return sink < .45; }

        double speed() { return Math.hypot(at.vx, at.vz); }
    }

    /** The pitch the body holds in the coming tick of its flight. */
    @FunctionalInterface
    interface Tilt { double at(Glide flight, int tick); }

    /** Half as wide as the body is taken for: more than its .3, and still clear of the columns beside the one it stands in. */
    private static final double HALF = .45;

    private GlidePath() { }

    /** Rolls the flight on from {@code from} (left as it is) along {@code yaw}, a rocket burning for the first {@code burn} ticks. */
    static Outcome roll(Glide from, double yaw, Tilt tilt, int burn, int ticks, Skyline sky) {
        var g = new Glide(from.x, from.y, from.z, from.vx, from.vy, from.vz);
        double margin = Double.POSITIVE_INFINITY, held = Double.NaN;
        double[] look = null;
        for (int t = 1; t <= ticks; t++) {
            double pitch = tilt.at(g, t);
            if (pitch != held) look = Glide.look(yaw, held = pitch);
            double before = g.y, sink = -g.vy;
            g.tick(look, pitch, t <= burn);
            int top = Integer.MIN_VALUE, x0 = (int) Math.floor(g.x - HALF), x1 = (int) Math.floor(g.x + HALF);
            int z0 = (int) Math.floor(g.z - HALF), z1 = (int) Math.floor(g.z + HALF);
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) top = Math.max(top, sky.top(x, z));
            if (top == Skyline.UNKNOWN) return new Outcome(End.UNKNOWN, t, g, margin, top, sink);
            if (top > before + 1e-6) return new Outcome(End.WALL, t, g, margin, top, sink);
            if (g.y <= top) return new Outcome(End.DOWN, t, g, margin, top, sink);
            margin = Math.min(margin, g.y - top);
        }
        return new Outcome(End.ALOFT, ticks, g, margin, 0, 0);
    }
}
