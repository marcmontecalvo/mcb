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
    /** The flat gap a zombie hits within along a block axis, and on the diagonal. */
    static final double ZOMBIE_REACH = CritForecast.mobReach(ZOMBIE_HALF, 1, 0), DIAGONAL = CritForecast.mobReach(ZOMBIE_HALF, Math.sqrt(.5), Math.sqrt(.5));

    private static View air(double feet, double fall, double vy, double gap) {
        return new View(false, feet, feet, fall, vy, gap, ZOMBIE_HALF, 0, 0, 0, 0, true, 0.15, ZOMBIE_HIGH, REACH, 0);
    }

    /** One tick of the body's physics as the game runs it, driven by the act, so the test checks the timing end to end. */
    private static final class Body {
        double at, v = 0, feet, vy, fall;
        /** How far the target stands above the ground the body comes down on. */
        final double step;
        boolean ground;
        int tick, struck = -1;
        double struckFall, struckGap;
        /** The flat gap the target hits within (0: it does not swing), and whether it could hit before the blow. */
        double mobReach;
        boolean exposed;
        /** How fast a Wind Burst mace throws the body up off each blow (0: it has none), and the fall each blow counted. */
        double burst;
        final java.util.List<Double> falls = new java.util.ArrayList<>();

        Body(double feet, double step) { this.feet = feet; this.step = step; }

        View view(double gap, double lateral, double lateralV) {
            return new View(ground, feet - step, feet, fall, vy, gap - at, ZOMBIE_HALF, lateral, lateralV, 0, 0, true, v, ZOMBIE_HIGH, REACH, mobReach);
        }

        void apply(Act a, double gap) {
            tick++;
            if (a.strike() && struck < 0) { struck = tick; struckFall = fall; struckGap = gap - at; }
            if (a.strike()) falls.add(fall);
            if (a.strike() && burst > 0) { vy = burst; fall = 0; }
            if (a.move() == Move.DRIFT) v += CritForecast.AIR_WALK * CritForecast.INPUT;
            at += v;
            v *= CritForecast.AIR_DRAG;
            feet += vy;  // LivingEntity.travel moves first, then takes gravity and drag
            fall += Math.max(0, -vy);  // Entity.checkFallDamage counts the way down only
            vy = (vy - CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
            if (feet <= 0) { feet = 0; ground = true; }
            if (struck < 0 && feet - step < ZOMBIE_HIGH && Math.abs(gap - at) <= mobReach) exposed = true;
        }
    }

    /** Runs the whole fall from `height` at a zombie `gap` blocks off, moving `lateralV` a tick sideways. */
    private static Body run(double height, double gap, double lateral, double lateralV, int ticks) {
        return run(height, gap, lateral, lateralV, ticks, 0);
    }

    /** As above, the zombie standing {@code step} above the ground the body comes down on. */
    private static Body run(double height, double gap, double lateral, double lateralV, int ticks, double step) {
        Body b = new Body(height, step);
        for (int i = 0; i < ticks; i++) {
            double side = lateral + lateralV * b.tick;
            Act a = SmashLogic.decide(b.view(gap, side, lateralV));
            b.apply(a, gap);
            if (b.ground) break;
        }
        return b;
    }

    /** Its own blow has just made the target immune: a body that is down before that ends has no second blow to strike. */
    private static void spent() {
        var low = air(2.4, 2.0, -0.4, 1.2);
        check(SmashLogic.decide(low, 0).wield() == Wield.MACE, "with no blow struck the mace stays out");
        var act = SmashLogic.decide(low, 9);
        check(act.wield() == Wield.MELEE && !act.strike() && act.move() == Move.BRAKE, "down before the target can be hurt again: the sword, and away");
        var bounced = air(2.4, 0, 1.2, 1.2);
        check(SmashLogic.decide(bounced, 9).wield() == Wield.MACE, "a Wind Burst bounce outlasts it: the mace stays out");
        check(SmashLogic.decide(air(6, 0, -0.1, 1.2), 9).wield() == Wield.MACE, "a drop deeper than the look down is not a landing");
        check(SmashLogic.immune(true, 1) == 9 && SmashLogic.immune(true, 12) == 0 && SmashLogic.immune(false, 1) == 0, "ten ticks from our own blow, and none without one");
        int swings = 0;
        for (double feet = 3; feet > 0; feet -= 0.1) if (SmashLogic.decide(air(feet, 2.0, -0.4, 1.2), 9).strike()) swings++;
        check(swings == 0, "no swing at a target that cannot be hurt");
    }

    public static void main(String[] args) {
        spent();
        // the misses of 20261230T003800685877Z: 2.2 over the ground at 1.94 a tick, the vindicator 1.3 off, is a tick before the blow
        check(!SmashLogic.decide(air(2.2, 36, -1.94, 1.3)).strike(), "not yet");
        check(SmashLogic.coming(air(2.2, 36, -1.94, 1.3)), "but on the next tick");
        check(SmashLogic.decide(air(.26, 38, -1.98, 1.3)).strike(), "the last one in the air");
        check(!SmashLogic.coming(air(.26, 38, -1.98, 1.3)), "the next one lands");
        check(!SmashLogic.coming(air(2.2, 36, -1.94, 5)), "out of reach: a miss");
        check(!SmashLogic.coming(air(12, 26, -1.7, 1.3)), "still far above it");
        // --- the smash's own condition and the physics it reuses
        // A pool breaks the fall where the water starts, not at the floor under it.
        check(SmashLogic.clearance(4, d -> false) == 4, "dry drop: the floor");
        check(Math.abs(SmashLogic.clearance(4, d -> d >= 1.3) - 1.4) < 1e-9, "water 1.3 below: the fall resets within a step of it");
        check(SmashLogic.clearance(0, d -> true) == 0, "standing: nothing to fall");
        check(SmashLogic.MIN_FALL == 1.5, "canSmashAttack: fallDistance > 1.5");

        // --- in the air: no swing before the fall passes 1.5 (the eye is in reach from the start of a 4-block fall)
        Act a = SmashLogic.decide(air(3.0, 1.0, -0.4, 0.5));
        check(!a.strike() && a.wield() == Wield.MACE, "fallen 1.0: too early " + a);
        a = SmashLogic.decide(air(2.0, 1.5, -0.5, 0.5));
        check(!a.strike(), "fallen 1.5 exactly is not past 1.5 " + a);
        // a swing is held while the next tick is still in reach and still airborne (more fall, more damage)
        a = SmashLogic.decide(air(1.0, 3.0, -0.7, 0.5));
        check(!a.strike(), "in reach with a tick to spare: wait for the last tick " + a);
        // the last airborne tick: the next one lands, the fall resets, swing now (no charge wait: the mace is not at strength yet)
        a = SmashLogic.decide(air(0.7, 3.3, -0.764, 0.5));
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
        a = SmashLogic.decide(new View(true, 0, 0, 0, 0, 0.6, ZOMBIE_HALF, 0, 0, 0, 0, true, 0, ZOMBIE_HIGH, REACH, 0));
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
        // uneven ground: the landing is the body's own ground, not the target's. Judged from a zombie a block down the
        // last airborne tick never came and the blow was never struck; from one a block up it came a tick early
        for (double height = 5.5; height < 13; height += 0.13) {  // wherever in its last tick the body meets the ground
            for (double step : new double[] {-1, -0.5, 0, 0.5, 1}) {
                Body b = run(height, 1.0, 0, 0, 80, step);
                check(b.struck == b.tick, "from " + height + " a zombie " + step + " up is struck on the last airborne tick: "
                        + b.struck + " of " + b.tick);
            }
        }
        // a target that swings: the blow falls before the body drops into its hits, a tick or two sooner, and the fall
        // that counts is what it was at the target's head and not at its feet
        for (double height : new double[] {6.07, 9.09, 12.09}) {
            for (double reach : new double[] {ZOMBIE_REACH, DIAGONAL}) {
                for (double gap = 0; gap < 2.5; gap += 0.1) {
                    Body b = new Body(height, 0);
                    b.mobReach = reach;
                    while (!b.ground) b.apply(SmashLogic.decide(b.view(gap, 0, 0)), gap);
                    check(b.struck > 0 && !b.exposed, "from " + height + " at " + gap + ": struck before it could hit, " + b.struck);
                    check(b.struckFall > height - ZOMBIE_HIGH - 1.3, "from " + height + " at " + gap + ": no sooner than need be, " + b.struckFall);
                }
            }
        }
        // out of its reach the whole way down there is nothing to forestall: the last airborne tick
        Body wide = new Body(6.07, 0);
        wide.mobReach = 0.5;
        while (!wide.ground) wide.apply(SmashLogic.decide(new View(false, wide.feet, wide.feet, wide.fall, wide.vy, 1.5, ZOMBIE_HALF, 0, 0, 0, 0,
                true, 0, ZOMBIE_HIGH, REACH, wide.mobReach)), 1.5);
        check(wide.struck == wide.tick, "beyond its reach: the last airborne tick, " + wide.struck + " of " + wide.tick);

        // Wind Burst: each blow throws the body up again, and it comes down on the target with another
        for (double burst : new double[] {1.2, 1.75, 2.2}) {
            Body again = new Body(7, 0);
            again.burst = burst;
            for (int i = 0; i < 400 && again.falls.size() < 4 && !again.ground; i++) again.apply(SmashLogic.decide(again.view(.8, 0, 0)), .8);
            check(again.falls.size() == 4, "thrown up at " + burst + " it strikes blow after blow: " + again.falls);
            check(again.falls.get(3) > 5.5, "each on a full fall: " + again.falls);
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
