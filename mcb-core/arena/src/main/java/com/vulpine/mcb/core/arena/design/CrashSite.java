package com.vulpine.mcb.core.arena.design;

import static com.vulpine.mcb.core.arena.design.Palette.mc;

import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

/**
 * A broken airliner on a round island under a night sky: a team-versus-team map. The island is 83 blocks across, ringed
 * by a mossy cliff, its floor patchy earth. The fuselage lies north to south across the middle, snapped in two either
 * side of a smouldering crater; both halves are walk-through cabins with walkable roofs, the north one reached up its
 * tilted east wing, the south one up a spill of cargo on its west side. The tail fin climbs a dozen blocks over the
 * ground, step by step up its leading edge. Around it: the torn-off west wing and an engine, a second engine, two shacks
 * with crate stairs to their roofs, four giant trees that hold up the sky (no perches: their canopies meet the
 * ceiling), fire pits and scattered wreckage. Red starts on glowing pads at the west rim, blue at the east; mobs (in
 * waves mode) rise at four portals between them; spectators watch from behind the north cliff. No real fire: embers are
 * shroomlight.
 */
final class CrashSite {
    static final String DESCRIPTION = "A broken airliner on a round island under a night sky: a team-versus-team map.";

    private static final String AIR = PlanLimits.AIR;
    private static final String LANTERN = Builder.LANTERN;
    private static final String[] EARTH = {"podzol", "mud", "packed_mud", "rooted_dirt", "moss_block", "coarse_dirt"};

    private CrashSite() {}

    private record Wreck(int dx, int dz, String block) {}

