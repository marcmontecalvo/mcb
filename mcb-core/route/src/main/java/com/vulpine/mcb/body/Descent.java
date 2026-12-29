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
 * @param afloat with the nose up a body all but stops, and sinks at .17 to .43 blocks a tick while it creeps ahead at .35:
 *     slow, but it comes down softly on any spot that a fast body cannot reach over the ground before it
 */
record Descent(double slope, double flare, double pull, double yaw, double off, double cost, boolean afloat) {
    private static final double[] SLOPES = {4, 8, 12, 16, 20, 25, 30, 35, 40, 45, 50, 55, 60};
    private static final double[] FLARES = {1.5, 3, 5, 8, 13, 20};
    /** A hard pull stops a slow body soonest; out of a dive a soft one levels it off, where a hard one throws it up again. */
    private static final double[] PULLS = {-35, -18, -4};
    private static final double[] FLOAT_SLOPES = {-40, -50, -60, -70, 0, 20, 40, 55}, FLOAT_FLARES = {6, 14, 24}, FLOAT_PULLS = {-38, -47, -55};
    private static final int FLOAT_LONGEST = 420;
    private static final double PULL = -35, FLATTEST = -8, STEEPEST = 75, HIGHEST = -80, HIGHEST_PULL = -56, LOWEST_PULL = 20;
    /** How the way down is trimmed in a tick, in degrees and blocks. */
    private static final double[] TRIM = {0, -.5, .5, -2, 2, -6, 6, -15, 15}, SHIFT = {0, -1, 1};
    /** Blocks a body slides on for each block a tick it lands with: the ground takes .454 of its speed a tick. */
    private static final double SLIDE = 2.2;
    /** Speed that hurts nobody against a wall, and how many ticks' way a body drifts in water before it is as slow. */
    private static final double BUMP = .35, DRIFT = 5;
    private static final double HARD = 40, SPEED = 1.2, STUMBLE = 12, SLOW = .4, STEP = 1.5, SKIM = 2.5, TICK = .03;
    /** A pull that takes longer than this has the body rise again and sail on, which is no landing. */
    private static final double SWOOP = .3;
    private static final int PULL_TICKS = 18, LONGEST_PULL = 45, TRIMS = 4;
    /** A way down that ends this near is as good as any, and one farther off than this is not worth trimming. */
    private static final double NEAR = 1.5, WORTH = 30;
    private static final int LONGEST = 260;
    private static final double[] COARSE = {-47, 0, 8, 16, 25, 40, 55};
    /** Ticks a body flies on for each block of walking or swimming that a better place saves it. */
    private static final double SOONER = 6;

    /** The pitch to hold now. */
    double pitch() { return Double.isInfinite(flare) ? pull : slope; }

    /** The best way down to the place from here; null when every one ends in a wall, over unknown ground or in the air. */
    static Descent to(Glide g, LandingSites.Site site, Skyline sky) {
        return search(g, site, sky, SLOPES, FLARES, PULLS, false);
    }

    /** The best way to float down to it. */
    static Descent afloat(Glide g, LandingSites.Site site, Skyline sky) {
        return search(g, site, sky, FLOAT_SLOPES, FLOAT_FLARES, FLOAT_PULLS, true);
    }

    /** The best of them all. Down to its pull ups a slope is the same way, so it is flown once and only they are tried apart. */
    private static Descent search(Glide g, LandingSites.Site site, Skyline sky, double[] slopes, double[] flares, double[] pulls, boolean afloat) {
        double yaw = Glide.yaw(site.x() + .5 - g.x, site.z() + .5 - g.z);
        int longest = afloat ? FLOAT_LONGEST : LONGEST;
        Descent best = null;
        for (double slope : slopes) {
            var down = new Slope(slope, flares, site.y());
            GlidePath.roll(g, yaw, down, 0, longest, sky);
            for (int i = 0; i < flares.length; i++) for (double pull : pulls) {
                if (down.fall[i] == null) continue; // it met something above that height
                var fall = new Fall(down.fall[i], pull);
                var out = GlidePath.roll(down.there[i], yaw, fall, 0, afloat ? longest - down.ticks[i] : LONGEST_PULL, sky);
                best = better(best, out, fall, down.ticks[i], site, sky, slope, flares[i], yaw, afloat);
            }
        }
        // From high up a step from one slope to the next moves the landing by many blocks: the trim goes in between.
        for (int i = 0; i < TRIMS && best != null && best.off > NEAR && best.off < WORTH; i++) {
            Descent finer = best.trimmed(g, site, sky);
            if (finer == null || finer.cost > best.cost - .1) break;
            best = finer;
        }
        return best;
    }

    /** The same way down, trimmed for where the body is now; null when none near it ends on the ground there. */
    Descent trimmed(Glide g, LandingSites.Site site, Skyline sky) {
        Descent best = null;
        if (g.y - site.y() < flare) {
            for (double trim : TRIM) {
                best = better(best, g, site, sky, slope, Double.POSITIVE_INFINITY, Math.clamp(pull + trim, HIGHEST_PULL, LOWEST_PULL), afloat);
            }
            return best;
        }
        for (double shift : SHIFT) for (double trim : TRIM) {
            best = better(best, g, site, sky, Math.clamp(slope + trim, afloat ? HIGHEST : FLATTEST, STEEPEST), Math.clamp(flare + shift, 1, 24), pull, afloat);
        }
        return best;
    }

