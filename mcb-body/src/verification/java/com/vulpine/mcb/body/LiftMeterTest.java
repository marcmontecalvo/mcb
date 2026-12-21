package com.vulpine.mcb.body;

/** One launch measured: the peak above the start, the cooldown after the throw, and when the sample is whole. */
public final class LiftMeterTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        // a jump-throw: leaves the ground, throws at the top (y 1.25), rises on to 7.4, falls, lands; cooldown 10 ticks
        var m = new LiftMeter();
        check(!m.started(), "not started before start()");
        try { m.observe(true, 64, false, false); check(false, "observe before start must fail"); }
        catch (IllegalStateException expected) { /* the meter is told when to begin */ }
        m.start(64);
        check(m.started(), "started");
        m.observe(false, 64.42, false, false);            // tick 1: off the ground
        m.observe(false, 65.25, true, true);              // tick 2: the throw, at the top of the jump
        check(m.thrown() && !m.done(), "thrown, not over");
        for (int i = 0; i < 12; i++) m.observe(false, 66 + i * 0.4, false, i < 9);  // cooldown over at tick 12
        m.observe(false, 71.4, false, false);
        check(!m.done(), "still in the air");
        m.observe(false, 70.0, false, false);
        m.observe(true, 64, false, false);                // landed
        check(m.done(), "thrown, cooled down, landed");
        var s = m.sample();
        check(Math.abs(s.peak() - 7.4) < 1e-9, "the peak is the highest feet above the start: " + s.peak());
        check(s.cooldownTicks() == 10, "the cooldown counts from the throw: " + s.cooldownTicks());
        check(s.airTicks() == 16, "air ticks from leaving to landing: " + s.airTicks());

        // a stand-throw: the throw is on the ground, the lift comes after; the cooldown can outlast the flight
        m = new LiftMeter();
        m.start(70);
        m.observe(true, 70, true, true);                  // throw from the ground
        m.observe(false, 71, false, true);
        m.observe(false, 75.9, false, true);
        m.observe(true, 70, false, true);                 // landed before the cooldown is over
        check(!m.done(), "a landing before the cooldown ends is not yet a sample");
        for (int i = 0; i < 7; i++) m.observe(true, 70, false, true);
        m.observe(true, 70, false, false);
        check(m.done(), "done once the cooldown ends");
        check(Math.abs(m.sample().peak() - 5.9) < 1e-9, "stand peak " + m.sample().peak());
        check(m.sample().cooldownTicks() == 11, "cooldown " + m.sample().cooldownTicks());

        // standing on the ground after the throw (before the burst lifts) is not a landing
        m = new LiftMeter();
        m.start(0);
        m.observe(true, 0, true, true);
        m.observe(true, 0, false, true);
        for (int i = 0; i < 12; i++) m.observe(true, 0, false, false);
        check(!m.done(), "never left the ground: not a launch");

        try { m.sample(); check(false, "sample before done must fail"); }
        catch (IllegalStateException expected) { /* only a whole sample is read */ }
    }
}
