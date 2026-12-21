package com.vulpine.mcb.core.sim.physics;

/**
 * What a body holds for one tick, as the mod's motors hand it to the live player. {@code turn} is a yaw delta and
 * {@code tilt} a pitch delta (positive looks down), both in degrees; {@code strafe} is the sideways key (+1 left).
 */
public record Controls(double forward, double turn, boolean jump, boolean sprint, boolean sneak, double strafe, double tilt) {
    public static final Controls STOP = new Controls(0, 0, false, false, false);

    /** Controls without a strafe or a look tilt. */
    public Controls(double forward, double turn, boolean jump, boolean sprint, boolean sneak) {
        this(forward, turn, jump, sprint, sneak, 0, 0);
    }

    public Controls withForward(double f) {
        return new Controls(f, turn, jump, sprint, sneak, strafe, tilt);
    }

    public Controls withTurn(double degrees) {
        return new Controls(forward, degrees, jump, sprint, sneak, strafe, tilt);
    }

    public Controls withJump(boolean held) {
        return new Controls(forward, turn, held, sprint, sneak, strafe, tilt);
    }

    public Controls withSprint(boolean held) {
        return new Controls(forward, turn, jump, held, sneak, strafe, tilt);
    }

    public Controls withSneak(boolean held) {
        return new Controls(forward, turn, jump, sprint, held, strafe, tilt);
    }

    public Controls withStrafe(double s) {
        return new Controls(forward, turn, jump, sprint, sneak, s, tilt);
    }

    public Controls withTilt(double degrees) {
        return new Controls(forward, turn, jump, sprint, sneak, strafe, degrees);
    }
}
