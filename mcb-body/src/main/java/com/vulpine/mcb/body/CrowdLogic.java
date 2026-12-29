package com.vulpine.mcb.body;

import java.util.List;

/**
 * Several hand-to-hand mobs at once: a duel with one of them (a crit, a step back, the next crit) leaves the others
 * free to close round the body and hit it from every side. A player with a Sweeping Edge sword backs away from them all
 * while the sword charges, so they follow in a bunch on one side, and sweeps the bunch when it comes in reach: every one
 * of them is hurt and knocked back at once. Pure rules; {@link BodyEntity.FightTask} carries them out.
 * Docs: docs/COMBAT.md, "A crowd".
 */
final class CrowdLogic {
    private CrowdLogic() {}

    /** Mobs that fight hand to hand within {@link #NEAR}: this many make a crowd. */
    static final int ENTER = 2;
    static final double NEAR = 5;
    /** One that began goes on until fewer than {@link #ENTER} are within this, so it does not flip as they are knocked back. */
    static final double KEEP = 7;
    /** Cells looked at along a heading. */
    static final int ROOM = 5;
    /** What a heading with no room beyond its first cell costs, in the units of the field (one mob a block and a half off). */
    static final double WALLED = .45;
    /** Blocks of travel a heading is judged at. */
    static final double LOOKAHEAD = 2;
    /** The heading held is favoured by this, so the body does not jitter between two. */
    static final double STAY = .85;

    /** Whether the body fights a crowd: the pressing mobs' distances from it, and whether it did a tick ago. */
    static boolean crowd(List<Double> distances, boolean before) {
        double within = before ? KEEP : NEAR;
        return distances.stream().filter(d -> d <= within).count() >= ENTER;
    }

    /**
     * The heading (0..7, {@link EscapeLogic#DX}) to back off along while the sword charges: away from the crowd, towards
     * room, since a body backed into a corner is hit by all of them. -1: no way is open.
     *
     * @param mobs {x, z} of every mob that fights hand to hand
     * @param room open cells along each heading, 0 for one the next step of which is not safe
     */
    static int back(double x, double z, List<double[]> mobs, int[] room, int current) {
        int best = -1;
        double least = Double.POSITIVE_INFINITY;
        for (int h = 0; h < room.length; h++) {
            if (room[h] <= 0) continue;
            double norm = LOOKAHEAD / Math.hypot(EscapeLogic.DX[h], EscapeLogic.DZ[h]);
            double px = x + EscapeLogic.DX[h] * norm, pz = z + EscapeLogic.DZ[h] * norm, field = 0;
            for (var m : mobs) {
                double d = Math.max(.5, Math.hypot(m[0] - px, m[1] - pz));
                field += 1 / (d * d);
            }
            field += WALLED * (ROOM - Math.min(ROOM, room[h])) / (ROOM - 1);
            if (h == current) field *= STAY;
            if (field < least) { least = field; best = h; }
        }
        return best;
    }

    /** A mob a swing could go for: its box, its squared distance from the body (feet to feet), its health. */
    record Foe(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, double distSqr,
               boolean inReach, double health) {}

    /**
     * The mob to swing at, by its place in the list: the one whose sweep takes the most others with it (the game's rule: a
     * box touching the target's, grown by 1 across and .25 up, within 3 blocks of the body), then the weakest. -1: none in reach.
     */
    static int swing(List<Foe> foes) {
        int best = -1, most = -1;
        for (int i = 0; i < foes.size(); i++) {
            Foe target = foes.get(i);
            if (!target.inReach()) continue;
            int taken = 0;
            for (int j = 0; j < foes.size(); j++) if (j != i && swept(target, foes.get(j))) taken++;
            if (taken > most || taken == most && target.health() < foes.get(best).health()) { best = i; most = taken; }
        }
        return best;
    }

    static boolean swept(Foe target, Foe other) {
        return other.distSqr() < 9
                && other.maxX() > target.minX() - 1 && other.minX() < target.maxX() + 1
                && other.maxY() > target.minY() - .25 && other.minY() < target.maxY() + .25
                && other.maxZ() > target.minZ() - 1 && other.minZ() < target.maxZ() + 1;
    }

    enum Move { BACK, HOLD, CLOSE }

    /**
     * The feet while no swing is due: back off as the sword charges, hold once it is nearly full so they walk into it,
     * and close in when it is full and the nearest is not coming.
     */
    static Move move(double ticksToFull, double nearest, int readyTicks) {
        if (ticksToFull > 1) return Move.BACK;
        return nearest > NEAR || readyTicks > PATIENCE ? Move.CLOSE : Move.HOLD;
    }

    /** Ticks a full sword waits for them to come. */
    static final int PATIENCE = 6;
}
