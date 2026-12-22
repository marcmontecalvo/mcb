package com.vulpine.mcb.body;

/** Checks of PearlThrow, the pure decision and aim of an escape's pearl. */
public final class PearlThrowTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static boolean near(double a, double b) { return Math.abs(a - b) < 1e-6; }

    public static void main(String[] args) {
        // a foe to the east (+x), the body at the origin: the throw looks west, and up at the farthest pitch
        var shot = PearlThrow.aim(0, 0, 4, 0);
        check(shot != null, "a foe at 4 blocks is thrown away from");
        check(near(Math.abs(shot.yaw()), 90) && shot.yaw() > 0, "west is yaw +90 (Minecraft: +x is -90)");
        check(shot.pitch() < 0 && shot.pitch() > -85, "looks up, not straight up: " + shot.pitch());

        // a foe to the south (+z): the throw looks north, yaw 180
        var north = PearlThrow.aim(0, 0, 0, 4);
        check(near(Math.abs(north.yaw()), 180), "north is yaw 180: " + north.yaw());

        // no foe at the body's own feet: nothing to turn away from
        check(PearlThrow.aim(0, 0, 0, 0) == null, "no direction");

        // too far to be worth it yet, then in range
        check(!PearlThrow.due(PearlThrow.TRIGGER + 1, 1, false), "foe still far");
        check(PearlThrow.due(PearlThrow.TRIGGER - 1, 1, false), "foe close");
        check(!PearlThrow.due(1, 0, false), "no pearl carried");
        check(!PearlThrow.due(1, 1, true), "pearl on cooldown");
        System.out.println("PearlThrowTest ok");
    }
}
