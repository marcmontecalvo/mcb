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

    /** Ground is looked at this often along a tick's way, so that a fast body steps over none. */
    private static final double STRIDE = .9;

    private GlidePath() { }

    /** Rolls the flight on from {@code from} (left as it is) along {@code yaw}, a rocket burning for the first {@code burn} ticks. */
    static Outcome roll(Glide from, double yaw, Tilt tilt, int burn, int ticks, Skyline sky) {
        var g = new Glide(from.x, from.y, from.z, from.vx, from.vy, from.vz);
        double margin = Double.POSITIVE_INFINITY, held = Double.NaN;
        double[] look = null;
        int floor = under(sky, from.x, from.z);
        for (int t = 1; t <= ticks; t++) {
            double pitch = tilt.at(g, t);
            if (pitch != held) look = Glide.look(yaw, held = pitch);
            double x = g.x, z = g.z, sink = -g.vy;
            g.tick(look, pitch, t <= burn);
            // The game moves a body down first and then along, so a step up it has sunk below is a wall.
            boolean down = g.y <= floor;
            double y = down ? floor : g.y;
            int steps = Math.max(1, (int) Math.ceil(Math.hypot(g.x - x, g.z - z) / STRIDE)), top = floor;
            for (int i = 1; i <= steps; i++) {
                top = under(sky, x + (g.x - x) * i / steps, z + (g.z - z) * i / steps);
                if (top == Skyline.UNKNOWN) return new Outcome(End.UNKNOWN, t, g, margin, top, sink);
                if (top > y + 1e-6) return new Outcome(End.WALL, t, g, margin, top, sink);
            }
            if (down) return new Outcome(End.DOWN, t, g, margin, floor, sink);
            floor = top;
            margin = Math.min(margin, g.y - top);
        }
        return new Outcome(End.ALOFT, ticks, g, margin, 0, 0);
    }

    /** The highest ground under any part of the body. */
    private static int under(Skyline sky, double x, double z) {
        int top = Integer.MIN_VALUE, x1 = (int) Math.floor(x + HALF), z1 = (int) Math.floor(z + HALF);
        for (int cx = (int) Math.floor(x - HALF); cx <= x1; cx++) for (int cz = (int) Math.floor(z - HALF); cz <= z1; cz++) {
            top = Math.max(top, sky.top(cx, cz));
        }
        return top;
    }
}
