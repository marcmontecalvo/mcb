package com.vulpine.mcb.core.sim.physics;

/** What a body holds for one tick, as the mod's motors hand it to the live player. turn is a yaw delta in degrees. */
public record Controls(double forward, double turn, boolean jump, boolean sprint, boolean sneak) {
    public static final Controls STOP = new Controls(0, 0, false, false, false);

    public Controls withForward(double f) {
        return new Controls(f, turn, jump, sprint, sneak);
    }

    public Controls withTurn(double degrees) {
        return new Controls(forward, degrees, jump, sprint, sneak);
    }

    public Controls withJump(boolean held) {
        return new Controls(forward, turn, held, sprint, sneak);
    }

    public Controls withSprint(boolean held) {
        return new Controls(forward, turn, jump, held, sneak);
    }

    public Controls withSneak(boolean held) {
        return new Controls(forward, turn, jump, sprint, held);
    }
}
