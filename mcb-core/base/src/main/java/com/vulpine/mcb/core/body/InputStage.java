package com.vulpine.mcb.core.body;

/**
 * The vanilla client's input stage ({@code LocalPlayer.modifyInput} and the sprint rules of {@code aiStep}), which a
 * server-side body skips because it has no client. A real player's keys pass through it before any movement code sees them;
 * the body's keys must pass through the same numbers, or it walks, sneaks and sprints where a player could not.
 * Pure arithmetic with no game types, so the mod's body and the simulator share one copy (formulas: docs/MOVEMENT_RULES.md).
 */
public final class InputStage {
    private InputStage() {}

    /** Attribute minecraft:sneaking_speed base value. */
    public static final double SNEAK_BASE = .3;
    /** Swift Sneak adds this much to the sneaking speed per level (leggings, levels 1 to 3); the attribute is clamped to 0..1. */
    public static final float SWIFT_SNEAK_PER_LEVEL = .15f;
    /** Every key press is scaled by this (the client's 0.98). */
    public static final double KEY = .98f;
    /** Using most items (eating, drawing a bow, blocking) scales the keys by this unless the body rides ({@link Use}). */
    public static final double USING = .2f;

    /**
     * What the item in use does to the walk, the game's {@code UseEffects} component: the keys' scale, and whether the
     * body may sprint. A spear held out for its charge does neither; everything without the component is {@link #SLOW}.
     */
    public record Use(double speed, boolean sprints) {
        /** No item in use. */
        public static final Use NONE = new Use(1, true);
        /** The game's default. */
        public static final Use SLOW = new Use(USING, false);
    }
    /** Sprinting needs more food than this (hunger 6, three drumsticks). */
    public static final int SPRINT_FOOD = 6;
    /** A forward key must reach this to start or keep a sprint (the 0.98 press passes, a sneaking one does not). */
    public static final double SPRINT_IMPULSE = .8;
    /** Every tick a body sinks this much more while sneaking in water (LocalPlayer's goDownInWater). */
    public static final double WATER_DOWN = .04;

    /** What the body holds and what it stands in. forward and strafe are keys, -1 to 1; sneakSpeed is the sneaking-speed attribute. */
    public record State(double forward, double strafe, boolean sneak, boolean sprintHeld, boolean crawling,
                        Use use, boolean riding, double sneakSpeed, int food, boolean blind, boolean gliding,
                        boolean inWater, boolean underWater, boolean sprinting, boolean wallHit, boolean swimming) {
        /** A state with an ordinary item in use, or none. */
        public State(double forward, double strafe, boolean sneak, boolean sprintHeld, boolean crawling, boolean using,
                     boolean riding, double sneakSpeed, int food, boolean blind, boolean gliding, boolean inWater,
                     boolean underWater, boolean sprinting, boolean wallHit, boolean swimming) {
            this(forward, strafe, sneak, sprintHeld, crawling, using ? Use.SLOW : Use.NONE, riding, sneakSpeed, food, blind,
                    gliding, inWater, underWater, sprinting, wallHit, swimming);
        }
        /** A state of a body that is not swimming. */
        public State(double forward, double strafe, boolean sneak, boolean sprintHeld, boolean crawling, boolean using,
                     boolean riding, double sneakSpeed, int food, boolean blind, boolean gliding, boolean inWater,
                     boolean underWater, boolean sprinting, boolean wallHit) {
            this(forward, strafe, sneak, sprintHeld, crawling, using, riding, sneakSpeed, food, blind, gliding, inWater,
                    underWater, sprinting, wallHit, false);
        }
    }

    /** The move vector the movement code gets (forward, strafe) and whether the body sprints this tick. */
    public record Result(double forward, double strafe, boolean sprint) {}

    /** The sneaking-speed attribute under {@code swiftSneakLevel}. */
    public static double sneakSpeed(int swiftSneakLevel) {
        // the enchantment's amount is a float (base plus per level above one), added onto the attribute's double base
        float amount = swiftSneakLevel > 0 ? SWIFT_SNEAK_PER_LEVEL + SWIFT_SNEAK_PER_LEVEL * (swiftSneakLevel - 1) : 0;
        return Math.clamp(SNEAK_BASE + amount, 0, 1);
    }

