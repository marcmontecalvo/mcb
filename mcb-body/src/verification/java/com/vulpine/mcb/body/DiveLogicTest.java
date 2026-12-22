package com.vulpine.mcb.body;

import com.vulpine.mcb.body.DiveLogic.Dive;
import com.vulpine.mcb.body.DiveLogic.Phase;
import com.vulpine.mcb.body.DiveLogic.Step;
import com.vulpine.mcb.body.DiveLogic.View;

/**
 * The elytra dive smash's decisions: the rocket that lifts to the height asked for, the wings opened on the way down,
 * the dive at the target, the elytra off at the tick the fall lands on it, and the loud give-ups.
 */
public final class DiveLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static View view(boolean ground, boolean gliding, boolean worn, int rockets, double height, double gap, double vy, double vh) {
        return new View(ground, gliding, worn, rockets, height, gap, vy, vh);
    }

    public static void main(String[] args) {
        theFallIsPredictedTick1ByTick();
        aDiveReleasesWhereTheFallLandsOnTheTarget();
        theShortestRocketThatReachesIsChosen();
        noRoomNoDive();
        takeoffWearsJumpsAndOpensTheWingsOnTheWayDown();
        theRocketGoesOffOnceGlidingAndTheClimbLooksUp();
        theClimbEndsAtTheApex();
        theDiveLooksAtTheTargetAndNeverPastStraightDown();
        theElytraComesOffWhenTheFallLandsOnIt();
        aLowDiveGlidesOnRatherThanFallingShort();
aDiveFromHighAboveStaysShallowToCarryFlat();
        everyPhaseIsCappedLoudly();
        aWholeDiveEndsOverTheTargetWithAFallToSmashWith();
        System.out.println("DiveLogicTest ok");
    }

    /** The release table is the game's fall: gravity .08, drag .98, the air's .91 across. */
    private static void theFallIsPredictedTick1ByTick() {
        double[] land = DiveLogic.drop(20, 0, 0);
        check(Math.abs(land[0]) < 1e-9, "no speed across, no travel");
        check(land[1] >= 24 && land[1] <= 26, "a 20 block fall takes about 25 ticks: " + land[1]);
        check(land[2] >= 20 && land[2] < 21.5, "it falls the height asked: " + land[2]);
        double[] fast = DiveLogic.drop(20, -1, 1.5);
        check(fast[0] > 10 && fast[0] < 17, "1.5 blocks a tick across carries 10-17 blocks, not the whole way: " + fast[0]);
        check(fast[1] < land[1], "a body thrown down lands sooner");
    }

    private static void aDiveReleasesWhereTheFallLandsOnTheTarget() {
        double height = 30, vy = -1, vh = 1.4, gap = DiveLogic.drop(height, vy, vh)[0];
        check(DiveLogic.release(height, vy, vh, gap), "released where the fall carries it to the target");
        check(DiveLogic.release(height, vy, vh, gap - 5), "released early still lands on it, within the drift's reach");
        check(!DiveLogic.release(height, vy, vh, gap + 4), "not released while the fall would land short of it");
        check(!DiveLogic.release(3, -1, 1.4, 0), "not released when the fall will not count");
    }

    private static void theShortestRocketThatReachesIsChosen() {
        check(DiveLogic.rocketFor(20) == 1, "a low climb takes the short rocket");
        check(DiveLogic.rocketFor(50) == 2, "50 blocks asks for flight 2");
        check(DiveLogic.rocketFor(70) == 3, "70 blocks asks for flight 3");
        check(DiveLogic.rocketFor(90) == 0, "no rocket climbs that far");
        check(DiveLogic.heightFor(1000) == 73.7, "the biggest rocket is the limit");
        check(DiveLogic.heightFor(25) == 25, "the sky above is the limit when it is lower");
        check(new Dive(1000, 40).flight() == 1, "a 40 block dive plus the margin still fits flight 1's 44.1");
        check(new Dive(1000, 45).flight() == 2, "a 45 block dive lights flight 2");
        check(new Dive(1000, 20).flight() == 1, "a 20 block dive lights flight 1");
    }

    private static void noRoomNoDive() {
        var dive = new Dive(8, 40);
        check(dive.phase() == Phase.GIVEN_UP && "no_room".equals(dive.why()), "under the dive's least height there is no dive");
        check(dive.next(view(true, false, true, 3, 0, 5, 0, 0)) == Step.WAIT, "a given up dive does nothing");
    }

    private static void takeoffWearsJumpsAndOpensTheWingsOnTheWayDown() {
        var dive = new Dive(1000, 30);
        check(dive.next(view(true, false, false, 3, 0, 8, 0, 0)).wear(), "the elytra goes on first");
        var up = dive.next(view(true, false, true, 3, 0, 8, 0, 0));
        check(up.jump() && !up.rocket(), "on the ground it jumps");
        var rising = dive.next(view(false, false, true, 3, 1, 8, .3, 0));
        check(!rising.jump(), "no wings on the way up");
        var falling = dive.next(view(false, false, true, 3, 1.5, 8, -.1, 0));
        check(falling.jump(), "wings open on the way down");
        check(dive.phase() == Phase.TAKEOFF, "still taking off until it glides");
    }

    private static void theRocketGoesOffOnceGlidingAndTheClimbLooksUp() {
        var dive = new Dive(1000, 30);
        var lit = dive.next(view(false, true, true, 3, 2, 8, -.2, .3));
        check(lit.rocket() && lit.pitch() == DiveLogic.PITCH_UP, "the rocket is lit looking up");
        check(dive.phase() == Phase.CLIMB, "the climb begins");
        var burn = dive.next(view(false, true, true, 2, 6, 8, 1.2, .1));
        check(!burn.rocket() && burn.pitch() == DiveLogic.PITCH_UP && dive.phase() == Phase.CLIMB, "one rocket, then the climb goes on");
    }

    private static void theClimbEndsAtTheApex() {
        var dive = new Dive(1000, 30);
        dive.next(view(false, true, true, 3, 2, 8, -.2, .3));
        dive.next(view(false, true, true, 2, 20, 8, 1.2, .1));
        check(dive.phase() == Phase.CLIMB, "still rising: still climbing");
        dive.next(view(false, true, true, 2, 36, 8, -.05, .1));
        check(dive.phase() == Phase.DIVE, "at the top it dives");
    }

    private static void theDiveLooksAtTheTargetAndNeverPastStraightDown() {
        var dive = new Dive(1000, 30);
        dive.next(view(false, true, true, 3, 2, 8, -.2, .3));
        dive.next(view(false, true, true, 2, 36, 12, -.05, .1));
        var far = dive.next(view(false, true, true, 2, 30, 40, -.5, .8));
        check(far.pitch() > 20 && far.pitch() < 45, "a target 40 away and 30 below is a shallow dive: " + far.pitch());
        check(!far.drop(), "no release while the fall falls short");
        var over = dive.next(view(false, true, true, 2, 30, 0, -.5, .8));
        check(over.drop(), "right above it the elytra comes off rather than diving on");
    }

    private static void theElytraComesOffWhenTheFallLandsOnIt() {
        var dive = new Dive(1000, 30);
        dive.next(view(false, true, true, 3, 2, 8, -.2, .3));
        dive.next(view(false, true, true, 2, 36, 12, -.05, .1));
        double gap = DiveLogic.drop(30, -1, 1.4)[0];
        var off = dive.next(view(false, true, true, 2, 30, gap, -1, 1.4));
        check(off.drop() && off.mace(), "the elytra comes off and the mace comes out together");
        check(dive.phase() == Phase.DROP, "dropping");
        var still = dive.next(view(false, true, true, 2, 29, gap, -1, 1.4));
        check(still.drop(), "asked again while the wings are still on");
        var down = dive.next(view(false, false, false, 2, 28, gap, -1.1, 1.3));
        check(dive.phase() == Phase.DONE && down.mace(), "off the wings, the fall is the smash's");
    }

    /** Live (Dec 22, combat-1): a dive straight at a target 8 to 18 blocks off from 50 high looked 70 degrees down, gained no flat speed and landed 3 to 4 short. */
    private static void aDiveFromHighAboveStaysShallowToCarryFlat() {
        var dive = new Dive(1000, 30);
        dive.next(view(false, true, true, 3, 2, 8, -.2, .3));
        dive.next(view(false, true, true, 2, 49, 8, .3, 0));
        var first = dive.next(view(false, true, true, 2, 49.5, 8, 0, 0));
        check(dive.phase() == Phase.DIVE, "the rise is spent: " + dive.phase());
        check(first.pitch() > 0 && first.pitch() <= DiveLogic.MAX_PITCH, "a steep line of sight is flown shallow so the wings gain flat speed: " + first.pitch());
        var steep = dive.next(view(false, true, true, 2, 48, 18, -.3, .01));
        check(steep.pitch() <= DiveLogic.MAX_PITCH, "a far target is no steeper: " + steep.pitch());
    }

    private static void aLowDiveGlidesOnRatherThanFallingShort() {
        var dive = new Dive(1000, 30);
        dive.next(view(false, true, true, 3, 2, 8, -.2, .3));
        dive.next(view(false, true, true, 2, 36, 12, -.05, .1));
        dive.next(view(false, true, true, 2, 2, 60, -1, 1.2));
        check(dive.phase() == Phase.GIVEN_UP && "too_low".equals(dive.why()), "too low to fall on it: it glides on, and says why");
    }

    private static void everyPhaseIsCappedLoudly() {
        var noElytra = new Dive(1000, 30);
        for (int i = 0; i <= DiveLogic.TAKEOFF_WAIT + 1; i++) noElytra.next(view(true, false, false, 3, 0, 8, 0, 0));
        check("no_elytra".equals(noElytra.why()), "an elytra that will not go on");
        var noRocket = new Dive(1000, 30);
        noRocket.next(view(true, false, true, 0, 0, 8, 0, 0));
        check("no_rocket".equals(noRocket.why()), "no rocket in the pack");
        var grounded = new Dive(1000, 30);
        for (int i = 0; i <= DiveLogic.TAKEOFF_WAIT + 1; i++) grounded.next(view(true, false, true, 3, 0, 8, 0, 0));
        check("takeoff_late".equals(grounded.why()), "wings that never open");
        var climbing = new Dive(1000, 30);
        climbing.next(view(false, true, true, 3, 2, 8, -.2, .3));
        for (int i = 0; i <= DiveLogic.CLIMB_WAIT + 1; i++) climbing.next(view(false, true, true, 2, 10, 8, 1, .1));
        check("climb_late".equals(climbing.why()), "a climb that never tops out");
        var lost = new Dive(1000, 30);
        lost.next(view(false, true, true, 3, 2, 8, -.2, .3));
        lost.next(view(true, false, true, 2, 0, 8, 0, 0));
        check("glide_lost".equals(lost.why()), "wings folded by a wall");
        var held = new Dive(1000, 30);
        held.next(view(false, true, true, 3, 2, 8, -.2, .3));
        held.next(view(false, true, true, 2, 36, 12, -.05, .1));
        double gap = DiveLogic.drop(30, -1, 1.4)[0];
        held.next(view(false, true, true, 2, 30, gap, -1, 1.4));
        for (int i = 0; i <= DiveLogic.DROP_WAIT + 1; i++) held.next(view(false, true, true, 2, 29, gap, -1, 1.4));
        check("drop_late".equals(held.why()), "an elytra that will not come off");
    }

    /** The dive on a body of the game's physics: up on the rocket, down at the target, released, falling on it. */
    private static void aWholeDiveEndsOverTheTargetWithAFallToSmashWith() {
        for (double away : new double[] {10, 25, 40}) {
            double x = 0, y = 0, vy = 0, vh = 0;
            boolean glide = false, worn = true;
            int burn = 0, rockets = 3;
            var dive = new Dive(200, 40);
            double endGap = Double.NaN, endFall = 0;
            for (int t = 0; t < 600 && dive.phase() != Phase.DONE && dive.phase() != Phase.GIVEN_UP; t++) {
                double gap = away - x, height = y;
                var step = dive.next(view(y <= 0 && !glide, glide, worn, rockets, height, gap, vy, vh));
                if (step.wear()) worn = true;
                if (step.drop()) { worn = false; glide = false; }
                if (step.jump() && y <= 0) { vy = .42; y = .001; }
                else if (step.jump() && !glide && vy < 0 && worn) glide = true;
                if (step.rocket()) { burn = 20 * (dive.flight() + 1) / 2 + 10; rockets--; }
                if (glide) {
                    double pitch = Double.isNaN(step.pitch()) ? 0 : Math.toRadians(step.pitch());
                    double speed = Math.max(0.6, Math.hypot(vh, vy));
                    if (burn > 0) { burn--; speed += .5; }
                    double target = burn > 0 ? speed : Math.min(speed + .04, 1.6);
                    vh = Math.cos(pitch) * target;
                    vy = burn > 0 && step.pitch() == DiveLogic.PITCH_UP ? 1.8 : (pitch >= 0 ? -Math.sin(pitch) * target : vy);
                    if (burn <= 0 && step.pitch() == DiveLogic.PITCH_UP) { vy -= .08; vh *= .95; }
                } else {
                    vy = (vy - .08) * .98;
                    vh *= .91;
                }
                x += vh;
                y += vy;
                if (y <= 0 && !glide && t > 0 && dive.phase() != Phase.TAKEOFF) { endGap = away - x; endFall = 0; break; }
                if (y < 0) y = 0;
            }
            if (dive.phase() == Phase.GIVEN_UP) throw new AssertionError("dive from " + away + " given up: " + dive.why());
            check(dive.phase() == Phase.DONE || !Double.isNaN(endGap), "dive to " + away + " ran to its release: " + dive.phase());
            check(Double.isNaN(endGap) || Math.abs(endGap) < 4.5 + endFall, "dive to " + away + " lands within the mace's reach and drift: " + endGap);
        }
    }
}
