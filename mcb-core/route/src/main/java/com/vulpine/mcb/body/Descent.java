package com.vulpine.mcb.body;

/**
 * The way down onto a place: a slope held to a height over the ground, then a pull up that trades what is left of the
 * speed for a soft touchdown. The first look takes the best of many; from then on the same way down is trimmed every tick,
 * so what the body is off by is taken back and it never swings from one way to another.
 *
 * @param slope the pitch held down to the pull
 * @param flare the height over the landing the body pulls up at; infinite once it has begun to
 * @param pull the pitch held from there
 * @param yaw the look along the ground
 * @param off how far from the middle of the landing it is expected to stop, with what a hard or a fast landing costs
 * @param cost the same, and the time it takes
 */
record Descent(double slope, double flare, double pull, double yaw, double off, double cost) {
    private static final double[] SLOPES = {10, 13, 16, 20, 25, 30, 35, 40, 45, 50, 55, 60};
    private static final double[] FLARES = {1.5, 3, 5, 8};
    private static final double PULL = -35, FLATTEST = -8, STEEPEST = 75, HIGHEST_PULL = -55, LOWEST_PULL = 20;
    /** How the way down is trimmed in a tick, in degrees and blocks. */
    private static final double[] TRIM = {0, -.5, .5, -2, 2, -6, 6, -15, 15}, SHIFT = {0, -1, 1};
    /** Blocks a body slides on for each block a tick it lands with: the ground takes .454 of its speed a tick. */
    private static final double SLIDE = 2.2;
    private static final double HARD = 40, SPEED = 1.2, TICK = .03;
    /** A pull that takes longer than this has the body rise again and sail on, which is no landing. */
    private static final double SWOOP = .3;
    private static final int PULL_TICKS = 18;
    private static final int LONGEST = 260;
    private static final double[] COARSE = {0, 8, 16, 25, 40, 55};
    private static final double WET = 150;

    /** The pitch to hold now. */
    double pitch() { return Double.isInfinite(flare) ? pull : slope; }

    /** The best way down to the place from here; null when every one ends in a wall, over unknown ground or in the air. */
    static Descent to(Glide g, LandingSites.Site site, Skyline sky) {
        Descent best = null;
        for (double slope : SLOPES) for (double flare : FLARES) best = better(best, g, site, sky, slope, flare, PULL);
        return best;
    }

    /** The same way down, trimmed for where the body is now; null when none near it ends on the ground there. */
    Descent trimmed(Glide g, LandingSites.Site site, Skyline sky) {
        Descent best = null;
        if (g.y - site.y() < flare) {
            for (double trim : TRIM) {
                best = better(best, g, site, sky, slope, Double.POSITIVE_INFINITY, Math.clamp(pull + trim, HIGHEST_PULL, LOWEST_PULL));
            }
            return best;
        }
        for (double shift : SHIFT) for (double trim : TRIM) {
            best = better(best, g, site, sky, Math.clamp(slope + trim, FLATTEST, STEEPEST), Math.clamp(flare + shift, 1, 14), pull);
        }
        return best;
    }

    private static Descent better(Descent best, Glide g, LandingSites.Site site, Skyline sky, double slope, double flare, double pull) {
        double yaw = Glide.yaw(site.x() + .5 - g.x, site.z() + .5 - g.z);
        var fall = new Fall(slope, flare, pull, site.y());
        var out = GlidePath.roll(g, yaw, fall, 0, LONGEST, sky);
        if (out.end() != GlidePath.End.DOWN || Math.abs(out.ground() - site.y()) > 2) return best;
        double off = Math.hypot(out.at().x + SLIDE * out.at().vx - site.x() - .5, out.at().z + SLIDE * out.at().vz - site.z() - .5)
                + SPEED * out.speed() + (out.soft() ? 0 : HARD) + SWOOP * Math.max(0, out.ticks() - fall.pulled - PULL_TICKS);
        double cost = off + TICK * out.ticks();
        return best != null && best.cost <= cost ? best : new Descent(slope, flare, pull, yaw, off, cost);
    }

    /** The place the body can be down on soonest, whichever way that is, water only where there is no ground; null when none is in reach. */
    static LandingSites.Site anywhere(Glide g, LandingSites sites, Skyline sky) {
        LandingSites.Site best = null;
        double least = Double.POSITIVE_INFINITY, ahead = Glide.yaw(g.vx, g.vz);
        double floor = sky.top((int) Math.floor(g.x), (int) Math.floor(g.z));
        for (int turn = 0; turn < 360; turn += 45) for (double slope : COARSE) {
            var out = GlidePath.roll(g, ahead + turn, new Fall(slope, 3, PULL, floor), 0, LONGEST, sky);
            if (out.end() != GlidePath.End.DOWN || !out.soft()) continue;
            int x = (int) Math.floor(out.at().x), z = (int) Math.floor(out.at().z);
            boolean ground = sites.lands(x, z);
            if (!ground && !sites.water(x, z)) continue;
            double cost = out.ticks() + 20 * out.speed() + (ground ? 0 : WET);
            if (cost < least) {
                least = cost;
                best = new LandingSites.Site(x, sky.top(x, z), z, 0);
            }
        }
        return best;
    }

    /** Holds the slope down to the flare, and the pull from there to the ground. */
    private static final class Fall implements GlidePath.Tilt {
        private final double slope, flare, pull, floor;
        /** The tick the pull began in; as good as never before it does. */
        private int pulled = Integer.MAX_VALUE / 2;

        Fall(double slope, double flare, double pull, double floor) {
            this.slope = slope;
            this.flare = flare;
            this.pull = pull;
            this.floor = floor;
        }

        @Override public double at(Glide g, int tick) {
            if (tick < pulled && g.y - floor < flare) pulled = tick;
            return tick >= pulled ? pull : slope;
        }
    }
}
