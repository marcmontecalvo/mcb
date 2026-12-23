package com.vulpine.mcb.body;

import java.util.List;

/**
 * Stepping out of an evoker's fangs (pure; the fight reads the world). A far evoker sends 16 of them down a line at the
 * body, 1.25 blocks apart, and each bites 9 ticks or more after it shows: 6 damage (9 on hard) that no armor or shield
 * lowers, to whatever is in its box then. That is time enough to walk off the line, so a player sidesteps.
 * Docs: docs/COMBAT.md, "Shields and armor".
 */
final class FangLogic {
    private FangLogic() {}

    /** The eight headings, as EscapeLogic's. */
    static final int[] DX = EscapeLogic.DX, DZ = EscapeLogic.DZ;
    /** Half the fang's box (0.25), what its bite reaches past it (0.2) and half the body (0.3), with a little to spare. */
    static final double BITE = 0.25 + 0.2 + 0.3 + 0.1;
    /** How far along a heading the step is judged: off the line and clear. */
    static final double STEP = 1.2;

    /** Whether a fang ({x, z} from the body) would bite the body where it stands. */
    static boolean bites(List<double[]> fangs) {
        for (var f : fangs) if (Math.abs(f[0]) < BITE && Math.abs(f[1]) < BITE) return true;
        return false;
    }

    /** The open heading that ends farthest from every fang, `held` (the one it is on, or -1) kept while it does get clear; -1: none is open. */
    static int way(List<double[]> fangs, boolean[] open, int held) {
        if (held >= 0 && open[held] && room(fangs, held) >= BITE) return held;
        int best = -1;
        for (int i = 0; i < DX.length; i++)
            if (open[i] && (best < 0 || room(fangs, i) > room(fangs, best) + 1e-9)) best = i;
        return best;
    }

    private static double room(List<double[]> fangs, int way) {
        double n = Math.hypot(DX[way], DZ[way]), x = DX[way] / n * STEP, z = DZ[way] / n * STEP, room = Double.MAX_VALUE;
        for (var f : fangs) room = Math.min(room, Math.max(Math.abs(f[0] - x), Math.abs(f[1] - z)));
        return room;
    }
}