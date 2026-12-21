package com.vulpine.mcb.body;

import com.vulpine.mcb.body.SmashLogic.Act;
import com.vulpine.mcb.body.SmashLogic.Move;
import com.vulpine.mcb.body.SmashLogic.View;
import com.vulpine.mcb.body.SmashLogic.Wield;

/**
 * The mace blow on the way down from a wind-charge launch: a fall that counts (> 1.5 blocks), a swing taken on the last
 * airborne tick for the most fall, no wait for the mace's charge (the bonus is not scaled by it), and the melee weapon
 * back once the body stands (COMBAT_ABILITIES_2026-12-18 section 3.2).
 */
public final class SmashLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    static final double ZOMBIE_HALF = 0.3, ZOMBIE_HIGH = 1.95, REACH = 3.0;

    private static View air(double feet, double fall, double vy, double gap) {
        return new View(false, feet, fall, vy, gap, ZOMBIE_HALF, 0, 0, 0, 0, true, 0.15, ZOMBIE_HIGH, REACH);
    }

    /** One tick of the body's physics as the game runs it, driven by the act, so the test checks the timing end to end. */
    private static final class Body {
        double at, v = 0, feet, vy, fall;
        boolean ground;
        int tick, struck = -1;
        double struckFall, struckGap;

        Body(double feet) { this.feet = feet; }

        View view(double gap, double lateral, double lateralV) {
            return new View(ground, feet, fall, vy, gap - at, ZOMBIE_HALF, lateral, lateralV, 0, 0, true, v, ZOMBIE_HIGH, REACH);
        }

        void apply(Act a, double gap) {
            tick++;
            if (a.strike() && struck < 0) { struck = tick; struckFall = fall; struckGap = gap - at; }
            if (a.move() == Move.DRIFT) v += CritForecast.AIR_WALK * CritForecast.INPUT;
            at += v;
            v *= CritForecast.AIR_DRAG;
            vy = (vy - CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
            feet += vy;
            fall += -vy;
            if (feet <= 0) { feet = 0; ground = true; }
        }
    }

    /** Runs the whole fall from `height` at a zombie `gap` blocks off, moving `lateralV` a tick sideways. */
    private static Body run(double height, double gap, double lateral, double lateralV, int ticks) {
        Body b = new Body(height);
        for (int i = 0; i < ticks; i++) {
            double side = lateral + lateralV * b.tick;
            Act a = SmashLogic.decide(b.view(gap, side, lateralV));
            b.apply(a, gap);
            if (b.ground) break;
        }
        return b;
    }

    public static void main(String[] args) {
        // --- the smash's own condition and the physics it reuses
        check(SmashLogic.MIN_FALL == 1.5, "canSmashAttack: fallDistance > 1.5");
        check(SmashLogic.fallTicks(4) == 10, "four blocks take ten ticks");

        // --- in the air: no swing before the fall passes 1.5 (the eye is in reach from the start of a 4-block fall)
        Act a = SmashLogic.decide(air(3.0, 1.0, -0.4, 0.5));
        check(!a.strike() && a.wield() == Wield.MACE, "fallen 1.0: too early " + a);
        a = SmashLogic.decide(air(2.0, 1.5, -0.5, 0.5));
        check(!a.strike(), "fallen 1.5 exactly is not past 1.5 " + a);
        // a swing is held while the next tick is still in reach and still airborne (more fall, more damage)
        a = SmashLogic.decide(air(1.0, 3.0, -0.7, 0.5));
        check(!a.strike(), "in reach with a tick to spare: wait for the last tick " + a);
        // the last airborne tick: the next one lands, the fall resets, swing now (no charge wait: the mace is not at strength yet)
        a = SmashLogic.decide(air(0.236, 3.764, -0.764, 0.5));
        check(a.strike() && a.wield() == Wield.MACE, "the tick before the landing: swing " + a);
        // out of reach: no swing however far it has fallen
        a = SmashLogic.decide(air(0.236, 3.764, -0.764, 5.0));
        check(!a.strike(), "fallen 3.8 but 5 blocks off: no swing " + a);
        // still approaching: forward input; on top of it: none
        a = SmashLogic.decide(air(2.5, 1.5, -0.5, 2.4));
        check(a.move() == Move.DRIFT, "2.4 off: drift in " + a);
        a = SmashLogic.decide(air(2.5, 1.5, -0.5, 0.4));
        check(a.move() == Move.BRAKE, "right over it: no input " + a);

        // --- landed: the mace has done its work, back to the sword
        a = SmashLogic.decide(new View(true, 0, 0, 0, 0.6, ZOMBIE_HALF, 0, 0, 0, 0, true, 0, ZOMBIE_HIGH, REACH));
        check(a.wield() == Wield.MELEE && !a.strike() && a.move() == Move.BRAKE, "on the ground again: melee " + a);

        // --- end to end: the fall from a launch's peak lands in the zombie's box and swings with the fall's full weight
        for (double gap : new double[] {0.2, 0.6, 1.2, 2.0}) {
            Body b = run(7, gap, 0, 0, 80);
            check(b.struck > 0, "the fall onto a zombie " + gap + " off struck");
            check(b.struckFall > SmashLogic.MIN_FALL, "the fall at the swing passed 1.5: " + b.struckFall);
            check(b.struckFall > 5.5, "the swing waited for the fall (" + b.struckFall + ") at " + gap);
            double sep = Math.max(0, b.struckGap - ZOMBIE_HALF);
            check(sep < REACH, "the zombie was in reach at the swing: " + sep);
            check(b.tick < 40, "the whole fall took " + b.tick + " ticks");
        }
        // a lower peak: a shorter fall, a swing all the same
        Body low = run(3, 0.5, 0, 0, 80);
        check(low.struck > 0 && low.struckFall > 2, "a 3-block fall swings after " + low.struckFall + " blocks of fall");
        // a fall of 1.5 or less never swings
        Body shallow = run(1.4, 0.2, 0, 0, 80);
        check(shallow.struck < 0, "a drop of 1.4 blocks is no smash");
        // a zombie running off sideways is out of reach, so there is no swing at the landing
        Body gone = run(7, 1.6, 0, 0.5, 80);
        check(gone.struck < 0, "a zombie running away is not struck");
    }
}
