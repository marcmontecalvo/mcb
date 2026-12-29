package com.vulpine.mcb.body;

/**
 * Whether a body flies to a far place or walks: what the flight takes against what the way on foot would, and whether its
 * wings, rockets and the sky over it are up to it. The prices are the ones flights took in the simulator
 * ({@code GlideMotorTest}): .72 ticks a block on the way and a rocket every 330 blocks, two more over hills.
 */
public final class FlightPlanner {
    /** What the body has to fly with: the uses its elytra has left, worn or carried, and the plain rockets it may spend. */
    public record Wings(int uses, int rockets) {
        public static final Wings NONE = new Wings(0, 0);
    }

    /**
     * The verdict: fly, with what it is expected to take, or why not.
     *
     * @param rockets how many the flight may need
     * @param ticks what it takes, with the price of the rockets
     * @param why "" to fly; near, no_elytra, elytra_worn_out, few_rockets, dearer or no_sky
     */
    public record Choice(int rockets, double ticks, String why) {
        public boolean fly() { return why.isEmpty(); }
    }

    /** Nobody puts wings on for less than this many blocks. */
    public static final double NEAREST = 128;
    /** What a block costs in the air, and on foot as the crow flies: a sprint, with nothing in the way. */
    static final double AIR_TICKS = .75, FOOT_TICKS = 3.56;
    /** Getting off the ground and floating down in rough country. */
    static final double SET_OUT_TICKS = 160;
    /** What a rocket is worth, in ticks. */
    static final double ROCKET_TICKS = 40;
    private static final double BLOCKS_A_ROCKET = 330;
    private static final int SPARE_ROCKETS = 2;
    /** A glide wears the elytra once a second; this much is left over, for a pair that breaks lets the body fall. */
    private static final int TICKS_A_USE = 20, SPARE_USES = 20;

    private FlightPlanner() { }

    /** Decides for a body standing at (x, y, z). */
    public static Choice choose(double x, double y, double z, RouteMotor.Point goal, Wings wings, Skyline sky) {
        double far = Math.hypot(goal.x() + .5 - x, goal.z() + .5 - z);
        if (far < NEAREST) return new Choice(0, 0, "near");
        int rockets = SPARE_ROCKETS + (int) Math.ceil(far / BLOCKS_A_ROCKET);
        double air = SET_OUT_TICKS + AIR_TICKS * far, ticks = air + ROCKET_TICKS * rockets;
        return new Choice(rockets, ticks, why(x, y, z, goal, wings, sky, far, rockets, air, ticks));
    }

    private static String why(double x, double y, double z, RouteMotor.Point goal, Wings wings, Skyline sky, double far, int rockets,
                              double air, double ticks) {
        if (wings.uses() <= 0) return "no_elytra";
        if (wings.uses() < air / TICKS_A_USE + SPARE_USES) return "elytra_worn_out";
        if (wings.rockets() < rockets) return "few_rockets";
        if (ticks >= FOOT_TICKS * far) return "dearer";
        if (sky.top((int) Math.floor(x), (int) Math.floor(z)) == Skyline.UNKNOWN) return "no_sky";
        return GlideMotor.launch(x, y, z, goal, sky) == null ? "no_sky" : "";
    }
}
