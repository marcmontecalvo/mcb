package com.vulpine.mcb.body;

import com.vulpine.mcb.body.CritForecast.Hop;
import com.vulpine.mcb.body.CritForecast.Scene;
import com.vulpine.mcb.body.CritForecast.Step;
import com.vulpine.mcb.body.CritForecast.Ways;
import java.util.EnumSet;

/** Numbers from docs/MOB_MOVEMENT_26.3.md (sections 1, 2 and 4). */
public final class CritForecastTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }
    private static boolean near(double a, double b, double eps) { return Math.abs(a - b) <= eps; }

    static final double ZOMBIE = -0.1165;  // b/tick closing (speed 0.23)
    static final double SPRINTING = 0.1532, WALKING = 0.1179;  // stored velocity after a steady ground tick

    static final double VINDICATOR = -0.2698;  // speed 0.35: walks in faster than a body backs off (0.216)
    static final double KNOCK = CritForecast.KNOCK;
    static final Ways PENNED = new Ways(EnumSet.of(Hop.STAND, Hop.WALK, Hop.SPRINT), true, false, false, true);

    /** A 0.6-wide, 1.95-tall mob level with the body, `gap` centre to centre. */
    private static Scene scene(double gap, double bodyV, double targetV, double intent, double mobReach, double toFull) {
        return new Scene(gap, 0.3, 0, 1.95, bodyV, targetV, intent, 0, KNOCK, mobReach, toFull, 3.0);
    }

    public static void main(String[] args) {
        // --- an axe drawn as a vindicator closes: no hop before it is charged, and running, since backing off is slower than it
        check(CritForecast.plan(scene(5.1, 0, VINDICATOR, VINDICATOR, 1.43, 22), Ways.ALL).hop() == null, "no hop on an empty charge");
        check(CritForecast.outpaced(scene(5.1, 0, VINDICATOR, VINDICATOR, 1.43, 22)), "a vindicator outpaces backing off");
        check(!CritForecast.outpaced(scene(5.1, 0, ZOMBIE, ZOMBIE, 1.43, 22)), "a zombie does not");
        check(!CritForecast.outpaced(scene(5.1, 0, VINDICATOR, VINDICATOR, 1.43, 3)), "nearly charged: fight");
        check(!CritForecast.outpaced(scene(2.0, 0, VINDICATOR, VINDICATOR, 1.43, 22)), "already on the body: keep the shield up");
        check(!CritForecast.outpaced(scene(5.1, 0, VINDICATOR, VINDICATOR, 0, 22)), "no melee reach, no hurry");
        // --- the body's hop, against the worked jump of MOB_MOVEMENT section 1
        double[] sprint = CritForecast.body(SPRINTING, Step.HOLD, 0, Hop.SPRINT);
        check(near(sprint[0], 0.4806, 1e-3), "sprint-jump tick 1: " + sprint[0]);
        check(near(sprint[11], 3.63, 0.03), "sprint-jump travels 3.63: " + sprint[11]);
        double[] back = CritForecast.body(-WALKING, Step.HOLD, 0, Hop.BACK);
        check(near(back[11], -2.04, 0.03), "walk-back jump travels 2.04 back: " + back[11]);
        check(CritForecast.body(0, Step.HOLD, 0, Hop.STAND)[11] == 0, "a standing jump stays put");
        double[] feet = CritForecast.feet(0);
        check(near(feet[5], 1.2522, 1e-3) && feet[6] < feet[5], "apex at tick 6, falling from tick 7");
        check(feet[11] == 0 && feet[0] == 0.42, "lands on tick 12");
        double[] waited = CritForecast.feet(3);
        check(waited[2] == 0 && waited[3] == 0.42, "a hop after a wait starts after it");

        // --- the target relaxes to the walk it heads for (a zombie from rest: ~90% in 4 ticks)
        double[] zombie = CritForecast.target(0, ZOMBIE, 0, 8);
        check(zombie[3] - zombie[2] < 0.9 * ZOMBIE, "zombie at speed by tick 4");
        double[] knocked = CritForecast.target(0.4, ZOMBIE, 3, 3);
        // in the air it only coasts (drag 0.91, no thrust worth counting)
        check(near(knocked[0], 0.364, 1e-3) && knocked[2] - knocked[1] < knocked[0], "a knocked-back mob slows");

        // --- intent: a chaser walks in at its speed; an archer backs off inside 7.5; else as seen
        check(near(CritForecast.intent(true, false, 5, 0, 0.23), ZOMBIE, 1e-3), "zombie closes 0.1165");
        check(near(CritForecast.intent(true, true, 6, 0, 0.25), CritForecast.ARCHER_BACK, 1e-9), "skeleton backs off");
        check(CritForecast.intent(true, true, 10, 0.02, 0.25) == 0.02, "skeleton past 7.5 as seen");
        check(CritForecast.intent(false, false, 4, 0.05, 0.25) == 0.05, "a pig as seen");

        // --- a mob's own reach: its box inflated 0.828 on x and z must touch the body's
        check(near(CritForecast.mobReach(0.3, 1, 0), 1.428, 1e-3), "axis reach 1.43");
        check(near(CritForecast.mobReach(0.3, Math.sqrt(.5), Math.sqrt(.5)), 2.02, 1e-2), "diagonal reach 2.02");

        // --- a zombie walking in from 3.6: jump in place; walking in would meet its arms
        var stand = CritForecast.plan(scene(3.6, 0, ZOMBIE, ZOMBIE, 1.43, 0), Ways.ALL);
        check(stand.hop() == Hop.STAND && stand.strikeIn() >= 7 && stand.strikeIn() <= 10, "zombie: stand jump " + stand);

        // --- a zombie already at 2.4: jump backwards, so the strike lands before it reaches
        var away = CritForecast.plan(scene(2.4, 0, ZOMBIE, ZOMBIE, 1.43, 0), Ways.ALL);
        check(away.hop() == Hop.BACK, "zombie close: back jump " + away);
        var penned = CritForecast.plan(scene(2.4, 0, ZOMBIE, ZOMBIE, 1.43, 0), PENNED);
        check(penned.hop() != Hop.BACK && penned.step() != Step.RETREAT, "no back step: never backward " + penned);
        // nothing lands safely and it is about to hit: a grounded strike now, its knockback buys room
        check(penned.hop() == null && penned.step() == Step.STRIKE, "penned: strike now " + penned);

        // --- a skeleton backing off at 4.6: sprint-jump at it; in place it stays out of reach
        var chase = CritForecast.plan(scene(4.6, SPRINTING, CritForecast.ARCHER_BACK, CritForecast.ARCHER_BACK, 0, 0),
                Ways.ALL);
        check(chase.hop() == Hop.SPRINT, "skeleton: sprint jump " + chase);
        var walkOnly = CritForecast.plan(scene(4.6, SPRINTING, CritForecast.ARCHER_BACK, CritForecast.ARCHER_BACK, 0, 0),
                new Ways(EnumSet.of(Hop.STAND, Hop.BACK, Hop.WALK), true, true, true, false));
        check(walkOnly.hop() != Hop.SPRINT, "no sprint (hungry): no sprint jump " + walkOnly);
        var blocked = CritForecast.plan(scene(4.6, 0, CritForecast.ARCHER_BACK, CritForecast.ARCHER_BACK, 0, 0),
                new Ways(EnumSet.of(Hop.STAND, Hop.BACK), false, true, true, true));
        check(blocked.hop() == null || blocked.hop() == Hop.STAND || blocked.hop() == Hop.BACK, "no forward step " + blocked);

        // lava where a sprint jump would come down (SafeHop): it does not take that one, and walks on in
        var shore = CritForecast.plan(scene(4.6, SPRINTING, CritForecast.ARCHER_BACK, CritForecast.ARCHER_BACK, 0, 0),
                new Ways(EnumSet.of(Hop.STAND, Hop.BACK), true, true, true, true));
        check(shore.hop() == null && shore.step() == Step.APPROACH, "only a hop that comes down safely " + shore);

        // --- far off: walk in
        var far = CritForecast.plan(scene(9, 0, 0, 0, 1.43, 0), Ways.ALL);
        check(far.hop() == null && far.step() == Step.APPROACH, "far: approach " + far);

        // --- the cooldown not back yet: hold while the zombie walks into the window
        var wait = CritForecast.plan(scene(4.5, 0, ZOMBIE, ZOMBIE, 1.43, 12), Ways.ALL);
        check(wait.hop() == null && wait.step() == Step.HOLD, "cooldown: hold " + wait);
        check(wait.strikeIn() >= 12, "the planned strike waits for the cooldown " + wait);

        // --- a zombie at its arms' length with the cooldown down: back off
        var hurt = CritForecast.plan(scene(1.6, 0, ZOMBIE, ZOMBIE, 1.43, 12), Ways.ALL);
        check(hurt.hop() == null && hurt.step() == Step.RETREAT, "too close: retreat " + hurt);

        // --- a still pig in reach: jump in place (no threat, the least travel)
        var pig = CritForecast.plan(scene(2.6, 0, 0, 0, 0, 0), Ways.ALL);
        check(pig.hop() == Hop.STAND, "still pig: stand jump " + pig);

        // --- a mob above the body: the eye's height counts (a pig on a 2-block ledge, 2.2 out)
        var ledge = CritForecast.plan(new Scene(2.6, 0.45, 2, 2.9, 0, 0, 0, 0, KNOCK, 0, 0, 3.0), Ways.ALL);
        check(ledge.hop() != null, "a mob above is reached from the jump " + ledge);

        lands();
        afterTheStrike();
        System.out.println("CritForecastTest ok");
    }

    /** A knocked-back mob comes down and walks in again; it does not coast away for good. */
    private static void lands() {
        // the arc measured live: struck at feet .00, seen at .64 rising .19 a tick, down 8 ticks later
        check(CritForecast.airTicks(.64, .19) == 8, "down in 8: " + CritForecast.airTicks(.64, .19));
        check(CritForecast.airTicks(0, .4) == 11, "a whole knock-up is 11 ticks: " + CritForecast.airTicks(0, .4));
        check(CritForecast.airTicks(1, -.0784) == 5, "walked off a block: " + CritForecast.airTicks(1, -.0784));
        double[] knocked = CritForecast.target(.14, VINDICATOR, 8, 24);
        check(knocked[7] > knocked[0] && knocked[7] - knocked[6] < knocked[1] - knocked[0], "coasts while in the air");
        check(near(knocked[23] - knocked[22], VINDICATOR, 1e-3), "and walks in once down");

        // Live, a stone axe against a vindicator: the first crit landed, 22 ticks of cooldown left, the body stood
        // still at 2.6 because the mob was forecast to coast on, and it walked in and dealt 19.5 before the second.
        for (double mobReach : new double[] {1.43, 2.02}) {
            var back = CritForecast.plan(new Scene(2.63, .3, -.36, 1.6, .18, .13, VINDICATOR, 8, KNOCK, mobReach, 22.5, 3.0), Ways.ALL);
            check(back.hop() == null && back.step() == Step.RETREAT, "knocked back, cooldown long: back off now " + back);
        }

        // and the whole wait plays out: it backs off through the cooldown and its next crit lands first
        for (double gap = 2.0; gap <= 3.2; gap += .2) duel(gap);
    }

    /**
     * The motor against a vindicator just knocked back, tick by tick on flat ground, with an axe's cooldown of 25: it
     * must never come into the mob's reach before the second strike, and must strike as soon as the axe is ready.
     */
    private static void duel(double gap) {
        double start = gap, me = 0, v = 0, d = .2, y = 0, vy = .4, up = 0, vUp = 0, full = 25;
        Hop hop = null;
        boolean struck = false;
        for (int t = 0; t < 60 && !struck; t++) {
            int input = 0;
            boolean run = false, ground = up == 0 && vUp == 0;
            if (ground) {
                int air = y > 0 || vy > 0 ? CritForecast.airTicks(y, vy) : 0;
                var plan = CritForecast.plan(new Scene(gap, .3, y - up, y - up + 1.95, v, d, VINDICATOR, air, KNOCK, 1.43, full, 3.0),
                        Ways.ALL);
                hop = plan.hop();
                if (hop != null) { input = hop.forward; run = hop.sprint; vUp = CritForecast.JUMP; }
                else input = plan.step() == Step.RETREAT ? -1 : plan.step() == Step.APPROACH ? 1 : 0;
            } else if (hop != null) { input = hop.forward; run = hop.sprint; }
            if (!ground && vUp < 0 && full <= 0 && gap - .3 < 2.9) { struck = true; break; }
            v += input * (ground ? run ? CritForecast.SPRINT : CritForecast.WALK : run ? CritForecast.AIR_SPRINT : CritForecast.AIR_WALK)
                    * CritForecast.INPUT + (ground && hop != null && run ? CritForecast.SPRINT_JUMP : 0);
            double move = v;
            v *= ground ? CritForecast.GROUND_DRAG : CritForecast.AIR_DRAG;
            if (!ground || hop != null) {
                up = Math.max(0, up + vUp);
                vUp = up == 0 ? 0 : (vUp - CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
            }
            if (y > 0 || vy > 0) {
                y = Math.max(0, y + vy); vy = y == 0 ? 0 : (vy - CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
                d *= CritForecast.AIR_DRAG;
            } else d = VINDICATOR + CritForecast.GROUND_DRAG * (d - VINDICATOR);
            gap += d - move;
            full--;
            check(gap > 1.43, "from " + start + ": in its reach at tick " + t + ", " + gap);
        }
        check(struck, "from " + start + ": no second strike");
    }

    /** The hop goes on after its strike: the body brakes, and a strike that carries it into the mob's reach is no plan. */
    private static void afterTheStrike() {
        // against a threat the key turns back once struck; after a mob that does not hit it stays held
        check(CritForecast.recoil(1, true, false) == -1, "a hop at the mob brakes, room behind or not");
        check(CritForecast.recoil(0, true, true) == -1, "in place: back, with room behind");
        check(CritForecast.recoil(0, true, false) == 0, "in place, no room behind: stay");
        check(CritForecast.recoil(-1, true, true) == -1, "backward: on");
        check(CritForecast.recoil(1, false, true) == 1, "an animal runs: keep after it");

        // a mob knocked back from its walk: the live row (walking in at .27, struck, moved .2, .12, .10 a tick)
        double[] kick = CritForecast.knocked(VINDICATOR, VINDICATOR, 0, KNOCK, 5);
        check(near(kick[0], .204, .01) && near(kick[1] - kick[0], .11, .02) && near(kick[2] - kick[1], .10, .02),
                "the kick " + java.util.Arrays.toString(kick));

        // a mob nothing knocks back (a golem, a warden) walks on through the hit: a strike that leaves the body in its
        // arms is taken only when no other lands
        var golem = new Scene(3.4, .3, 0, 1.95, 0, VINDICATOR, VINDICATOR, 0, 0, 1.43, 0, 3.0);
        var plan = CritForecast.plan(golem, Ways.ALL);
        check(plan.hop() == Hop.BACK || plan.step() == Step.RETREAT, "no knock: out of its way " + plan);
        var pinned = CritForecast.plan(golem, PENNED);
        check(pinned.hop() != null || pinned.step() != null && pinned.step() != Step.RETREAT, "no way off: it still fights " + pinned);
    }
}
