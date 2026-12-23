package com.vulpine.mcb.body;

/** The sleep op's rules (pure, checked by SleepLogicTest). */
final class SleepLogic {
    private SleepLogic() {}

    /** Why a bed is not lain down in, before the game is asked: null to go on. */
    static String refuse(boolean blowsUp, boolean occupied) {
        if (blowsUp) return "would_explode";
        return occupied ? "occupied" : null;
    }

    /** Null while it sleeps; {@code done} once up by day, {@code woken} once up while it is still time to sleep. */
    static String step(boolean asleep, boolean stillBedtime) {
        if (asleep) return null;
        return stillBedtime ? "woken" : "done";
    }
}
