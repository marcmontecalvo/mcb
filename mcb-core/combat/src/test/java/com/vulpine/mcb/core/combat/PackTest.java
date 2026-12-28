package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.combat.Pack.Member;
import com.vulpine.mcb.core.combat.Pack.Quarry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PackTest {
    private static final Quarry STILL = new Quarry(0, 0, 0, 0);
    /** A person who sprints and jumps a little better than the bots do. */
    private static final double RUNNER = Pack.PACE * 1.1;
    private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1}, DZ = {0, 1, 1, 1, 0, -1, -1, -1};

    @Test
    void aBotAloneCloseOrNearestGoesStraightIn() {
        Member near = new Member("a", 10, 0), far = new Member("b", 14, 0), close = new Member("c", 0, 4);
        assertNull(Pack.way("a", List.of(near), STILL));
        assertNull(Pack.way("a", List.of(near, far), STILL));
        assertNull(Pack.way("c", List.of(near, far, close, new Member("d", 1, 0)), STILL));
        assertNull(Pack.way("nobody", List.of(near, far), STILL));
    }

    @Test
    void placesAreEvenlyApartAndNobodyCrosses() {
        List<Member> line = line(8);
        List<Double> places = new ArrayList<>();
        for (Member m : line) places.add(Math.IEEEremainder(Pack.place(m, line, STILL), 2 * Math.PI));
        places.sort(null);
        for (int i = 1; i < 8; i++) assertEquals(Math.PI / 4, places.get(i) - places.get(i - 1), 1e-6);
    }

    @Test
    void botsAlreadyRoundItKeepTheirPlaces() {
        // one straddles the turn from +180 to -180 degrees
        List<Member> ring = List.of(new Member("a", 10, 0.1), new Member("b", 0, 12), new Member("c", -11, -0.1), new Member("d", 0, -13));
        for (Member m : ring) {
            double off = Math.IEEEremainder(Pack.place(m, ring, STILL) - Math.atan2(m.z(), m.x()), 2 * Math.PI);
            assertEquals(0, off, 0.05);
        }
    }

    @Test
    void aLineOpensToBothSidesAndStillClosesIn() {
        List<Member> line = line(8);
        int left = 0, right = 0;
        for (Member m : line) {
            double[] way = Pack.way(m.id(), line, STILL);
            if (way == null) continue;
            assertTrue(way[0] < -0.5, "still runs in: " + way[0]);
            if (way[1] > 0.2) left++;
            if (way[1] < -0.2) right++;
        }
        assertTrue(left >= 2 && right >= 2, left + " left, " + right + " right");
    }

    @Test
    void aRunningQuarryIsHeadedOff() {
        List<Member> pack = List.of(new Member("a", 0, 6), new Member("b", 0, 15));
        double[] way = Pack.way("b", pack, new Quarry(0, 0, 0.28, 0));
        assertTrue(way[0] > 0.3, "aims ahead of it: " + way[0]);
    }

    @Test
    void fromFarOffEachWalksToItsOwnSideOfTheQuarry() {
        List<Member> far = new ArrayList<>();
        for (int i = 0; i < 4; i++) far.add(new Member("m" + i, 60 + i, i - 1.5));
        assertNull(Pack.stand("m0", far, STILL, 1), "the nearest goes straight in");
        double[] left = Pack.stand("m1", far, STILL, 1), right = Pack.stand("m3", far, STILL, 1);
        assertEquals(Pack.RING, Math.hypot(left[0], left[1]), 1e-6);
        assertTrue(left[1] * right[1] < 0 || Math.hypot(left[0] - right[0], left[1] - right[1]) > 8, "apart");
        double[] less = Pack.stand("m3", far, STILL, 0.33);
        assertTrue(Math.abs(less[1]) < Math.abs(right[1]), "less of the way round");
        assertNull(Pack.stand("m3", far.subList(3, 4), STILL, 1));
        assertNull(Pack.stand("nobody", far, STILL, 1));
        assertNull(Pack.stand("m3", far, STILL, 0));
        assertNull(Pack.stand("near", List.of(new Member("near", 9, 0), new Member("nearer", 5, 0)), STILL, 1));
    }

    @Test
    void theFarThirdShoots() {
        List<Member> line = line(8);
        int shooters = 0;
        for (Member m : line) if (Pack.shoots(m.id(), line, STILL)) shooters++;
        assertEquals(2, shooters);
        assertFalse(Pack.shoots("m0", line, STILL));
        assertTrue(Pack.shoots("m7", line, STILL));
        assertTrue(Pack.shoots("a", List.of(new Member("a", 1, 1)), STILL));
        assertTrue(Pack.shoots("m1", line(2), STILL));
    }

    /** The point of it: a runner as fast as they are gets away from eight in a line far longer than from a pack, wherever they come from. */
    @Test
    void aPackCatchesARunnerThatALineOnlyFollows() {
        int pack = 0, line = 0;
        StringBuilder each = new StringBuilder();
        for (double half : new double[] {23.7, 40}) {
            for (int from = 0; from < 8; from++) {
                int asPack = hunted(true, half, from * Math.PI / 4 + 0.2), asLine = hunted(false, half, from * Math.PI / 4 + 0.2);
                each.append(' ').append(asPack).append('/').append(asLine);
                pack += asPack;
                line += asLine;
            }
        }
        assertTrue(pack * 2 < line, "pack/line ticks:" + each);
    }

    /** Ticks until two bots at once are on a runner that keeps away, in a walled square. */
    private static int hunted(boolean asPack, double half, double from) {
        double x = 0, z = 0, vx = 0, vz = 0;
        int heading = -1;
        double[][] bots = new double[8][];
        for (int i = 0; i < 8; i++) {
            double out = 12 + i * 1.2, side = (i % 2) * 1.0;
            bots[i] = new double[] {Math.cos(from) * out - Math.sin(from) * side, Math.sin(from) * out + Math.cos(from) * side};
        }
        for (int tick = 0; tick < 3000; tick++) {
            if (tick % 4 == 0) {
                double cx = x, cz = z;
                heading = Kite.way(x, z, List.of(bots), DX, DZ,
                    (sx, sz, h) -> Math.abs(cx + sx + DX[h]) <= half && Math.abs(cz + sz + DZ[h]) <= half, heading);
            }
            double nx = x, nz = z;
            if (heading >= 0) {
                double l = Math.hypot(DX[heading], DZ[heading]);
                nx = Math.clamp(x + DX[heading] / l * RUNNER, -half, half);
                nz = Math.clamp(z + DZ[heading] / l * RUNNER, -half, half);
            }
            vx = nx - x;
            vz = nz - z;
            x = nx;
            z = nz;
            List<Member> members = new ArrayList<>();
            for (int i = 0; i < 8; i++) members.add(new Member("m" + i, bots[i][0], bots[i][1]));
            int on = 0;
            for (int i = 0; i < 8; i++) {
                double[] way = asPack ? Pack.way("m" + i, members, new Quarry(x, z, vx, vz)) : null;
                double gap = Math.hypot(x - bots[i][0], z - bots[i][1]);
                if (gap <= 3) on++;
                if (way == null) way = new double[] {(x - bots[i][0]) / Math.max(gap, 1e-6), (z - bots[i][1]) / Math.max(gap, 1e-6)};
                double step = Math.min(Pack.PACE, gap);
                bots[i] = new double[] {Math.clamp(bots[i][0] + way[0] * step, -half, half), Math.clamp(bots[i][1] + way[1] * step, -half, half)};
            }
            if (on >= 2) return tick;
        }
        return 3000;
    }

    /** Bots in a line to the east, nearly on one bearing. */
    private static List<Member> line(int n) {
        List<Member> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new Member("m" + i, 10 + i, (i % 2 == 0 ? 0.3 : -0.3) * i));
        return out;
    }
}
