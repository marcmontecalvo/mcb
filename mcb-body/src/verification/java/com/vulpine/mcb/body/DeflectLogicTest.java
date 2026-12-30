package com.vulpine.mcb.body;

/** DeflectLogic: when a ghast's fireball is hit, and where the look sends it. */
public final class DeflectLogicTest {
    private static final double HALF = 1.5, REACH = 3;
    private static final double[] STILL = {0, 0, 0};

    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static double[] v(double x, double y, double z) { return new double[] {x, y, z}; }

    public static void main(String[] args) {
        var ghast = v(0, 10, 30);
        // out of reach, in reach, going away
        check(DeflectLogic.back(v(0, 2, 6), HALF, v(0, -.5, -1.6), REACH, ghast, STILL) == null, "not in reach yet");
        var look = DeflectLogic.back(v(0, 1.2, 3.8), HALF, v(0, -.5, -1.6), REACH, ghast, STILL);
        check(look != null, "in reach");
        check(Math.abs(look.y() / look.z() - 10 / 30.0) < 1e-9 && Math.abs(look.x()) < 1e-9, "straight at the ghast");
        check(Math.abs(look.yaw()) < 1e-3 && look.pitch() < 0, "yaw 0 is south, up is negative");
        check(DeflectLogic.back(v(0, 1, 2), HALF, v(0, .5, 1.6), REACH, ghast, STILL) == null, "one sent back already");
        // it leads a ghast on the move
        var led = DeflectLogic.back(v(0, 1.2, 3.8), HALF, v(0, -.5, -1.6), REACH, ghast, v(.1, 0, 0));
        check(led != null && led.x() > .05, "ahead of it");
        // one that comes from elsewhere than its ghast is by now goes back where it came from
        var aside = DeflectLogic.back(v(0, 0, 3), HALF, v(0, 0, -1.9), REACH, v(-30, 10, 0), STILL);
        check(aside != null && aside.z() > .99, "back along its way");
        check(DeflectLogic.back(v(0, 0, 3), HALF, v(0, 0, -1.9), REACH, null, STILL).z() > .99, "nobody's");
        // passing by: just hit it
        var by = DeflectLogic.back(v(2.5, 0, .5), .5, v(-.2, 0, -1.9), REACH, null, STILL);
        check(by != null && by.x() > .9, "hit where it is");
        // 1.045, 1.09... a tick, and never the whole world away
        check(DeflectLogic.flight(1) == 1 && DeflectLogic.flight(30) > 18 && DeflectLogic.flight(30) < 27, "flight of 30: " + DeflectLogic.flight(30));
        check(DeflectLogic.flight(1e6) == 60, "capped");
        // at its fastest it covers 1.9 blocks between two looks, and is never missed for that
        for (double start = 4; start < 8; start += .1) {
            boolean hit = false;
            for (double z = start; z > .3 && !hit; z -= 1.9) hit = DeflectLogic.back(v(0, 0, z), HALF, v(0, 0, -1.9), REACH, v(0, 0, 40), STILL) != null;
            check(hit, "caught from " + start);
        }
        System.out.println("DeflectLogicTest ok");
    }
}
