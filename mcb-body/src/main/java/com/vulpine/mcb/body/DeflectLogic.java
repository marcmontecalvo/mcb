package com.vulpine.mcb.body;

/**
 * Hitting a ghast's fireball back (pure; {@link Fireballs} reads the game). A hit fireball flies the way whoever hit it
 * looks (ProjectileDeflection.AIM_DEFLECT), at 1 block a tick and faster, straight and with no drop, and one that comes
 * back kills the ghast outright. So the body looks at where the ghast will be and swings the moment the fireball is
 * under that look and in reach; coming from the ghast, it nearly always is.
 * Docs: docs/COMBAT.md, "Ghasts".
 */
final class DeflectLogic {
    private DeflectLogic() {}

    /** A ghast that has been out of sight this long is not waited for. */
    static final int OUT_OF_SIGHT_TICKS = 100;
    /** The speed a hit gives the fireball, what each tick adds and keeps (AbstractHurtingProjectile). */
    static final double SPEED = 1, PUSH = .1, KEEPS = .95;
    /** A ghast further than this in flight ticks has long drifted elsewhere: no lead is reckoned past it. */
    private static final int MAX_FLIGHT = 60;

    record Look(double x, double y, double z) {
        float yaw() { return (float) Math.toDegrees(Math.atan2(-x, z)); }

        float pitch() { return (float) Math.toDegrees(-Math.atan2(y, Math.hypot(x, z))); }
    }

    /** Ticks a fireball sent back takes for this many blocks. */
    static int flight(double blocks) {
        double speed = SPEED, gone = 0;
        int ticks = 0;
        while (gone < blocks && ticks < MAX_FLIGHT) {
            speed = (speed + PUSH) * KEEPS;
            gone += speed;
            ticks++;
        }
        return ticks;
    }

    /**
     * Where to look to send the fireball back, or null while it is out of reach or on its way past. All relative to the eye.
     *
     * @param ball the middle of the fireball {x, y, z}
     * @param half half the size of the box a look has to meet
     * @param moves how it moves, blocks a tick
     * @param reach how far the body's hand reaches
     * @param ghast the middle of who shot it, or null when that is gone
     * @param drift how the ghast moves, blocks a tick
     */
    static Look back(double[] ball, double half, double[] moves, double reach, double[] ghast, double[] drift) {
        if (dot(ball, moves) >= 0) return null;  // leaving, or hanging still
        if (ghast != null) {
            double ticks = flight(Math.sqrt(dot(ghast, ghast)));
            var at = unit(ghast[0] + drift[0] * ticks, ghast[1] + drift[1] * ticks, ghast[2] + drift[2] * ticks);
            if (at != null && meets(at, ball, half, reach)) return at;
        }
        // from where it came, else just away: the blast is what it must not get here
        var whence = unit(-moves[0], -moves[1], -moves[2]);
        if (whence != null && meets(whence, ball, half, reach)) return whence;
        var straight = unit(ball[0], ball[1], ball[2]);
        return straight != null && meets(straight, ball, half, reach) ? straight : null;
    }

    /** Whether a look from the eye meets the box within reach. */
    static boolean meets(Look look, double[] middle, double half, double reach) {
        double in = 0, out = reach;
        double[] way = {look.x(), look.y(), look.z()};
        for (int i = 0; i < 3; i++) {
            double low = middle[i] - half, high = middle[i] + half;
            if (Math.abs(way[i]) < 1e-9) {
                if (low > 0 || high < 0) return false;
                continue;
            }
            double a = low / way[i], b = high / way[i];
            in = Math.max(in, Math.min(a, b));
            out = Math.min(out, Math.max(a, b));
        }
        return in <= out;
    }

    private static Look unit(double x, double y, double z) {
        double n = Math.sqrt(x * x + y * y + z * z);
        return n < 1e-6 ? null : new Look(x / n, y / n, z / n);
    }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
}
