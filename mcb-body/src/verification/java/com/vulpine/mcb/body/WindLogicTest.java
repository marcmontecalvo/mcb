package com.vulpine.mcb.body;

import com.vulpine.mcb.body.WindLogic.Step;
import com.vulpine.mcb.body.WindLogic.View;
import com.vulpine.mcb.core.combat.WindLift.Method;

/** The wind-charge launch: look straight down, jump, throw at the top of the jump, never before the item's cooldown ends. */
public final class WindLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static View jump(boolean ground, double vy, boolean holding, boolean cooling) {
        return new View(Method.JUMP, ground, vy, holding, cooling);
    }

    public static void main(String[] args) {
        check(WindLogic.PITCH_DOWN == 90f, "the charge is thrown straight down");

        // not holding the charge: take it first, nothing else
        Step s = WindLogic.decide(jump(true, 0, false, false));
        check(s.selectCharge() && !s.jump() && !s.throwNow(), "select the charge first " + s);
        s = WindLogic.decide(jump(false, 0.3, false, false));
        check(s.selectCharge() && !s.jump() && !s.throwNow(), "in the air too " + s);

        // on the ground, charge in hand, cooldown over: the jump input is what lifts the body
        s = WindLogic.decide(jump(true, 0, true, false));
        check(s.jump() && !s.throwNow() && !s.selectCharge(), "aim down with a jump gives the lift input " + s);
        // on the ground with the cooldown still running: wait, no jump
        s = WindLogic.decide(jump(true, 0, true, true));
        check(!s.jump() && !s.throwNow(), "wait out the cooldown on the ground " + s);

        // rising: keep going, no throw before the top
        s = WindLogic.decide(jump(false, 0.42, true, false));
        check(!s.jump() && !s.throwNow(), "rising: not yet " + s);
        s = WindLogic.decide(jump(false, WindLogic.APEX_VY + 0.01, true, false));
        check(!s.throwNow(), "just under the top: not yet " + s);
        // at the top: throw
        s = WindLogic.decide(jump(false, WindLogic.APEX_VY, true, false));
        check(s.throwNow() && !s.jump(), "at the top of the jump: throw " + s);
        s = WindLogic.decide(jump(false, -0.2, true, false));
        check(s.throwNow(), "already turning: throw " + s);
        // at the top with the item cooling down: no throw
        s = WindLogic.decide(jump(false, 0, true, true));
        check(!s.throwNow(), "never throw on cooldown " + s);

        // a sprint jump launches the same way (the run-up is the caller's)
        s = WindLogic.decide(new View(Method.SPRINT_JUMP, true, 0, true, false));
        check(s.jump() && !s.throwNow(), "a sprint jump jumps first " + s);
        s = WindLogic.decide(new View(Method.SPRINT_JUMP, false, -0.1, true, false));
        check(s.throwNow(), "and throws at the top " + s);

        // from a stand the charge goes off the ground with no jump, and never again in the air
        s = WindLogic.decide(new View(Method.STAND, true, 0, true, false));
        check(s.throwNow() && !s.jump(), "a stand throws from the ground " + s);
        s = WindLogic.decide(new View(Method.STAND, true, 0, true, true));
        check(!s.throwNow() && !s.jump(), "a stand waits out the cooldown " + s);
        s = WindLogic.decide(new View(Method.STAND, false, 0.5, true, false));
        check(!s.throwNow() && !s.jump(), "a stand in the air does nothing " + s);

        check(WindLogic.LAUNCH_WAIT > 20, "the launch cap leaves room for a cooldown");
    }
}