    private static Descent better(Descent best, Glide g, LandingSites.Site site, Skyline sky, double slope, double flare, double pull, boolean afloat) {
        double yaw = Glide.yaw(site.x() + .5 - g.x, site.z() + .5 - g.z);
        var fall = new Fall(slope, flare, pull, site.y());
        var out = GlidePath.roll(g, yaw, fall, 0, afloat ? FLOAT_LONGEST : LONGEST, sky);
        return better(best, out, fall, 0, site, sky, slope, flare, yaw, afloat);
    }

    /** The better of the two: {@code out} is how the way down ended whose last part {@code fall} flew, {@code before} ticks into it. */
    private static Descent better(Descent best, GlidePath.Outcome out, Fall fall, int before, LandingSites.Site site, Skyline sky, double slope, double flare, double yaw, boolean afloat) {
        if (out.end() != GlidePath.End.DOWN || Math.abs(out.ground() - site.y()) > 2) return best;
        double off = Math.hypot(out.at().x + SLIDE * out.at().vx - site.x() - .5, out.at().z + SLIDE * out.at().vz - site.z() - .5)
                + SPEED * out.speed() + (site.steps() ? STUMBLE * Math.max(0, out.speed() - SLOW) : 0) + STEP * Math.abs(out.ground() - site.y()) + (out.soft() && fall.turned > SKIM ? 0 : HARD) + (beached(out, sky) ? HARD : 0) + (afloat ? 0 : SWOOP * Math.max(0, out.ticks() - fall.pulled - PULL_TICKS));
        double cost = off + TICK * (before + out.ticks());
        return best != null && best.cost <= cost ? best : new Descent(slope, flare, fall.pull, yaw, off, cost, afloat);
    }

    /** It comes down on water so fast that it drifts on through it into the shore. */
    private static boolean beached(GlidePath.Outcome out, Skyline sky) {
        if (out.speed() < BUMP || !sky.fluid((int) Math.floor(out.at().x), (int) Math.floor(out.at().z))) return false;
        for (double t = .5; t <= DRIFT; t += .5) {
            int x = (int) Math.floor(out.at().x + t * out.at().vx), z = (int) Math.floor(out.at().z + t * out.at().vz);
            if (sky.top(x, z) >= out.ground() && !sky.fluid(x, z)) return true;
        }
        return false;
    }

    /** The place the body can be down on soonest, whichever way that is, water only where there is no ground; null when none is in reach. */
    static LandingSites.Site anywhere(Glide g, LandingSites sites, Skyline sky) {
        LandingSites.Site best = null;
        double least = Double.POSITIVE_INFINITY, ahead = Glide.yaw(g.vx, g.vz);
        double floor = sky.top((int) Math.floor(g.x), (int) Math.floor(g.z));
        for (int turn = 0; turn < 360; turn += 45) for (double slope : COARSE) {
            var out = GlidePath.roll(g, ahead + turn, new Fall(slope, 3, slope < 0 ? slope : PULL, floor), 0, FLOAT_LONGEST, sky);
            if (out.end() != GlidePath.End.DOWN || !out.soft()) continue;
            int x = (int) Math.floor(out.at().x), z = (int) Math.floor(out.at().z);
            double rough = sites.rough(x, z);
            if (Double.isNaN(rough) || beached(out, sky)) continue;
            double cost = out.ticks() + 20 * out.speed() + SOONER * rough;
            if (cost < least) {
                least = cost;
                best = new LandingSites.Site(x, sky.top(x, z), z, 0, false);
            }
        }
        return best;
    }

    /** Holds the slope down to the flare, and the pull from there to the ground. */
    private static final class Fall implements GlidePath.Tilt {
        private final double slope, flare, pull, floor;
        /** The tick the pull began in; as good as never before it does. */
        private int pulled = Integer.MAX_VALUE / 2;
        /** How high over the landing the body was when it rose again after a dive. */
        private double turned = Double.POSITIVE_INFINITY;

        private boolean sinking;

        Fall(double slope, double flare, double pull, double floor) {
            this.slope = slope;
            this.flare = flare;
            this.pull = pull;
            this.floor = floor;
        }

        /** The rest of a way down from where it is pulled up. */
        Fall(Fall down, double pull) {
            this(down.slope, Double.POSITIVE_INFINITY, pull, down.floor);
            turned = down.turned;
            sinking = down.sinking;
        }

        @Override public double at(Glide g, int tick) {
            if (tick < pulled && g.y - floor < flare) pulled = tick;
            if (g.vy > 0 && Double.isInfinite(turned) && sinking) turned = g.y - floor;
            sinking = g.vy < 0;
            return tick >= pulled ? pull : slope;
        }
    }

    /** Holds a slope all the way, and keeps where the body was at each height it could be pulled up at. */
    private static final class Slope implements GlidePath.Tilt {
        private final double[] flares;
        private final double floor;
        private final Fall down;
        final Glide[] there;
        final Fall[] fall;
        final int[] ticks;

        Slope(double slope, double[] flares, double floor) {
            this.flares = flares;
            this.floor = floor;
            down = new Fall(slope, Double.NEGATIVE_INFINITY, slope, floor);
            there = new Glide[flares.length];
            fall = new Fall[flares.length];
            ticks = new int[flares.length];
        }

        @Override public double at(Glide g, int tick) {
            for (int i = 0; i < flares.length; i++) {
                if (fall[i] != null || g.y - floor >= flares[i]) continue;
                there[i] = new Glide(g.x, g.y, g.z, g.vx, g.vy, g.vz);
                fall[i] = new Fall(down, 0);
                ticks[i] = tick - 1;
            }
            return down.at(g, tick);
        }
    }
}
