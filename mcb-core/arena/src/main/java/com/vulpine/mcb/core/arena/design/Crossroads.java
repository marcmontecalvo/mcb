package com.vulpine.mcb.core.arena.design;

import static com.vulpine.mcb.core.arena.design.Palette.mc;

import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

/**
 * Four arms meeting at a plaza: one base per side, a stepped obelisk in the centre. Red north, blue east, green south,
 * yellow west; each arm is the north arm turned a quarter. Mobs rise in the four plaza corners. Spectators watch the
 * north base from a raised box buried in the north-east corner block.
 */
final class Crossroads {
    static final String DESCRIPTION = "Four arms meeting at a plaza: one base per side, a stepped obelisk in the centre.";

    private Crossroads() {}

    static Plan plan() {
        String wall = mc("quartz_bricks"), floor = mc("smooth_quartz"), trim = mc("chiseled_quartz_block");
        String pillar = mc("quartz_pillar[axis=y]"), stairs = mc("quartz_stairs"), lamp = mc("sea_lantern");
        String accent = mc("purpur_block");
        Builder b = new Builder("crossroads", new Cell(63, 15, 63));
        int top = b.top(), c = 31;
        String[] colors = {"red", "blue", "green", "yellow"};

        b.shell(wall);
        for (int[] a : new int[][] {{22, 2, 40, 60}, {2, 22, 60, 40}, {19, 19, 43, 43}}) {
            b.box(a[0], 2, a[1], a[2], top, a[3], PlanLimits.AIR);
            b.box(a[0], 1, a[1], a[2], 1, a[3], floor);
        }
        b.disc(c, c, 11, 1, 1, trim, 10);
        b.disc(c, c, 6, 1, 1, accent, 5);

        // central stepped platform with an obelisk
        b.box(25, 2, 25, 37, 2, 37, wall);
        b.box(26, 2, 26, 36, 3, 36, wall);
        b.box(26, 3, 26, 36, 3, 36, floor);
        b.disc(c, c, 4, 3, 3, trim, 3);
        b.box(25, 2, 26, 25, 2, 36, stairs + "[facing=east]");
        b.box(37, 2, 26, 37, 2, 36, stairs + "[facing=west]");
        b.box(26, 2, 25, 36, 2, 25, stairs + "[facing=south]");
        b.box(26, 2, 37, 36, 2, 37, stairs + "[facing=north]");
        b.pillar(30, 30, 4, top, pillar, 3, new int[] {6, 9}, lamp);
        for (int i = 0; i < 4; i++) {
            String color = colors[i];
            b.rotated(i, c, c, () -> b.box(30, 3, 27, 32, 3, 28, mc(color + "_terracotta")));
        }

        for (int i = 0; i < 4; i++) {
            String color = colors[i];
            b.rotated(i, c, c, () -> arm(b, color, top, wall, floor, trim, stairs, lamp, accent));
        }
        for (int[] cell : new int[][] {{22, 2, 22}, {40, 2, 22}, {22, 2, 40}, {40, 2, 40}}) {
            b.spawnPad(new Cell(cell[0], cell[1], cell[2]), trim, lamp);
        }

        // spectator box in the north-east corner block, looking west over the north base
        b.setSpectator(b.gallery(new int[] {44, 5, 50, 11}, 3, new int[] {41, 6, 43, 10}));
        List<int[]> lanterns = new ArrayList<>();
        for (int x = 24; x < 40; x += 5) for (int z : new int[] {6, 12, 17}) lanterns.add(new int[] {x, z});
        for (int z = 24; z < 40; z += 5) lanterns.add(new int[] {c, z});
        b.hangLanterns(lanterns.toArray(int[][]::new));
        b.ensureLight(lamp);
        return b.toPlan(new Plan.Capacity(4, 10, 24));
    }

    /** The north arm; the caller turns it a quarter at a time. */
    private static void arm(Builder b, String color, int top, String wall, String floor, String trim, String stairs, String lamp,
            String accent) {
        b.box(22, 2, 2, 40, 3, 9, wall);
        b.box(23, 3, 3, 39, 3, 8, floor);
        b.box(25, 3, 3, 37, 3, 8, mc(color + "_terracotta"));
        b.box(30, 1, 10, 32, 1, 18, mc(color + "_terracotta"));
        b.stairRamp(22, 11, "north", 19, 2, 1, wall, stairs);
        for (int x : new int[] {23, 38}) b.pillar(x, 15, 2, top, wall, new int[] {4, 8}, lamp);
        b.lowWall(27, 13, 30, 13, 2, trim, 1);
        b.lowWall(32, 13, 35, 13, 2, trim, 1);
        for (int x : new int[] {26, 31, 36}) b.banner(x, 8, 2, color, "south");
        for (int z : new int[] {6, 13}) {
            b.point(21, 6, z, lamp);
            b.point(41, 6, z, lamp);
        }
        b.box(21, 4, 2, 21, 4, 18, accent);
        b.box(41, 4, 2, 41, 4, 18, accent);
        b.lowWall(23, 27, 23, 35, 2, trim, 2);
        List<Cell> pads = new ArrayList<>();
        for (int z : new int[] {4, 7}) for (int x : new int[] {25, 28, 31, 34, 37}) pads.add(b.at(x, 4, z));
        b.team(color, pads, b.at(31, 4, 9));
    }
}
