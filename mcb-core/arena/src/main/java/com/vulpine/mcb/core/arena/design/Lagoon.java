package com.vulpine.mcb.core.arena.design;

import static com.vulpine.mcb.core.arena.design.Palette.mc;

import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * A sandstone deck around a sealed, two-deep pool: a team on each side of the deck, the pool in the middle. It exists so
 * the water abilities (Riptide, a swim escape, the water bucket) get real use: every other arena is dry.
 */
final class Lagoon {
    static final String DESCRIPTION = "A sandstone deck around a sealed two-deep pool, a team on each side; the water arena.";

    private Lagoon() {}

    static Plan plan() {
        String wall = mc("sandstone"), smooth = mc("smooth_sandstone");
        String cut = mc("cut_sandstone"), chisel = mc("chiseled_sandstone"), red = mc("red_sandstone");
        String glow = mc("shroomlight"), water = mc("water");
        Builder b = new Builder("lagoon", new Cell(33, 41, 39));
        int top = b.top();
        int cx = 16, cz = 22;

        b.shell(wall);
        b.band(4, cut, 1);
        b.band(top, chisel, 1);
        b.galleryNorth(cx, 5, 5, 3, wall, 4);

        b.disc(cx, cz, 13, 2, top, PlanLimits.AIR);
        b.disc(cx, cz, 13, 1, 1, smooth);
        b.disc(cx, cz, 13, 2, 3, cut);
        b.disc(cx, cz, 10.9, 3, 3, chisel, 10);
        // the pool is carved last, so the deck ring around it is solid on every side and under it is the bed
        b.disc(cx, cz, 7, 2, 3, water);
        b.disc(cx, cz, 3, 1, 1, red);

        // two pillars on the deck, north and south of the pool, to trade shots around
        b.pillar(cx - 6, cz - 8, 2, top, wall, new int[] {5}, glow);
        b.pillar(cx + 6, cz + 8, 2, top, wall, new int[] {5}, glow);

        String[] teams = {"red", "blue"};
        int[] signs = {-1, 1};
        for (int i = 0; i < 2; i++) {
            String team = teams[i];
            int sign = signs[i];
            IntUnaryOperator side = sign < 0 ? x -> x : x -> 2 * cx - x;
            int rugFrom = sign < 0 ? 3 : cx * 2 - 6, rugTo = sign < 0 ? 6 : cx * 2 - 3;
            b.box(rugFrom, 3, cz - 3, rugTo, 3, cz + 3, mc(team + "_terracotta"));
            List<Cell> pads = List.of(
                    new Cell(side.applyAsInt(4), 4, cz - 2),
                    new Cell(side.applyAsInt(4), 4, cz),
                    new Cell(side.applyAsInt(4), 4, cz + 2),
                    new Cell(side.applyAsInt(5), 4, cz - 1),
                    new Cell(side.applyAsInt(5), 4, cz + 1));
            b.team(team, pads, new Cell(side.applyAsInt(6), 4, cz));
            b.banner(cx + sign * 13, 7, cz, team, sign < 0 ? "east" : "west");
        }

        b.spawnPad(new Cell(cx, 4, cz - 11), red, glow);
        b.spawnPad(new Cell(cx, 4, cz + 11), red, glow);
        List<int[]> lanterns = new ArrayList<>();
        for (int r : new int[] {5, 11}) {
            for (int i = 0; i < 12; i++) {
                double a = i * Math.PI / 6;
                lanterns.add(new int[] {(int) Math.rint(cx + r * Math.cos(a)), (int) Math.rint(cz + r * Math.sin(a))});
            }
        }
        b.hangLanterns(lanterns.toArray(int[][]::new));
        b.ensureLight(glow);
        return b.toPlan(new Plan.Capacity(2, 2, 6));
    }
}
