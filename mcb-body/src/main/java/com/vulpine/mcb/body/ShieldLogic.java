package com.vulpine.mcb.body;

/**
 * The off-hand shield in a melee fight (pure; the fight reads the world). A shield blocks only once it has been up
 * its block delay (5 ticks), and a raised one slows the body to a fifth, so it is raised when a melee mob will be in
 * reach before a late raise would be up, kept up while that holds, and dropped the tick a strike is ready in reach
 * (the strike comes first) or when nothing is close. A ravager's bite is the exception: it outweighs a strike, so the
 * shield meets it (biteDue) and the strike comes in the opening after, while the ravager recovers or is stunned. A shield an axe disabled counts as none until its cooldown ends.
 * Docs: docs/COMBAT.md, "Shields and armor".
 */
final class ShieldLogic {
    private ShieldLogic() {}

    enum Act { RAISE, LOWER, HOLD, NONE }

    /** Ticks from the raise to a shield that blocks, with one of slack: the block delay is 5. */
    static final int RAISE_TICKS = 6;
    /**
     * The gap (the mob's box to the body's) a melee mob hits across: a mob's attack box is its own grown by about
     * 0.83 blocks; a little more for the tick the hit is judged.
     */
    static final double MOB_REACH = 1.3;
    /** Two of a ravager's bite intervals (20 ticks): braced this long with no bite, it cannot reach, so strike. */
    static final int BRACE_TICKS = 40;

    /** Whether a melee mob `gap` blocks off, closing at `closing` blocks a tick, is in reach before a raise blocks. */
    static boolean threatened(double gap, double closing) {
        return gap - Math.max(0, closing) * RAISE_TICKS <= MOB_REACH;
    }

    /**
     * Whether a ravager in reach is about to bite: not in the 10 ticks after its last bite, nor stunned. Its roar
     * (as the stun ends) hits all round, so it counts. `braced`: ticks spent behind the shield since the last opening.
     */
    static boolean biteDue(int attackTick, int stunnedTick, int roarTick, int braced) {
        return braced < BRACE_TICKS && stunnedTick == 0 && (roarTick > 0 || attackTick == 0);
    }

    /** A vex's thrust, blocks a tick each tick (Vex.VexMoveControl at speed 1). */
    static final double VEX_THRUST = 0.05;

    /**
     * Whether a charging vex `gap` blocks off, closing at `closing` a tick, is on the body before a later raise
     * blocks. It strikes on contact from any side. Only a blow that {@link #outweighs} the strike given up is met.
     */
    static boolean chargeDue(double gap, double closing) {
        return gap <= Math.max(0, closing) * RAISE_TICKS + VEX_THRUST * RAISE_TICKS * (RAISE_TICKS + 1) / 2;
    }

    /** The share of the health left that a blow must cost to be worth the shield: dropping a draw or a swing costs a second. */
    static final double WORTH_SHIELD = .2;

    /** Whether a blow that costs `blow` after armor is worth meeting behind the shield, at `health`. */
    static boolean outweighs(double blow, double health) {
        return blow >= health * WORTH_SHIELD;
    }

    /** Whether a ready strike goes now: not while a bite is due, which the shield meets first. */
    static boolean strikes(boolean ready, boolean biteDue) {
        return ready && !biteDue;
    }

    /**
     * Whether a foe's shield stops a blow from the body: raised, and the body in the half of the world it faces. A mace's
     * smash is stopped like any other blow; only an axe takes the shield down.
     *
     * @param lookX where the foe looks, on the flat, with {@code lookZ}
     * @param toX from the foe to the body, on the flat, with {@code toZ}
     */
    static boolean stops(boolean raised, double lookX, double lookZ, double toX, double toZ) {
        return raised && lookX * toX + lookZ * toZ > 0;
    }

    /**
     * This tick's shield move: `shield` (one in the off hand, not disabled), `blocking` (raised now), `strike` (a
     * swing is ready and in reach this tick), `threatened` (some melee mob is, as threatened() judges it).
     */
    static Act act(boolean shield, boolean blocking, boolean strike, boolean threatened) {
        if (!shield || strike || !threatened) return blocking ? Act.LOWER : Act.NONE;
        return blocking ? Act.HOLD : Act.RAISE;
    }
}