    /**
     * Whether a held jump key is kept down for the server, as a player's is: off the ground, and in water, lava or on a
     * ladder, where it lifts the body (LivingEntity.aiStep and travel). On dry ground the body jumps once.
     */
    public static boolean holdsJump(boolean onGround, boolean inWater, boolean inLava, boolean onClimbable) {
        return !onGround || inWater || inLava || onClimbable;
    }

    /** Whether this tick's jump key asks for the wings: pressed anew in the air, not on a ladder (LocalPlayer.aiStep). */
    public static boolean opensWings(boolean jump, boolean heldBefore, boolean onGround, boolean onClimbable) {
        return jump && !heldBefore && !onGround && !onClimbable;
    }

    /** Whether the body crawls or crouches, which slows its keys (LocalPlayer.isMovingSlowly). */
    public static boolean slow(boolean sneak, boolean crawling) { return sneak || crawling; }

    /**
     * The keys to hand a body whose movement the server runs ({@code LivingEntity.applyInput} scales xxa and zza by
     * {@link #KEY} again): the stage's result already carries the client's {@link #KEY}, so it goes in divided by it
     * and the body moves by exactly the stage's vector.
     */
    public static Result beforeServerScale(Result r) {
        return new Result(r.forward() / KEY, r.strafe() / KEY, r.sprint());
    }

    public static Result apply(State s) {
        double f = Math.clamp(s.forward(), -1, 1), l = Math.clamp(s.strafe(), -1, 1);
        boolean slow = slow(s.sneak(), s.crawling());
        // the client's Vec2: every step is rounded to a float
        float scale = (float) KEY;
        if (!s.riding()) scale *= (float) s.use().speed();
        if (slow) scale *= (float) s.sneakSpeed();
        float vf = (float) f * scale, vl = (float) l * scale;
        float vlen = (float) Math.sqrt(vf * vf + vl * vl);
        if (vlen > 0) {
            // Square movement (modifyInputSpeedForSquareMovement): the vector may reach out to the edge of the unit
            // square in its direction, so a sneaking diagonal keeps the length of its two parts.
            float uf = vf * (1 / vlen), ul = vl * (1 / vlen);
            float a = Math.abs(uf), b = Math.abs(ul);
            float ratio = b > a ? a / b : b / a;
            float g = Math.min(vlen, (float) Math.sqrt(1 + ratio * ratio));
            vf = uf * g;
            vl = ul * g;
        }
        return new Result(vf, vl, sprint(s, f));
    }

    /**
     * Whether the body sprints this tick. It may start with the sprint key, a forward press of at least {@link #SPRINT_IMPULSE},
     * enough food, no item in use that stops it, no blindness, no glide and no slowing; it stops when the press fades, the food runs
     * low, it hits a wall head-on, or it wades (in water without being under it).
     */
    public static boolean sprint(State s, double forwardKey) {
        // the press the client tests is the keyed one, scaled and slowed like the move vector
        double press = Math.abs(forwardKey) > 1e-7 ? Math.max(0, forwardKey) * KEY * (slow(s.sneak(), s.crawling()) ? s.sneakSpeed() : 1) * (s.riding() ? 1 : s.use().speed()) : 0;
        boolean pressing = press >= SPRINT_IMPULSE;
        boolean fed = s.riding() || s.food() > SPRINT_FOOD;
        boolean slow = slow(s.sneak(), s.crawling());
        if (s.sprinting()) {
            if (!s.sprintHeld() || !pressing || !fed || s.blind()) return false;
            // a swimming body (a sprint that began under water) keeps it to the surface and into a bank's wall
            // (LocalPlayer.shouldStopSwimSprinting); a runner stops on a wall or in shallow water (shouldStopRunSprinting)
            if (s.swimming()) return s.inWater();
            if (s.wallHit()) return false;
            if (s.inWater() && !s.underWater()) return false;
            return s.use().sprints();
        }
        // LocalPlayer.canStartSprinting: gliding and a sneak or crawl only stop a start above the water
        return s.sprintHeld() && pressing && fed && s.use().sprints() && !s.blind() && (!s.gliding() || s.underWater())
                && (!slow || s.underWater()) && !(s.inWater() && !s.underWater());
    }
}
