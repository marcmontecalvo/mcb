package com.vulpine.mcb.core.combat;

import java.util.List;

/**
 * Keeping away and shooting, the way a player does it: run from everyone at once, turn round when there is room for a full
 * draw, shoot, run on. Pure; the fight motor asks every tick. It is what the {@code kite} order does against players, and
 * the opponent a pack is measured against.
 */
public final class Kite {
    /** Room to start a draw: somebody sprint-jumping covers about 7 blocks in the second a full draw takes. */
    static final double START_GAP = 10;
    /** A draw goes on until the nearest foe is this close. */
    static final double HOLD_GAP = 4;
    /** Steps looked ahead along a way before a turn, and after it. */
    static final int FIRST = 9, THEN = 12;
    /** A turn is thought of at every so many steps of the first leg. */
    static final int TURNS = 3;
    /** What a block of way that is not there costs, in blocks of distance to the foes. */
    static final double WALLED = 0.6;
    /** The way being run is left only for one this much better. */
    static final double KEEP = 0.75;

    /** The ground round the runner, asked in steps from where it stands. */
    @FunctionalInterface
    public interface Ground {
        /** Whether the step along way {@code h} from the cell {@code (x, z)} steps off the runner's own can be run. */
        boolean open(int x, int z, int h);
    }

    private Kite() {}

    /** Whether to stand and shoot now; {@code drawing} when the bow is already being drawn. */
    public static boolean shoots(double nearest, boolean drawing) {
        return nearest >= (drawing ? HOLD_GAP : START_GAP);
    }

    /**
     * The way to run, an index into {@code dx, dz}; -1 when every way is shut. Each way is thought through with one turn in
     * it, everyone running straight at the runner at its own pace all the while: it is worth the least room it ever
     * leaves, less for one that ends soon, so a corner is seen coming.
     *
     * @param foes {x, z} each
     * @param current the way being run, or -1
     */
    public static int way(double x, double z, List<double[]> foes, int[] dx, int[] dz, Ground ground, int current) {
        int best = -1;
        double most = Double.NEGATIVE_INFINITY;
        for (int h = 0; h < dx.length; h++) {
            if (!ground.open(0, 0, h)) continue;
            Run first = new Run(x, z, foes);
            double worth = Double.NEGATIVE_INFINITY;
            for (int s = 1; s <= FIRST && ground.open(first.stepsX, first.stepsZ, h); s++) {
                first.step(dx[h], dz[h]);
                if (s % TURNS != 0 && s != 1) continue;
                for (int turn = 0; turn < dx.length; turn++) {
                    Run then = new Run(first);
                    for (int t = 0; t < THEN && ground.open(then.stepsX, then.stepsZ, turn); t++) then.step(dx[turn], dz[turn]);
                    worth = Math.max(worth, then.worth());
                }
            }
            if (h == current) worth += KEEP;
            if (worth > most) {
                most = worth;
                best = h;
            }
        }
        return best;
    }

    /** One way thought through: where everyone is by now, and the least room there has been. */
    private static final class Run {
        double x;
        double z;
        int stepsX;
        int stepsZ;
        double length;
        double room = Double.POSITIVE_INFINITY;
        final double[][] foes;

        Run(double x, double z, List<double[]> foes) {
            this.x = x;
            this.z = z;
            this.foes = foes.stream().map(double[]::clone).toArray(double[][]::new);
        }

        Run(Run from) {
            this(from.x, from.z, List.of(from.foes));
            stepsX = from.stepsX;
            stepsZ = from.stepsZ;
            length = from.length;
            room = from.room;
        }

        void step(int dx, int dz) {
            double pace = Math.hypot(dx, dz);
            x += dx;
            z += dz;
            stepsX += dx;
            stepsZ += dz;
            length += pace;
            for (double[] foe : foes) {
                double gap = Math.hypot(x - foe[0], z - foe[1]);
                double left = Math.max(0, gap - pace);
                room = Math.min(room, left);
                if (gap < 1e-9) continue;
                foe[0] = x - (x - foe[0]) / gap * left;
                foe[1] = z - (z - foe[1]) / gap * left;
            }
        }

        double worth() {
            return (foes.length == 0 ? 0 : room) - WALLED * Math.max(0, FIRST + THEN - length);
        }
    }
}
