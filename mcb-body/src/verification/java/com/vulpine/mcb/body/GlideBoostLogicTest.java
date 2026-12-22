package com.vulpine.mcb.body;

import com.vulpine.mcb.body.GlideBoostLogic.Boost;
import com.vulpine.mcb.body.GlideBoostLogic.Phase;
import com.vulpine.mcb.body.GlideBoostLogic.Step;
import com.vulpine.mcb.body.GlideBoostLogic.View;

/**
 * The glide boost's decisions: wings on and open, the climb rocket, then wind charges thrown low and ahead of the glide, one a
 * chain gap apart, never without height under the body, and the loud give-ups.
 */
public final class GlideBoostLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static View view(boolean ground, boolean gliding, boolean worn, int rockets, int charges, double height, double speed, boolean cooldown) {
        return new View(ground, gliding, worn, rockets, charges, height, speed, cooldown, ground || gliding ? 0 : -.1);
    }

    public static void main(String[] args) {
        takeoffWearsJumpsAndLightsTheRocketOnceGliding();
        noThrowBeforeTheGlideHasSpeed();
        aThrowLooksDownAndTheNextTickLooksBack();
        throwsAreAChainGapApart();
        noThrowWithoutHeightUnderTheBody();
        noThrowOnCooldown();
        theChainEndsAfterItsThrows();
        giveUpsAreNamedAndLoud();
        aWholeBoostThrowsEveryChargeOfTheChain();
        System.out.println("GlideBoostLogicTest ok");
    }

    private static void takeoffWearsJumpsAndLightsTheRocketOnceGliding() {
        var boost = new Boost(3);
        Step s = boost.next(view(true, false, false, 2, 3, 0, 0, false));
        check(s.wear() && s.jump(), "wings on and a jump from the ground");
        check(s.pitch() == GlideBoostLogic.TAKEOFF_PITCH, "the takeoff looks up, as the dive's does");
        s = boost.next(view(false, false, true, 2, 3, 2, 0, false));
        check(s.jump() && !s.rocket(), "the wings open on a jump in the air; no rocket before they do");
        s = boost.next(new View(false, false, true, 2, 3, 3, 0, false, .3));
        check(!s.jump(), "no jump press while still rising");
        s = boost.next(view(false, true, true, 2, 3, 4, .1, false));
        check(s.rocket() && !s.jump(), "gliding: the rocket goes");
        s = boost.next(view(false, true, true, 1, 3, 8, .5, false));
        check(!s.rocket(), "one rocket only");
        check(s.pitch() == GlideBoostLogic.CLIMB_PITCH, "the rocket's climb keeps the nose up, it does not level off the next tick");
    }

    private static void noThrowBeforeTheGlideHasSpeed() {
        var boost = glidingBoost();
        Step s = boost.next(view(false, true, true, 1, 3, 30, GlideBoostLogic.MIN_SPEED - .05, false));
        check(!s.throwNow(), "too slow to throw: the burst would fall behind the wearer, not push it");
    }

    private static void aThrowLooksDownAndTheNextTickLooksBack() {
        var boost = glidingBoost();
        Step s = boost.next(view(false, true, true, 1, 3, 30, .9, false));
        check(s.throwNow() && s.selectCharge() && s.pitch() == GlideBoostLogic.THROW_PITCH, "throws looking down: " + s);
        boost.threw();
        s = boost.next(view(false, true, true, 1, 2, 29, .9, true));
        check(!s.throwNow() && s.pitch() == GlideBoostLogic.GLIDE_PITCH, "back to the glide's own look: " + s);
    }

    private static void throwsAreAChainGapApart() {
        var boost = glidingBoost();
        boost.next(view(false, true, true, 1, 3, 30, .9, false));
        boost.threw();
        int ticks = 0;
        while (!boost.next(view(false, true, true, 1, 2, 28, .95, false)).throwNow()) {
            if (++ticks > 100) throw new AssertionError("never threw again");
        }
        check(ticks + 1 == GlideBoostLogic.CHAIN_GAP, "the second throw comes " + GlideBoostLogic.CHAIN_GAP + " ticks after the first: " + ticks);
    }

    private static void noThrowWithoutHeightUnderTheBody() {
        var boost = glidingBoost();
        Step s = boost.next(view(false, true, true, 1, 3, GlideBoostLogic.MIN_HEIGHT - 1, .9, false));
        check(!s.throwNow(), "no throw close to the ground");
    }

    private static void noThrowOnCooldown() {
        var boost = glidingBoost();
        Step s = boost.next(view(false, true, true, 1, 3, 30, .9, true));
        check(!s.throwNow(), "the item is cooling");
    }

    private static void theChainEndsAfterItsThrows() {
        var boost = glidingBoost();
        for (int i = 0; i < 400 && boost.phase() != Phase.DONE; i++) {
            Step s = boost.next(view(false, true, true, 1, 3, 40, .9, false));
            if (s.throwNow()) boost.threw();
        }
        check(boost.phase() == Phase.DONE && boost.thrown() == 3, "three throws, then done: " + boost.phase() + " " + boost.thrown());
    }

    private static void giveUpsAreNamedAndLoud() {
        check(new Boost(3).phase() == Phase.TAKEOFF, "starts in takeoff");
        var noElytra = new Boost(3);
        noElytra.next(view(true, false, false, 1, 3, 0, 0, false));
        // the wings were asked for and never came
        for (int i = 0; i < GlideBoostLogic.TAKEOFF_TICKS + 2 && noElytra.phase() == Phase.TAKEOFF; i++) noElytra.next(view(true, false, false, 1, 3, 0, 0, false));
        check(noElytra.phase() == Phase.GIVEN_UP && "takeoff_late".equals(noElytra.why()), "takeoff capped: " + noElytra.why());
        var noCharge = new Boost(3);
        noCharge.next(view(false, true, true, 1, 0, 30, .9, false));
        check(noCharge.phase() == Phase.GIVEN_UP && "no_wind_charge".equals(noCharge.why()), "no charge: " + noCharge.why());
        var lost = glidingBoost();
        lost.next(view(false, false, true, 1, 3, 30, .9, false));
        for (int i = 0; i < GlideBoostLogic.LOST_TICKS + 2 && lost.phase() != Phase.GIVEN_UP; i++) lost.next(view(false, false, true, 1, 3, 30, .9, false));
        check(lost.phase() == Phase.GIVEN_UP && "glide_lost".equals(lost.why()), "wings closed: " + lost.why());
        var low = glidingBoost();
        for (int i = 0; i < GlideBoostLogic.CLIMB_TICKS + GlideBoostLogic.LOW_TICKS + 5 && low.phase() != Phase.GIVEN_UP; i++) low.next(view(false, true, true, 1, 3, 3, .9, false));
        check(low.phase() == Phase.GIVEN_UP && "too_low".equals(low.why()), "never any height: " + low.why());
    }

    private static void aWholeBoostThrowsEveryChargeOfTheChain() {
        var boost = new Boost(3);
        boolean ground = true, gliding = false;
        int rockets = 1, charges = 3, thrown = 0;
        double height = 0, speed = 0;
        for (int tick = 0; tick < 600 && boost.phase() != Phase.DONE && boost.phase() != Phase.GIVEN_UP; tick++) {
            Step s = boost.next(view(ground, gliding, true, rockets, charges, height, speed, false));
            if (s.jump() && ground) { ground = false; height = 1; }
            else if (s.jump() && !gliding) { gliding = true; }
            if (s.rocket()) { rockets--; height += 40; speed = 1; }
            if (gliding) speed = Math.min(1.2, speed + .05);
            if (s.throwNow()) { charges--; thrown++; boost.threw(); }
        }
        check(boost.phase() == Phase.DONE && thrown == 3, "a whole boost: " + boost.phase() + " " + boost.why() + " thrown " + thrown);
    }

    private static Boost glidingBoost() {
        var boost = new Boost(3);
        boost.next(view(false, true, true, 1, 3, 20, .1, false));  // the rocket goes
        return boost;
    }
}
