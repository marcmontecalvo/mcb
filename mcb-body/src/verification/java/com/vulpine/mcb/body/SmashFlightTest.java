package com.vulpine.mcb.body;

import java.util.Map;

/** One launch's row in a fight's smash log: when it threw, how high it rose, the fall at the blow, what it cost. */
public final class SmashFlightTest {
    public static void main(String[] args) {
        // a launch that struck: thrown on its 3rd tick, 12 blocks up, the blow 11 blocks down
        var flight = new SmashFlight(40, WindLift.Method.JUMP, 2.96, 64, 20);
        flight.seen(42, 64, 2.9, 0, 20);
        flight.threw(42);
        flight.seen(50, 71.5, 2.1, 7.5, 17.04);
        flight.seen(58, 76.04, 1.2, 12.04, 17.04);
        flight.seen(75, 65.1, 0.44, 2.1, 18);
        flight.struck(10.94, 27.4);
        check(flight.row().toString().equals("{tick=40, lift=jump, gap=3.0, threw=2, rise=12.0, fall=10.9, "
                + "dealt=27.4, hurt=3.0, ticks=35, end_gap=0.4, end_up=2.1}"), "a struck launch: " + flight.row());

        // one that never threw nor struck says so by leaving both out, and healing is no damage
        var dud = new SmashFlight(10, WindLift.Method.STAND, 1, 64, 10);
        dud.seen(12, 64, 2.04, -1, 11);
        check(dud.row().equals(Map.of("tick", 10, "lift", "stand", "gap", 1.0, "rise", 0.0, "hurt", 0.0, "ticks", 2,
                "end_gap", 2.0, "end_up", -1.0)), "a launch that never went: " + dud.row());

        // a smash given up before any launch: why, when and how far off the target stood
        check(SmashFlight.refused(18, "pressed", 3.86).equals(Map.of("tick", 18, "gave_up", "pressed", "gap", 3.9)), "one never begun");
        System.out.println("SmashFlightTest ok");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
