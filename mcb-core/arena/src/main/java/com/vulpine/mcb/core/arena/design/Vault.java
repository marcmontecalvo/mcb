package com.vulpine.mcb.core.arena.design;

import static com.vulpine.mcb.core.arena.design.Palette.mc;

import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

/**
 * Raid-vault chamber: dark gilded stone, a stepped central dais, pillars, glowing inlays. One team of up to four
 * fighters starts in the gilded bay at the south end; mobs pour out of seven floor portals; spectators watch from a
 * raised box in the north wall.
 */
final class Vault {
    static final String DESCRIPTION = "Raid-vault chamber: dark gilded stone, a stepped central dais, pillars, glowing inlays.";

    private Vault() {}

    static Plan plan(int pillars) {
        if (pillars != 4 && pillars != 6) throw new IllegalArgumentException("vault pillars must be 4 or 6");
        String wall = mc("polished_blackstone_bricks"), floor = mc("deepslate_tiles");
        String plain = mc("polished_blackstone"), gold = mc("gilded_blackstone"), glow = mc("glowstone");
        String chisel = mc("chiseled_polished_blackstone"), stairs = mc("polished_blackstone_brick_stairs");
        Builder b = new Builder("vault", new Cell(41, 15, 47));
        int top = b.top(), sx = 41, sz = 47;

        b.shell(wall, 2, 2, 2, 38, top, 44);
        b.box(2, 1, 2, 38, 1, 44, floor);
        b.disc(20, 26, 17, 1, 1, chisel, 16);
        b.disc(20, 26, 12, 1, 1, gold, 11);

        // trim bands, glowing wall inlays and ceiling ribs sit flush in the wall planes
        b.band(4, gold, 1);
        b.band(top - 1, chisel, 1);
        for (int z = 10; z < 45; z += 8) {
            b.point(1, 7, z, glow);
            b.point(sx - 2, 7, z, glow);
        }
        for (int x : new int[] {8, 20, 32}) b.point(x, 7, sz - 2, glow);
        for (int z : new int[] {12, 20, 28, 36}) {
            b.box(2, top + 1, z, 38, top + 1, z, gold);
            b.banner(2, 7, z, "red", "east");
            b.banner(38, 7, z, "red", "west");
        }

        // central dais: a one-block stair ring around a two-high platform, two tiers
        b.box(14, 2, 20, 26, 2, 32, wall);
        b.box(15, 2, 21, 25, 3, 31, wall);
        b.box(15, 3, 21, 25, 3, 31, plain);
        b.disc(20, 26, 4, 3, 3, gold);
        b.disc(20, 26, 2, 3, 3, mc("gold_block"));
        b.box(14, 2, 21, 14, 2, 31, stairs + "[facing=east]");
        b.box(26, 2, 21, 26, 2, 31, stairs + "[facing=west]");
        b.box(15, 2, 20, 25, 2, 20, stairs + "[facing=south]");
        b.box(15, 2, 32, 25, 2, 32, stairs + "[facing=north]");
        b.scatter(new int[][] {{17, 23}, {23, 23}, {17, 29}, {23, 29}, {20, 26}}, 3, glow);

        // pillars in a ring of three rows either side, with glowing bands
        int[] rows = pillars == 6 ? new int[] {14, 25, 36} : new int[] {14, 36};
        for (int z : rows) {
            for (int x : new int[] {8, 31}) b.pillar(x, z, 2, top, wall, new int[] {4, 8}, glow);
        }

        // cover: stepped two-high walls beside the dais, one-high shields before the bay
        for (int x : new int[] {11, 29}) {
            b.lowWall(x, 17, x, 23, 2, plain, 2);
            b.lowWall(x, 29, x, 35, 2, plain, 2);
        }
        b.lowWall(13, 37, 17, 37, 2, plain, 1);
        b.lowWall(23, 37, 27, 37, 2, plain, 1);

        // the team bay
        b.box(15, 1, 39, 25, 1, 43, gold);
        b.box(16, 1, 40, 24, 1, 42, plain);
        List<Cell> pads = new ArrayList<>();
        for (int z : new int[] {41, 43}) for (int x : new int[] {17, 19, 21, 23}) pads.add(new Cell(x, 2, z));
        b.team("red", pads, new Cell(20, 2, 39));

        // seven mob portals
        for (int[] c : new int[][] {{6, 2, 6}, {34, 2, 6}, {5, 2, 24}, {35, 2, 24}, {5, 2, 34}, {35, 2, 34}, {20, 2, 13}}) {
            b.spawnPad(new Cell(c[0], c[1], c[2]), gold, glow);
        }

        // spectator box: raised three blocks, a pane of glass over the floor
        b.galleryNorth(20, 6, 6, 3, wall);
        List<int[]> lanterns = new ArrayList<>();
        for (int x : new int[] {6, 13, 20, 27, 34}) for (int z : new int[] {12, 19, 33, 40}) lanterns.add(new int[] {x, z});
        b.hangLanterns(lanterns.toArray(int[][]::new));
        b.ensureLight(glow);
        return b.toPlan(new Plan.Capacity(1, 4, 15));
    }
}
