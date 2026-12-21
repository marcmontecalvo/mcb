package com.vulpine.mcb.body;

import com.vulpine.mcb.core.combat.WindLift.Method;

/**
 * The wind-charge launch (pure, checked by WindLogicTest): the body looks straight down and throws a wind charge at its
 * own feet; the burst carries it up (docs/design/COMBAT_ABILITIES_2026-12-18.md section 3.2). By the method: STAND
 * throws from the ground; JUMP and SPRINT_JUMP jump first and throw at the top of the jump, so the whole rise on top of
 * the jump is the burst's and the figure measured for the table is repeatable. A charge is thrown only once its item
 * cooldown is over.
 */
final class WindLogic {
    private WindLogic() {}

    /** Straight down: the thrown charge bursts under the feet. */
    static final float PITCH_DOWN = 90f;
    /** The jump has turned (vertical speed per tick at most this) when the charge goes. */
    static final double APEX_VY = 0.1;
    /** Ticks the body may take to get its launch off the ground (the cooldown of a charge just thrown is under 2 s); past it the smash is given up, loudly. */
    static final int LAUNCH_WAIT = 60;
    /** Ticks the body may walk to reach the launch gap before the smash is given up, loudly. */
    static final int CLOSE_IN_WALK = 300;
    /** The launch starts with the target this near on the flat: the body comes down on it after a rise and a fall of about this drift. */
    static final double LAUNCH_GAP = 3.0;
    /** The item a launch throws. */
    static final String CHARGE = "minecraft:wind_charge";

    /**
     * @param method how the body gets its launch off the ground
     * @param onGround the body stands on something
     * @param vy the body's vertical velocity, per tick
     * @param holdingCharge a wind charge is in the main hand
     * @param onCooldown the charge item is cooling down from the last throw
     */
    record View(Method method, boolean onGround, double vy, boolean holdingCharge, boolean onCooldown) {}

    /**
     * @param selectCharge take the charge into the main hand
     * @param jump press jump (from the ground, only once a throw would go)
     * @param throwNow use the item now
     * The body always looks straight down while it launches.
     */
    record Step(boolean selectCharge, boolean jump, boolean throwNow) {}

    /** The next input of the launch. */
    static Step decide(View v) {
        if (!v.holdingCharge()) return new Step(true, false, false);
        if (v.onGround()) {
            if (v.onCooldown()) return new Step(false, false, false);
            return v.method() == Method.STAND ? new Step(false, false, true) : new Step(false, true, false);
        }
        boolean top = v.vy() <= APEX_VY && v.method() != Method.STAND;
        return new Step(false, false, top && !v.onCooldown());
    }
}
