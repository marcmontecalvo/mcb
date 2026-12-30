package com.vulpine.mcb.body;

import com.vulpine.mcb.body.ShieldLogic.Act;

public final class ShieldLogicTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) {
        // a melee mob is a threat once the gap to its reach closes within the shield's raise time
        check(ShieldLogic.threatened(1.0, 0), "inside its reach");
        check(!ShieldLogic.threatened(3.0, 0), "standing off, still");
        check(ShieldLogic.threatened(3.0, 0.3), "walking in at 0.3 a tick: there before a late shield is up");
        check(!ShieldLogic.threatened(3.0, -0.3), "backing away");
        check(!ShieldLogic.threatened(6.0, 0.3), "far, even closing");

        // a raised shield stops every blow from the half of the world it faces, and none from behind it
        check(ShieldLogic.stops(true, 0, 1, 0, 5), "held up at the body");
        check(ShieldLogic.stops(true, 0, 1, 3, 3), "and off to the side");
        check(!ShieldLogic.stops(true, 0, 1, 0, -5), "turned away from it");
        check(!ShieldLogic.stops(false, 0, 1, 0, 5), "down");

        // no shield (or one an axe disabled): a raised one comes down, nothing else
        check(ShieldLogic.act(false, true, false, true) == Act.LOWER, "no shield, blocking: lower");
        check(ShieldLogic.act(false, false, false, true) == Act.NONE, "no shield: nothing");
        // a strike ready in reach comes first: the shield drops for it
        check(ShieldLogic.act(true, true, true, true) == Act.LOWER, "strike: lower");
        check(ShieldLogic.act(true, false, true, true) == Act.NONE, "strike, not blocking: nothing");
        // threatened and not striking: raise, then keep it up
        check(ShieldLogic.act(true, false, false, true) == Act.RAISE, "threat: raise");
        check(ShieldLogic.act(true, true, false, true) == Act.HOLD, "threat: hold");
        // no threat: the shield comes down (blocking walks at a fifth of the speed)
        check(ShieldLogic.act(true, true, false, false) == Act.LOWER, "clear: lower");
        check(ShieldLogic.act(true, false, false, false) == Act.NONE, "clear: nothing");
        // a vex's charge is met only where its blow hurts: 1.5 a hit through netherite with Protection IV, 6 and more
        // through iron. A draw or a swing dropped for the first is a dead evoker's worth of time given away.
        check(!ShieldLogic.outweighs(1.5, 20), "a scratch");
        check(ShieldLogic.outweighs(6, 20), "a real blow");
        check(!ShieldLogic.outweighs(1.5, 10), "a scratch at half health: strike on");
        check(ShieldLogic.outweighs(1.5, 5), "a scratch counts at low health");
        // a ravager's bite is due from the end of its last one's recovery: the shield is met with it, not a strike
        check(ShieldLogic.biteDue(0, 0, 0, 0), "ready to bite");
        check(!ShieldLogic.biteDue(10, 0, 0, 0), "just bit: the opening");
        check(!ShieldLogic.biteDue(0, 40, 0, 0), "stunned: the opening");
        check(ShieldLogic.biteDue(0, 0, 20, 0), "its roar after a stun hits all round: behind the shield");
        check(!ShieldLogic.biteDue(0, 0, 0, ShieldLogic.BRACE_TICKS), "two bites' time and none came: it cannot reach, strike");
        check(ShieldLogic.act(true, true, ShieldLogic.strikes(true, true), true) == Act.HOLD, "charged, bite due: hold");
        check(ShieldLogic.act(true, false, ShieldLogic.strikes(true, true), true) == Act.RAISE, "charged, bite due: raise");
        check(ShieldLogic.act(true, true, ShieldLogic.strikes(true, false), true) == Act.LOWER, "charged, no bite due: strike");
        // a vex on its charge strikes on contact: it is met while a raise still has time to block
        check(ShieldLogic.chargeDue(0.2, 0), "a vex at the body");
        check(ShieldLogic.chargeDue(1.0, 0), "setting off a block away: it gathers speed on the way");
        check(ShieldLogic.chargeDue(3.0, 0.4), "at 0.4 a tick from 3 blocks: there before a late shield is up");
        check(!ShieldLogic.chargeDue(6.0, 0.4), "far off: time for a strike yet");
        check(!ShieldLogic.chargeDue(3.0, -0.3), "swinging round, heading away");
        System.out.println("ShieldLogicTest ok");
    }
}
