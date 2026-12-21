package com.vulpine.mcb.body;

/** The ground's grip: the thrust and drag of a body on it, and how far and how long a braking one still slides. */
public final class GroundTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }
    private static void near(double want, double got, double by, String label) { check(Math.abs(want - got) <= by, label + ": " + got + ", not " + want); }

    public static void main(String[] args) {
        var ice = new Ground(.98);
        near(CritForecast.GROUND_DRAG, Ground.ORDINARY.drag(), 1e-9, "ordinary ground keeps .546 a tick");
        near(.8918, ice.drag(), 1e-9, "ice keeps .892");
        near(.1, Ground.ORDINARY.thrust(.1), 1e-9, "the walk's own thrust on ordinary ground");
        near(.1, new Ground(.4).thrust(.1), 1e-9, "and on a rougher one");
        near(.02295, ice.thrust(.1), 1e-5, "less than a quarter of it on ice");

        // the full sprint is about the same on both; it only takes longer to reach on ice
        near(CritForecast.RUN, steady(Ground.ORDINARY), 1e-6, "sprint on ordinary ground");
        near(.270, steady(ice), .001, "sprint on ice");

        // a standing body needs no key and goes nowhere
        for (var ground : new Ground[] {Ground.ORDINARY, ice}) {
            var still = ground.stop(0);
            check(still.ticks() == 0 && still.distance() == 0, "already standing");
            check(ground.brake(0) == 0 && ground.brake(.005) == 0, "a crawl is left to the drag: a key would send it back");
            check(ground.brake(.25) == -1 && ground.brake(-.25) == 1, "press against the slide, whichever way it goes");
        }

        // braking: a run-out over ordinary ground is a tick or two, over ice six or so; let go it would be twenty
        double run = CritForecast.RUN * CritForecast.GROUND_DRAG;
        check(Ground.ORDINARY.stop(run).ticks() <= 2, "a run stops at once on ordinary ground: " + Ground.ORDINARY.stop(run));
        var stop = ice.stop(.24);
        check(stop.ticks() >= 5 && stop.ticks() <= 8, "a run on ice: " + stop);
        check(stop.distance() > .6 && stop.distance() < 1.2, "and a block or so: " + stop);
        check(coast(ice, .24) > 2 * stop.ticks(), "less than half the time of letting it slide: " + coast(ice, .24));
        near(-stop.distance(), ice.stop(-.24).distance(), 1e-9, "either way");
        check(ice.stop(-.24).ticks() == stop.ticks(), "as long either way");

        // the forecast is the keys flown: each tick thrust, move, drag, and it stands at the end on every ground there is
        for (double friction : new double[] {.6, .8, .98, .989})
            for (double v = -.5; v <= .5; v += .01) {
                var ground = new Ground(friction);
                var told = ground.stop(v);
                double at = 0, speed = v;
                for (int t = 0; t < told.ticks(); t++) {
                    speed += ground.brake(speed) * ground.thrust(CritForecast.WALK) * CritForecast.INPUT;
                    at += speed;
                    speed *= ground.drag();
                }
                check(Math.abs(speed) <= WindLogic.STILL, "stands on " + friction + " from " + v + ": " + speed);
                check(at * Math.signum(v) >= -.05, "never thrown back past where it was: " + at + " from " + v);
                check(told.distance() * Math.signum(v) >= -.12, "nor does it crawl back far: " + told + " from " + v);
                near(at + speed / (1 - ground.drag()), told.distance(), 1e-9, "the last crawl counts too");
            }
        System.out.println("GroundTest ok");
    }

    private static double steady(Ground ground) {
        double v = 0, moved = 0;
        for (int t = 0; t < 300; t++) { moved = v + ground.thrust(CritForecast.SPRINT) * CritForecast.INPUT; v = moved * ground.drag(); }
        return moved;
    }

    private static int coast(Ground ground, double v) {
        int t = 0;
        for (; v > WindLogic.STILL; t++) v *= ground.drag();
        return t;
    }
}