    static Plan plan() {
        String rock = mc("deepslate"), cliff = mc("mossy_cobblestone"), sky = mc("black_concrete"), star = mc("sea_lantern");
        String soil = mc("coarse_dirt"), ember = mc("shroomlight"), scorch = mc("coal_block"), charred = mc("blackstone");
        String hull = mc("white_concrete"), belly = mc("light_gray_concrete"), stripe = mc("cyan_concrete");
        String accent = mc("orange_concrete");
        String pane = mc("light_blue_stained_glass"), cockpit = mc("black_stained_glass"), metal = mc("gray_concrete");
        String dark = mc("black_concrete");
        String planks = mc("spruce_planks"), post = mc("spruce_log[axis=y]"), roof = mc("dark_oak_planks");
        String crate = mc("stripped_spruce_wood[axis=y]");
        String trunk = mc("dark_oak_log[axis=y]"), canopy = mc("moss_block"), stone = mc("cobblestone");
        Cell size = new Cell(89, 22, 97);
        int cx = 44, cz = 52, radius = 41;
        Builder b = new Builder("crash_site", size, 3);
        int g = b.feet(), top = b.top(); // feet on the ground at y 3; the interior reaches y 19

        // --- the island: rock all round, a round hollow, a mossy cliff foot, a night sky
        b.shell(rock);
        b.disc(cx, cz, radius, g, top, AIR);
        b.disc(cx, cz, radius + 2, g, g + 3, cliff, radius + 0.01);
        b.disc(cx, cz, radius, top + 1, top + 1, sky);
        for (int[] p : Scatter.points(7, 70, radius - 1, cx, cz)) b.point(p[0], top + 1, p[1], star);

        // --- the floor: coarse dirt with patches of other earth
        b.disc(cx, cz, radius, g - 1, g - 1, soil);
        for (int[] p : Scatter.points(11, 46, radius - 3, cx, cz)) {
            b.disc(p[0], p[1], 2 + p[2] % 4, g - 1, g - 1, mc(EARTH[p[2] % EARTH.length]));
        }
        // the scorched skid behind the tail, and burn marks
        for (int z = cz + 22; z < cz + 31; z++) b.box(cx - 2, g - 1, z, cx + 2, g - 1, z, z % 3 != 0 ? scorch : charred);
        for (int[] p : Scatter.points(23, 18, 16, cx, cz)) b.point(p[0], g - 1, p[1], p[2] % 2 != 0 ? scorch : charred);

        // --- the crater where it broke: a raised lip, a ground-level step, a dip, a smouldering pit; a block a step all
        // the way, so nothing down there is a trap
        b.disc(cx, cz, 10, g, g, soil, 8);
        b.disc(cx, cz, 6.5, g - 1, g - 1, AIR);
        b.disc(cx, cz, 6.5, g - 2, g - 2, charred);
        b.disc(cx, cz, 3, g - 2, g - 2, AIR);
        b.disc(cx, cz, 3, g - 3, g - 3, scorch);
        b.box(cx - 1, g - 3, cz - 1, cx + 1, g - 3, cz + 1, ember);

        // --- the fuselage: two halves, 7 wide, a 5-wide cabin 4 high, a walkable crown
        int north = cz - 6, south = cz + 5; // the broken ends, either side of the crater
        String seats = mc("spruce_stairs[facing=north]");
        cabin(b, cx, g, cz - 19, north, seats, hull, belly, stripe, pane, planks);
        cabin(b, cx, g, south, cz + 18, seats, hull, belly, stripe, pane, planks);
        // the nose, closed, with a dark cockpit
        b.box(cx - 2, g, cz - 20, cx + 2, g + 4, cz - 20, hull);
        b.box(cx - 1, g + 3, cz - 20, cx + 1, g + 3, cz - 20, cockpit);
        b.box(cx - 1, g, cz - 21, cx + 1, g + 3, cz - 21, hull);
        b.box(cx - 1, g, cz - 22, cx + 1, g + 1, cz - 22, belly);
        // the tail cone sweeps up, so there is room to crouch under it
        b.box(cx - 2, g + 1, cz + 19, cx + 2, g + 5, cz + 19, hull);
        b.box(cx - 1, g + 2, cz + 20, cx + 1, g + 5, cz + 20, hull);
        b.box(cx - 1, g + 3, cz + 21, cx + 1, g + 5, cz + 21, hull);
        // the fin: its leading edge rises a block a step, so its top is a climb
        for (int k = 0; k < 11; k++) {
            int z = cz + 11 + k;
            int height = Math.min(k, 8);
            b.box(cx, g + 6, z, cx, g + 6 + height, z, hull);
            if (height >= 4) b.point(cx, g + 6 + height - 2, z, stripe);
            if (height >= 6) b.point(cx, g + 6 + height - 4, z, accent);
        }
        // tailplanes either side at the crown's height
        for (int side : new int[] {-1, 1}) {
            b.box(cx + side * 3, g + 5, cz + 17, cx + side * 7, g + 5, cz + 19, hull);
            b.point(cx + side * 7, g + 5, cz + 19, accent);
        }
        // torn ends: missing panels, the pieces on the ground
        for (int[] c : new int[][] {
            {cx + 3, g + 4, north}, {cx + 2, g + 5, north}, {cx + 3, g + 1, north},
            {cx - 3, g + 4, south}, {cx - 2, g + 5, south}, {cx - 3, g + 1, south}
        }) {
            b.point(c[0], c[1], c[2], AIR);
        }

        // the north half's east wing: snapped at the root, its tip in the dirt, a ramp
        for (int i = 0, x = cx + 4; x < cx + 14; i++, x++) {
            b.box(x, g + Math.max(0, 4 - i), cz - 16, x, g + Math.max(0, 4 - i), cz - 11, belly);
        }
        b.box(cx + 13, g, cz - 16, cx + 13, g, cz - 11, mc("red_concrete"));
        b.box(cx + 4, g + 4, cz - 16, cx + 4, g + 4, cz - 11, metal);
        // the south half's west side: a spill of cargo stepping up to the crown
        for (int i = 0, x = cx - 7; x < cx - 3; i++, x++) b.box(x, g, cz + 7, x, g + i, cz + 9, i % 2 != 0 ? crate : planks);
        // the west wing, torn off and lying flat to the north-west, its engine beside it
        b.box(cx - 20, g, cz - 15, cx - 10, g, cz - 10, belly);
        b.box(cx - 20, g, cz - 15, cx - 20, g, cz - 10, mc("lime_concrete"));
        b.box(cx - 16, g, cz - 18, cx - 14, g + 1, cz - 16, metal);
        b.box(cx - 15, g, cz - 18, cx - 15, g + 1, cz - 18, dark);
        // the other engine to the south-east, and a slab of skin to climb it from
        b.box(cx + 12, g, cz + 14, cx + 14, g + 1, cz + 16, metal);
        b.box(cx + 13, g, cz + 16, cx + 13, g + 1, cz + 16, dark);
        b.box(cx + 11, g, cz + 13, cx + 11, g, cz + 17, hull);
        // wreckage and luggage: one block high, all of it
        for (Wreck w : List.of(
                new Wreck(5, -8, hull), new Wreck(-5, -4, belly), new Wreck(7, -3, metal), new Wreck(-8, -7, stripe),
                new Wreck(6, 5, hull), new Wreck(9, 9, belly), new Wreck(-9, 4, metal), new Wreck(3, 25, hull),
                new Wreck(-3, 28, metal), new Wreck(2, 31, belly), new Wreck(-11, -2, mc("light_blue_wool")),
                new Wreck(10, -1, mc("brown_wool")), new Wreck(-7, 13, mc("red_wool")), new Wreck(8, 20, mc("brown_wool")),
                new Wreck(-4, -25, belly), new Wreck(5, -27, metal))) {
            b.point(cx + w.dx(), g, cz + w.dz(), w.block());
        }

        // --- shacks, fire pits and giant trees, each pair a half turn apart
        for (int turns : new int[] {0, 2}) {
            b.rotated(turns, cx, cz, () -> {
                int hx = cx - 18, hz = cz + 26;
                b.box(hx - 2, g, hz - 2, hx + 2, g + 2, hz + 2, planks);
                for (int x : new int[] {hx - 2, hx + 2}) {
                    for (int z : new int[] {hz - 2, hz + 2}) b.box(x, g, z, x, g + 2, z, post);
                }
                b.box(hx - 1, g, hz - 1, hx + 1, g + 2, hz + 1, AIR);
                b.box(hx + 2, g, hz, hx + 2, g + 1, hz, AIR); // the doorway
                b.point(hx, g + 1, hz - 2, mc("glass"));
                b.box(hx - 3, g + 3, hz - 3, hx + 3, g + 3, hz + 3, roof);
                b.point(hx, g + 2, hz, LANTERN);
                for (int i = 0, z = hz + 4; z < hz + 7; i++, z++) b.box(hx, g, z, hx + 1, g + 2 - i, z, crate);
                // a fire pit: a ring of stones round embers
                int fx = hx + 6, fz = hz - 4;
                b.box(fx - 1, g, fz - 1, fx + 1, g, fz + 1, stone);
                b.point(fx, g, fz, AIR);
                b.point(fx, g - 1, fz, ember);
                for (int[] tree : new int[][] {{cx - 26, cz - 24}, {cx - 12, cz + 34}}) {
                    int tx = tree[0], tz = tree[1];
                    double[] radii = {6.5, 5.5, 4.5, 3.5, 2.5};
                    for (int i = 0; i < radii.length; i++) b.disc(tx, tz, radii[i], top - i, top - i, canopy);
                    for (int[] d : new int[][] {{-2, 0}, {2, 0}, {0, -2}, {0, 2}}) b.point(tx + d[0], top - 4, tz + d[1], ember);
                    b.box(tx, g, tz, tx + 1, top, tz + 1, trunk);
                    b.point(tx - 1, g, tz, mc("dark_oak_log[axis=x]"));
                    b.point(tx + 2, g, tz + 1, mc("dark_oak_log[axis=x]"));
                    b.point(tx + 1, g, tz - 1, mc("dark_oak_log[axis=z]"));
                    b.point(tx, g, tz + 2, mc("dark_oak_log[axis=z]"));
                }
            });
        }

        // --- the two bases: glowing pads on a team rug at the west and east rim
        String[] teams = {"red", "blue"};
        int[] signs = {-1, 1};
        String[] glows = {mc("pearlescent_froglight"), star};
        for (int i = 0; i < 2; i++) {
            String team = teams[i];
            int sign = signs[i];
            String glow = glows[i];
            b.box(cx + sign * 36, g - 1, cz - 4, cx + sign * 32, g - 1, cz + 4, mc(team + "_terracotta"));
            List<Cell> pads = new ArrayList<>();
            for (int dz : new int[] {-3, 0, 3}) for (int d : new int[] {35, 33}) pads.add(new Cell(cx + sign * d, g, cz + dz));
            for (Cell pad : pads) b.point(pad.x(), g - 1, pad.z(), glow);
            b.team(team, pads, new Cell(cx + sign * 30, g, cz));
            for (int dz : new int[] {-7, 3}) b.lowWall(cx + sign * 28, cz + dz, cx + sign * 28, cz + dz + 4, g, hull, 2);
            b.banner(cx + sign * 40, g + 4, cz, team, sign < 0 ? "east" : "west");
        }

        // --- mob portals between the bases (waves mode)
        for (int[] d : new int[][] {{0, -33}, {0, 33}, {-16, 14}, {16, -14}}) {
            b.spawnPad(new Cell(cx + d[0], g, cz + d[1]), mc("polished_blackstone"), mc("crying_obsidian"));
        }

        // --- the spectators' box behind the north cliff, a window onto the field
        b.box(cx - 7, g, cz - radius - 1, cx + 7, top, cz - radius, rock);
        b.setSpectator(b.gallery(
                new int[] {cx - 5, cz - radius - 7, cx + 5, cz - radius - 2},
                3,
                new int[] {cx - 4, cz - radius - 1, cx + 4, cz - radius}));
        b.ensureLight(ember);
        return b.toPlan(new Plan.Capacity(2, 4, 12));
    }

