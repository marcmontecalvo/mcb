package com.vulpine.mcb.body;

/** The Riptide launch from water: what the body does each tick, and why it gives up. */
public final class RiptideLogicTest {
    private static final RiptideLogic.View WET = v(true, true, false, false, 0);

    public static void main(String[] args) {
        // refusals before anything starts
        check("no_trident".equals(RiptideLogic.refuse(false, 3, true)), "no trident");
        check("no_riptide".equals(RiptideLogic.refuse(true, 0, true)), "a trident without Riptide");
        check("not_wet".equals(RiptideLogic.refuse(true, 3, false)), "dry land");
        check(RiptideLogic.refuse(true, 1, true) == null, "ready");

        // hold the trident, charge, release at the least charge, then watch the spin
        var go = new RiptideLogic.Launch();
        var step = go.next(v(true, false, false, false, 0));
        check(step.select() && !step.use(), "first: pick the trident up");
        step = go.next(WET);
        check(step.use() && !step.release() && step.pitch() == RiptideLogic.PITCH_UP, "then: charge looking straight up");
        for (int i = 1; i < RiptideLogic.CHARGE; i++) check(!go.next(WET).release(), "still charging at " + i);
        check(go.next(WET).release(), "released once charged");
        check(go.phase() == RiptideLogic.Phase.SPIN, "now waiting for the spin");

        // the spin starts: rise, then hold the mace and hand over
        step = go.next(v(false, false, false, true, 0.9));
        check(!step.mace() && go.phase() == RiptideLogic.Phase.SPIN, "spinning: nothing to do yet");
        step = go.next(v(false, false, false, false, 0.3));
        check(step.mace() && go.phase() == RiptideLogic.Phase.RISE, "spin over: mace out");
        step = go.next(v(false, false, false, false, -0.2));
        check(go.phase() == RiptideLogic.Phase.DONE, "past the peak, handed to the smash: " + go.phase());

        // never launched: the release did nothing
        var dud = new RiptideLogic.Launch();
        for (int i = 0; i < RiptideLogic.CHARGE + 2; i++) dud.next(WET);
        for (int i = 0; i < RiptideLogic.SPIN_WAIT + 1; i++) dud.next(v(false, false, false, false, 0));
        check(dud.phase() == RiptideLogic.Phase.GIVEN_UP && "no_launch".equals(dud.why()), "no spin: " + dud.why());

        // dried off while charging
        var dry = new RiptideLogic.Launch();
        dry.next(WET);
        dry.next(v(false, true, false, false, 0));
        check(dry.phase() == RiptideLogic.Phase.GIVEN_UP && "not_wet".equals(dry.why()), "left the water: " + dry.why());

        // too slow overall
        var slow = new RiptideLogic.Launch();
        for (int i = 0; i < RiptideLogic.CHARGE + 1; i++) slow.next(WET);
        for (int i = 0; i < RiptideLogic.TIMEOUT + 2; i++) slow.next(v(false, false, false, true, 0.5));
        check(slow.phase() == RiptideLogic.Phase.GIVEN_UP && "launch_late".equals(slow.why()), "never ends: " + slow.why());

        System.out.println("RiptideLogicTest ok");
    }

    private static RiptideLogic.View v(boolean wet, boolean holding, boolean using, boolean spinning, double vy) {
        return new RiptideLogic.View(wet, holding, using, spinning, vy);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
