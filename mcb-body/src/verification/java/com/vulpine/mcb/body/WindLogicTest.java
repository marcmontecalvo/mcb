package com.vulpine.mcb.body;

import static com.vulpine.mcb.core.body.FightOrder.LAUNCH_GAP;

import com.vulpine.mcb.body.WindLogic.Go;
import com.vulpine.mcb.body.WindLogic.Launch;
import com.vulpine.mcb.body.WindLogic.Step;
import com.vulpine.mcb.body.WindLift.Method;

/** The wind-charge launch: look straight down, jump and throw the set number of ticks apart, never before the item's cooldown ends. */
public final class WindLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static final Step WAIT = new Step(false, false, false);
    private static final Step SELECT = new Step(true, false, false);
    private static final Step JUMP = new Step(false, true, false);
    private static final Step THROW = new Step(false, false, true);
    private static final Step BOTH = new Step(false, true, true);

    private static void is(Step want, Step got, String label) { check(want.equals(got), label + ": " + got); }

    /** One tick with the charge in hand and cooled down; a throw asked for goes. */
    private static Step tick(Launch launch, boolean ground) {
        Step step = launch.next(ground, 0, true, false);
        if (step.throwNow()) launch.threw();
        return step;
    }

    public static void main(String[] args) {
        check(WindLogic.PITCH_DOWN == 90f, "the charge is thrown straight down");

        // not holding the charge: take it first, nothing else; on the ground with the cooldown running: wait, no jump
        for (Method method : Method.values()) {
            var launch = new Launch(method);
            is(SELECT, launch.next(true, 0, false, false), method + " selects the charge first");
            is(WAIT, launch.next(true, 0, true, true), method + " waits out the cooldown on the ground");
            is(WAIT, launch.next(false, 0, true, false), method + " starts from the ground only");
            check(!launch.thrown() && !launch.away(false), method + " has not launched yet");
        }

        // thrown and jumped in the same tick
        var together = new Launch(Method.JUMP, 0);
        is(BOTH, tick(together, true), "both at once");
        check(together.thrown(), "the charge has gone");
        check(!together.away(true) && together.away(false), "the launch is over once the body is off the ground");
        is(WAIT, tick(together, false), "one throw and one jump a launch");
        is(WAIT, tick(together, true), "and no second one back on the ground");

        // the jump first, the throw two ticks into it, rising or not
        var late = new Launch(Method.JUMP, 2);
        is(JUMP, tick(late, true), "the jump first");
        is(WAIT, tick(late, false), "one tick up: not yet");
        check(!late.away(false), "in the air without the throw is no launch");
        is(THROW, tick(late, false), "two ticks up: throw");
        check(late.away(false), "thrown and in the air");

        // the throw first, the jump two ticks after it; the cooldown of the charge just thrown does not hold the jump
        var early = new Launch(Method.JUMP, -2);
        is(THROW, tick(early, true), "the throw first");
        is(WAIT, early.next(true, 0, true, true), "one tick later: not yet");
        is(JUMP, early.next(true, 0, true, true), "two ticks later: jump, cooling or not");
        is(WAIT, early.next(false, 0, true, false), "nothing more");
        // blown off the ground before its jump: there is nothing to jump from any more
        var blown = new Launch(Method.JUMP, -2);
        tick(blown, true);
        is(WAIT, blown.next(false, 0, true, true), "lifted by the burst");
        is(WAIT, blown.next(false, 0, true, true), "no jump in the air");
        check(blown.away(false), "and the launch is under way");

        // a throw that did not go is tried again until it does
        var refused = new Launch(Method.JUMP, 1);
        is(JUMP, refused.next(true, 0, true, false), "jump");
        is(THROW, refused.next(false, 0, true, false), "throw");
        check(!refused.thrown(), "the use was refused");
        is(THROW, refused.next(false, 0, true, false), "throw again");

        // a sprint jump launches the same way (the run-up is the caller's)
        // what holds a launch up is told, for the smash log
        var held = new Launch(Method.STAND);
        held.next(true, 0, false, false);
        check("hand".equals(held.held()), "the charge is not in hand yet");
        held.next(false, 0, true, false);
        check("air".equals(held.held()), "off the ground");
        held.next(true, 0, true, true);
        check("cooldown".equals(held.held()), "the charge is cooling");
        held.next(true, .2, true, false);
        check("moving".equals(held.held()), "still sliding");
        held.next(true, 0, true, false);
        check("refused".equals(held.held()), "asked for, and not yet gone");
        held.threw();
        check(held.held() == null, "gone: nothing holds it");

        // a body brakes until its charge goes, a sprint jump never
        var braking = new Launch(Method.JUMP);
        check(braking.stands(), "it has to stand first");
        braking.threw();
        check(!braking.stands(), "the push of the burst is not braked");
        check(!new Launch(Method.SPRINT_JUMP).stands(), "a sprint jump keeps its run-up");

        var sprint = new Launch(Method.SPRINT_JUMP, 1);
        is(JUMP, tick(sprint, true), "a sprint jump jumps first");
        is(THROW, tick(sprint, false), "and throws a tick later");

        // the walk up to the launch is stood out first: a body still sliding leaves its own burst, and the jump (live: rise 5.9 of 12)
        for (Method method : new Method[] {Method.STAND, Method.JUMP}) {
            var sliding = new Launch(method);
            is(WAIT, sliding.next(true, .2, true, false), method + " waits for the walk to run out");
            check(sliding.next(true, WindLogic.STILL, true, false).throwNow(), method + " goes once it stands still");
            sliding.threw();
            check(sliding.next(true, .2, true, false).jump() == (method == Method.JUMP), "a push after the throw does not hold the jump");
        }
        check(new Launch(Method.SPRINT_JUMP, 1).next(true, .28, true, false).jump(), "a sprint jump keeps its run-up");

        // from a stand the charge goes off the ground with no jump at all
        var stand = new Launch(Method.STAND);
        is(THROW, tick(stand, true), "a stand throws from the ground");
        for (int i = 0; i < 5; i++) is(WAIT, tick(stand, true), "a stand never jumps");
        check(!stand.away(true) && stand.away(false), "a stand is away when the burst has lifted it");

        // the standing order of the launches the planner and the table use
        var planned = new Launch(Method.JUMP);
        is(THROW, tick(planned, true), "the charge goes first");
        is(JUMP, tick(planned, true), "and the jump a tick later: measured, the highest of all the timings");

        // the launch a spot has room for: the ordered one, else the standing one, else none
        double high = WindLift.vanilla().peak(Method.JUMP), low = WindLift.vanilla().peak(Method.STAND);
        check(WindLogic.fit(Method.JUMP, rise -> true) == Method.JUMP, "open sky takes the ordered launch");
        check(WindLogic.fit(Method.STAND, rise -> true) == Method.STAND, "and never a higher one than ordered");
        check(WindLogic.fit(Method.JUMP, rise -> rise < high) == Method.STAND, "a ceiling under the high rise leaves the standing one");
        check(WindLogic.fit(Method.JUMP, rise -> rise < low) == null, "under both there is no launch");
        try {
            new Launch(Method.JUMP, WindLogic.MAX_THROW_AFTER_JUMP + 1);
            throw new AssertionError("a timing past the jump's own length is refused");
        } catch (IllegalArgumentException expected) { /* refused */ }

        // a mob that will hit the body before it is off the ground presses it: a hit is a knock, and the launch is lost
        double zombie = .117, vindicator = .27, reach = 1.43;
        check(WindLogic.pressed(1.4, reach, 0, 0, Ground.ORDINARY), "in its reach");
        check(WindLogic.pressed(1.85, reach, zombie, 0, Ground.ORDINARY), "a zombie half a block out of reach is there before a standing body is up");
        check(!WindLogic.pressed(2.6, reach, zombie, 0, Ground.ORDINARY), "one further off does not");
        check(WindLogic.pressed(2.45, reach, vindicator, 0, Ground.ORDINARY), "a vindicator is there from a block out");
        check(!WindLogic.pressed(LAUNCH_GAP, reach, vindicator, 0, Ground.ORDINARY), "from the launch gap even that one is too late");
        check(!WindLogic.pressed(2.0, reach, -.2, 0, Ground.ORDINARY), "nor one backing off");
        check(WindLogic.pressed(2.1, reach, zombie, .16, Ground.ORDINARY), "a run at it slides on toward it before the body stands");
        check(!WindLogic.pressed(2.1, reach, zombie, -.16, Ground.ORDINARY), "and a run away from it does not");

        // the launch begins at the launch gap, or before a fast mob would press the body on the next tick
        check(WindLogic.go(LAUNCH_GAP, reach, zombie, false, Ground.ORDINARY) == Go.LAUNCH, "at the launch gap");
        check(WindLogic.go(LAUNCH_GAP + .1, reach, zombie, false, Ground.ORDINARY) == Go.STEP, "a zombie further off is walked at");
        double corner = reach * Math.sqrt(2);  // a mob's box reaches further along the diagonal
        check(WindLogic.go(LAUNCH_GAP + .2, corner, .4, false, Ground.ORDINARY) == Go.LAUNCH, "a fast mob on the diagonal is launched at sooner");
        check(WindLogic.go(8, corner, .4, false, Ground.ORDINARY) == Go.STEP, "but not from anywhere");
        for (var on : new Ground[] {Ground.ORDINARY, new Ground(.98)}) for (double closing : new double[] {0, zombie, vindicator, .4})
            for (double hits : new double[] {reach, corner, 2.6})
                for (double from = 9; from < 10; from += .05) {  // both run at each other: the launch comes before the press
                    double gap = from;
                    Go go;
                    while ((go = WindLogic.go(gap, hits, closing, false, on)) == Go.STEP) gap -= CritForecast.RUN + closing;
                    check(go == Go.LAUNCH, "on the flat there is nothing to wait for");
                    check(!WindLogic.pressed(gap, hits, closing, CritForecast.RUN * on.drag(), on),
                            "launched in time at a mob walking in at " + closing + " that hits from " + hits + ", first seen at " + from);
                }

        // a step up is a hop: the body cannot launch until it is down again, so the launch goes before it
        check(WindLogic.go(LAUNCH_GAP + .1, 0, 0, true, Ground.ORDINARY) == Go.LAUNCH, "a hop that would carry it over the launch gap is not made: launch first");
        check(WindLogic.go(LAUNCH_GAP + WindLogic.CLIMB_ADVANCE + .1, reach, 0, true, Ground.ORDINARY) == Go.STEP, "one that lands short of it is made");
        check(WindLogic.go(6.3, reach, vindicator, true, Ground.ORDINARY) == Go.HOLD,
                "nor does it hop while a vindicator walks in under it: it stands and lets that one come, for from here the launch falls short of one that stops");
        check(WindLogic.go(6.3, reach, 0, true, Ground.ORDINARY) == Go.STEP, "and hops on once it no longer comes");
        for (double closing : new double[] {0, zombie, vindicator, .4})
            for (double hits : new double[] {reach, corner, 2.6})
                for (double from = 12; from < 14; from += .05) {  // a stair of steps, every one of them a hop
                    double gap = from;
                    Go go;
                    while ((go = WindLogic.go(gap, hits, closing, true, Ground.ORDINARY)) != Go.LAUNCH)
                        gap -= go == Go.HOLD ? closing : WindLogic.CLIMB_ADVANCE + closing * WindLogic.CLIMB;
                    check(!WindLogic.pressed(gap, hits, closing, CritForecast.RUN * CritForecast.GROUND_DRAG, Ground.ORDINARY),
                            "launched in time up a stair at a mob walking in at " + closing + ", first seen at " + from);
                    check(closing > vindicator || gap <= 6, "and near enough to come down on one that stops: " + gap);
                }
        double[] feet = CritForecast.feet(0);
        check(feet[WindLogic.CLIMB - 2] > 1 && feet[WindLogic.CLIMB - 1] <= 1.03, "a hop onto the next block is down again after CLIMB ticks");
        check(WindLogic.CLIMB_ADVANCE > .7 && WindLogic.CLIMB_ADVANCE < 1.2, "and a block or so further on, for the step stops its run (.76 and 1.2 measured): " + WindLogic.CLIMB_ADVANCE);

        // Live trial 20261221T131042Z: the body ran onto ice and slid for 15 ticks while the vindicator walked up and hit it.
        // It brakes there, and it starts further off by as much as braking on that ground takes.
        var ice = new Ground(.98);
        double vin = .27, run = .24;
        check(!WindLogic.pressed(4.5, reach, vin, run, Ground.ORDINARY), "from four and a half blocks off a run stops in time on ordinary ground");
        check(WindLogic.pressed(4.5, reach, vin, run, ice), "on ice it is too late there");
        check(!WindLogic.pressed(4.5, reach, vin, 0, ice), "but not for a body that stands");
        check(WindLogic.go(LAUNCH_GAP + .5, reach, vin, false, Ground.ORDINARY) == Go.STEP, "so on ordinary ground it walks on");
        check(WindLogic.go(LAUNCH_GAP + .5, reach, vin, false, ice) == Go.LAUNCH, "and on ice it begins to brake");

        // The clock of a fight waits for a launch once its charge has gone, and for the fall; not for one still braking.
        var begun = new Launch(Method.JUMP);
        check(!WindLogic.lifted(true, false, begun), "nothing thrown yet: the next order begins it again");
        begun.threw();
        check(WindLogic.lifted(true, false, begun), "the charge has gone: the blow it paid for is struck first");
        check(WindLogic.lifted(false, true, begun), "falling on the target");
        check(!WindLogic.lifted(false, false, begun), "down again: the clock ends the fight");
        check(!WindLogic.lifted(false, false, null), "no launch");
        // whatever ends the fall ends the wait: a body afloat stands on nothing and would fall for ever
        check(SmashLogic.down(true, false, 0), "standing");
        check(SmashLogic.down(false, true, -.3), "fallen into water");
        check(!SmashLogic.down(false, true, .9), "lifted off out of a puddle");
        check(!SmashLogic.down(false, false, -.3), "still falling");

        // A foe that runs (December 29: 0 hits of 46 launches, 4.0 blocks off at the launch, 5.8 at the landing)
        double run28 = .28, walk = .216, half = .3, full = CritForecast.RUN * CritForecast.GROUND_DRAG;
        java.util.function.DoublePredicate sky = rise -> true;
        var stands = WindLogic.Course.STANDS;
        var runs = new WindLogic.Course(run28, 0, run28, true);
        check(!stands.runs() && runs.runs(), "who runs");
        check(WindLogic.landing(Method.JUMP, 4, 0, new WindLogic.Course(walk, 0, walk, true), Ground.ORDINARY) > 4, "a launch from a stand falls further behind a runner");
        check(WindLogic.landing(Method.JUMP, 4, 0, stands, Ground.ORDINARY) < 1.3, "and reaches one that stands");
        check(WindLogic.landing(Method.SPRINT_JUMP, 4, full, runs, Ground.ORDINARY) < WindLogic.landing(Method.STAND, 4, full, runs, Ground.ORDINARY) - 2,
                "at a sprint the body keeps up with it");
        check(WindLogic.lead(Method.JUMP, 4, half, full, stands, Ground.ORDINARY, sky, true) == Method.JUMP, "one that stands is launched at as ordered");
        check(WindLogic.lead(Method.JUMP, 4, half, full, new WindLogic.Course(-.2, .15, 0, true), Ground.ORDINARY, sky, true) == Method.JUMP, "one that comes, on a slant or not, too");
        check(WindLogic.lead(Method.JUMP, 3.5, half, full, runs, Ground.ORDINARY, sky, true) == Method.SPRINT_JUMP, "a runner in the run");
        check(WindLogic.lead(Method.JUMP, 5, half, full, runs, Ground.ORDINARY, sky, true) == Method.SPRINT_JUMP, "from further off than one that stands: a chase at its own pace gets no nearer");
        check(WindLogic.lead(Method.JUMP, 3.5, half, full, runs, Ground.ORDINARY, sky, false) == null, "a body too hungry to sprint keeps its charge");
        check(WindLogic.lead(Method.JUMP, 9, half, full, runs, Ground.ORDINARY, sky, true) == null, "too far off it is run after first");
        double sprintPeak = WindLift.vanilla().peak(Method.SPRINT_JUMP), standPeak = WindLift.vanilla().peak(Method.STAND);
        check(sprintPeak > standPeak, "the launch in the run is the higher of the two");
        check(WindLogic.lead(Method.JUMP, 3.5, half, full, runs, Ground.ORDINARY, rise -> rise < sprintPeak, true) == null, "no room for its rise");
        double pace = 0;  // it ran for three seconds and stands at a corner for half a second (December 30: launched at there from 4.4, down 5.7 behind)
        for (int t = 0; t < 60; t++) pace += (run28 - pace) * WindLogic.FLEE_SMOOTHING;
        for (int t = 0; t < 10; t++) pace += (0 - pace) * WindLogic.FLEE_SMOOTHING;
        var paused = new WindLogic.Course(.05, 0, pace, false);
        check(paused.runs(), "a pause at a corner is no end of the flight");
        check(WindLogic.lead(Method.JUMP, 4, half, full, paused, Ground.ORDINARY, sky, true) == null, "it is followed until it is seen where it goes");
        for (int t = 0; t < 30; t++) pace += (0 - pace) * WindLogic.FLEE_SMOOTHING;
        check(!new WindLogic.Course(0, 0, pace, true).runs(), "one that has stood for two seconds stands");
        check(new WindLogic.Course(0, run28, 0, true).runs(), "one that runs past is gone too");
        for (double away = WindLogic.RUNS + .01; away < .3; away += .02) for (double across = 0; across < .3; across += .1) for (double gap = 1; gap < 9; gap += .25) {
            var on = new WindLogic.Course(away, across, away, true);
            var chosen = WindLogic.lead(Method.JUMP, gap, half, full, on, Ground.ORDINARY, sky, true);
            check(chosen == null || WindLogic.landing(chosen, gap, full, on, Ground.ORDINARY) - half < 3, "no charge is thrown to fall short: " + gap + " at " + away);
        }

        check(WindLogic.LAUNCH_WAIT > 20, "the launch cap leaves room for a cooldown");
    }
}
