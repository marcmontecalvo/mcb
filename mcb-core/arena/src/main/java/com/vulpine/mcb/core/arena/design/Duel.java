package com.vulpine.mcb.core.arena.design;

import static com.vulpine.mcb.core.arena.design.Palette.mc;

import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * A small sandstone pit: sunken circular floor, raised terrace ring, a team on each side. Two ramps (north and south)
 * climb to the terrace; four pillars and four one-high shields give archers something to trade around; mobs rise from
 * the north and south floor.
 */
final class Duel {
    static final String DESCRIPTION = "A small sandstone pit: sunken circular floor, raised terrace ring, a team on each side.";

    private Duel() {}

    static Plan plan(boolean centralDais) {
        String wall = mc("sandstone"), smooth = mc("smooth_sandstone");
        String cut = mc("cut_sandstone"), chisel = mc("chiseled_sandstone"), red = mc("red_sandstone");
        String stairs = mc("sandstone_stairs"), glow = mc("shroomlight");
        Builder b = new Builder("duel", new Cell(33, 13, 39));
        int top = b.top();
        int cx = 16, cz = 22;

        b.shell(wall);
        b.band(4, cut, 1);
        b.band(top, chisel, 1);
        b.galleryNorth(cx, 5, 5, 3, wall, 4);

        b.disc(cx, cz, 13, 2, top, PlanLimits.AIR);
        b.disc(cx, cz, 13, 1, 1, smooth);
        b.disc(cx, cz, 8, 1, 1, red, 7);
        b.disc(cx, cz, 13, 2, 3, cut, 10);
        b.disc(cx, cz, 13, 3, 3, smooth, 10);
        b.disc(cx, cz, 10.9, 3, 3, chisel, 10);

        b.stairRamp(cx - 1, cz - 10, "north", 3, 2, 1, cut, stairs);
        b.stairRamp(cx - 1, cz + 10, "south", 3, 2, 1, cut, stairs);

        for (int x : new int[] {cx - 5, cx + 4}) {
            for (int z : new int[] {cz - 5, cz + 4}) b.pillar(x, z, 2, top, wall, new int[] {5}, glow);
        }
        if (centralDais) {
            b.disc(cx, cz, 3, 2, 2, cut);
            b.disc(cx, cz, 2, 2, 2, chisel);
            b.point(cx, 2, cz, glow);
        }
        for (int x : new int[] {cx - 6, cx + 6}) b.lowWall(x, cz - 2, x, cz + 2, 2, smooth, 1);
        for (int z : new int[] {cz - 6, cz + 6}) b.lowWall(cx - 2, z, cx + 2, z, 2, smooth, 1);

        // the two sides: coloured rugs on the terrace, banners on the end walls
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

        b.spawnPad(new Cell(cx, 2, cz - 8), red, glow);
        b.spawnPad(new Cell(cx, 2, cz + 8), red, glow);
        List<int[]> lanterns = new ArrayList<>();
        for (int r : new int[] {6, 11}) {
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
