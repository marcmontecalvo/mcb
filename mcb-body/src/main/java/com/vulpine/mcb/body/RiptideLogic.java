package com.vulpine.mcb.body;

/**
 * The Riptide launch a player does from water: hold the trident, look straight up, charge it the least the game asks
 * for, let go and ride the spin up; then take the mace out for the smash on the way down. Pure: the body hands it what
 * it sees each tick and it says what to do ({@link Step}). Rise heights per level are {@code Weapons.riptidePeak}.
 */
final class RiptideLogic {
    private RiptideLogic() {}

    static final String TRIDENT = "minecraft:trident";
    static final float PITCH_UP = -90f;
    /** Ticks of charge held before the release (the game's own least is 10; the use starts a tick after the pick-up). */
    static final int CHARGE = 12;
    /** Ticks after the release the spin may take to show before the throw is called refused. */
    static final int SPIN_WAIT = 5;
    /** The launch's whole allowance, from the pick-up to the end of the rise. */
    static final int TIMEOUT = 200;

    /** Why a launch cannot start, or null when it can. */
    static String refuse(boolean hasTrident, int riptideLevel, boolean wet) {
        if (!hasTrident) return "no_trident";
        if (riptideLevel <= 0) return "no_riptide";
        if (!wet) return "not_wet";
        return null;
    }

    enum Phase { CHARGE, SPIN, RISE, DONE, GIVEN_UP }

    /** What the body sees: in water or rain, the trident in hand, the item in use, the spin attack on, vertical speed. */
    record View(boolean wet, boolean holding, boolean using, boolean spinning, double vy) {}

    /** What to do this tick. */
    record Step(boolean select, boolean use, boolean release, boolean mace, float pitch) {
        static final Step WAIT = new Step(false, false, false, false, Float.NaN);
    }

    static final class Launch {
        private Phase phase = Phase.CHARGE;
        private String why = "";
        private int ticks, charged, spinWait;
        private boolean spun;

        Phase phase() { return phase; }
        String why() { return why; }

        private Step giveUp(String reason) {
            phase = Phase.GIVEN_UP;
            why = reason;
            return Step.WAIT;
        }

        Step next(View view) {
            if (phase == Phase.DONE || phase == Phase.GIVEN_UP) return Step.WAIT;
            if (++ticks > TIMEOUT) return giveUp("launch_late");
            switch (phase) {
                case CHARGE -> {
                    if (!view.wet()) return giveUp("not_wet");
                    if (!view.holding()) return new Step(true, false, false, false, PITCH_UP);
                    charged++;
                    if (charged > CHARGE) {
                        phase = Phase.SPIN;
                        return new Step(false, false, true, false, PITCH_UP);
                    }
                    return new Step(false, charged == 1, false, false, PITCH_UP);
                }
                case SPIN -> {
                    if (view.spinning()) { spun = true; return Step.WAIT; }
                    if (spun) {
                        phase = Phase.RISE;
                        return new Step(false, false, false, true, Float.NaN);
                    }
                    if (++spinWait > SPIN_WAIT) return giveUp("no_launch");
                    return Step.WAIT;
                }
                case RISE -> {
                    if (view.vy() <= 0) phase = Phase.DONE;
                    return new Step(false, false, false, true, Float.NaN);
                }
                default -> { return Step.WAIT; }
            }
        }
    }
}