    /** A cabin half from z0 to z1: hull, a walkable crown, a window stripe, a planked floor, seats and lanterns. */
    private static void cabin(Builder b, int cx, int g, int z0, int z1, String seats, String hull, String belly, String stripe,
            String pane, String planks) {
        b.box(cx - 3, g, z0, cx + 3, g + 4, z1, hull);
        b.box(cx - 2, g + 5, z0, cx + 2, g + 5, z1, hull);
        b.box(cx - 3, g, z0, cx + 3, g, z1, belly);
        for (int x : new int[] {cx - 3, cx + 3}) {
            b.box(x, g + 3, z0, x, g + 3, z1, stripe);
            for (int z = z0 + 1; z < z1; z += 2) b.point(x, g + 2, z, pane);
        }
        b.box(cx - 2, g, z0, cx + 2, g + 3, z1, AIR);
        b.box(cx - 2, g - 1, z0, cx + 2, g - 1, z1, planks);
        for (int z = z0 + 2; z < z1 - 1; z += 2) {
            for (int x : new int[] {cx - 2, cx - 1, cx + 1, cx + 2}) b.point(x, g, z, seats);
        }
        for (int z = z0 + 1; z < z1 + 1; z += 4) b.point(cx, g + 3, z, LANTERN);
    }
}
