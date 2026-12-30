package com.vulpine.mcb.body;

/**
 * Closes in on a far foe with a Riptide trident while a fight goes on: draws when some throw would hit ({@link Surge}), looks
 * again when the trident is drawn, lets go, and leaves the body alone until it has struck or the spin is over. Between
 * these the fight has the body: {@link #tick} says which.
 */
public final class Surger {
    /** Ticks between two looks for a throw, and after a surge or a draw let go before the next. */
    static final int LOOK_EVERY = 5, REST = 20;
    /** Ticks a drawn trident waits for a throw that hits, and those the game may take to start the use or the spin. */
    static final int PATIENCE = 10, STARTS = 3;
    private static final int LONGEST_SPIN = 22;

    /** What the body does for it. */
    public interface Hands extends TideMotor.Hands {
        /** Turns the look there at once, degrees, down is more. */
        void look(double yaw, double pitch);
    }

    private enum State { REST, DRAW, FLY }

    private State state = State.REST;
    private int left, ticks, surges;

    /** Whether the body is in the air on a throw. */
    public boolean flying() { return state == State.FLY; }

    /** Throws let go so far. */
    public int surges() { return surges; }

    /**
     * One tick.
     *
     * @param may      whether the fight would have the body close in on this foe now, and it is in water or rain
     * @param spinning whether the game has the body in its spin
     * @return whether the surge has the body this tick
     */
    public boolean tick(RouteGeometry geometry, Surge.From from, Surge.Foe foe, int level, boolean may, boolean spinning, Hands hands) {
        ticks++;
        return switch (state) {
            case REST -> may && level > 0 && begin(geometry, from, foe, level, hands);
            case DRAW -> draw(geometry, from, foe, level, may, hands);
            case FLY -> {
                if (spinning ? ticks <= LONGEST_SPIN : ticks <= STARTS) yield true;
                rest(REST);
                yield false;
            }
        };
    }

    /** Lets go of a trident being drawn; a throw in the air goes on by itself. */
    public void stop(Hands hands) {
        if (state == State.DRAW) hands.lower();
        rest(REST);
    }

    private boolean begin(RouteGeometry geometry, Surge.From from, Surge.Foe foe, int level, Hands hands) {
        if (--left > 0) return false;
        left = LOOK_EVERY;
        var it = Surge.plan(geometry, from, foe, level);
        if (it == null || !clear(foe, hands) || !hands.draw()) return false;
        enter(State.DRAW);
        hands.look(yaw(foe), it.pitch());
        return true;
    }

    private boolean draw(RouteGeometry geometry, Surge.From from, Surge.Foe foe, int level, boolean may, Hands hands) {
        int drawn = hands.drawn();
        if (!may || foe.gap() < Surge.NEAR || drawn == 0 && ticks > STARTS || ticks > STARTS + Surge.DRAW + PATIENCE) {
            stop(hands);
            return false;
        }
        if (drawn < Surge.DRAW) return true;
        var it = Surge.plan(geometry, from, foe, level);
        if (it == null || !clear(foe, hands)) return true;
        hands.look(yaw(foe), it.pitch());
        if (!hands.loose()) {
            stop(hands);
            return false;
        }
        surges++;
        enter(State.FLY);
        return true;
    }

    /** Nobody stands between the body and the foe. */
    private static boolean clear(Surge.Foe foe, Hands hands) {
        return hands.clear(yaw(foe), foe.gap());
    }

    private static double yaw(Surge.Foe foe) { return Math.toDegrees(Math.atan2(-foe.ux(), foe.uz())); }

    private void enter(State next) {
        state = next;
        ticks = 0;
    }

    private void rest(int ticksOff) {
        enter(State.REST);
        left = ticksOff;
    }
}
