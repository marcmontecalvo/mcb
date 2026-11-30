package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.site.SitePlan;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.BasicRules;
import com.vulpine.mcb.core.sim.SimItems;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Stage;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * House-large's site from a world the lab never saved: only site_ready exists (the world after clearing), so
 * the terrain the site plan removes or fills is put back by hand, the same on every run:
 * <ul>
 * <li>a dome of dirt (radius 4, three high) in the footprint's north-west part: cuts, and the dirt that fills;</li>
 * <li>three oak trees (four logs, a canopy two thick over the top) at fixed offsets from the area's corners;</li>
 * <li>a 4x4 hole two deep, and a 3x3 pond one deep with one seagrass (the simulator's sight does not pass water).</li>
 * </ul>
 * Bodies carry the stage's tools and food and no dirt; the chests hold the stage's materials.
 */
final class SiteBench {
    static final String LOG = "minecraft:oak_log[axis=y]";
    static final String LEAVES = "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]";

    record Run(int bodies, SimResult result, BuildJob job, SitePlan before, SitePlan after, int edits, long wallMillis) {
        String line() {
            return "bodies=" + bodies + " ticks=" + result.ticks() + " stop=" + job.snapshot().get("stop") + " planned(break+fill)="
                + (before.breaks().size() + before.fills().size()) + " left=" + (after.breaks().size() + after.fills().size())
                + " edits=" + edits + " wall_ms=" + wallMillis;
        }
    }

    private SiteBench() {}

    static Run run(int bodies, long maxTicks) {
        Stage s = StageBench.stage(StageBench.SITE_READY);
        SimWorld world = s.world();
        StageBench.yard(world);
        Template t = StageBench.template(s);
        Site site = Site.of(t, 1);
        terrain(world, site);
        Map<String, Integer> kit = new TreeMap<>();
        Map<String, Integer> materials = new TreeMap<>();
        s.inventory().forEach((item, n) -> {
            if (!SimItems.toolClass(item).equals("hand") || SimItems.isFood(item)) kit.put(item, n);
            else materials.put(item, n);
        });
        List<Cell> chests = StageBench.stock(world, materials);
        SitePlan before = SitePlan.plan(site, t, world, Set.of(), null, Set.of());
        SimBuild b = new SimBuild(world, t, BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), chests);
        int[] edits = {0};
        world.listen((c, was, now) -> edits[0]++);
        BasicRules rules = BasicRules.measured();
        List<Cell> spots = new ArrayList<>();
        for (int r = 0; r <= 4 && spots.size() < bodies; r++) {
            for (int dx = -r; dx <= r && spots.size() < bodies; dx++) {
                for (int dz = -r; dz <= r && spots.size() < bodies; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    Cell c = s.start().offset(dx, 0, dz);
                    if (rules.standable(world, c) && b.job.board().index(c) < 0 && !site.contains(c) && !spots.contains(c)) spots.add(c);
                }
            }
        }
        for (int i = 0; i < bodies; i++) b.add("b" + i, spots.get(i), kit);
        long t0 = System.nanoTime();
        b.start();
        SimResult r = b.run(maxTicks);
        long wall = (System.nanoTime() - t0) / 1_000_000;
        SitePlan after = SitePlan.plan(site, t, world, Set.of(), null, Set.of());
        return new Run(bodies, r, b.job, before, after, edits[0], wall);
    }

    /** The terrain described above, relative to the site's corners and ground layer. */
    static void terrain(SimWorld w, Site site) {
        int g = site.groundY();
        int cx = site.x0() + 6, cz = site.z0() + 6;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double r = Math.sqrt(dx * dx + dz * dz);
                if (r > 4.0) continue;
                int h = 3 - (int) (r * 3 / 4.5);
                for (int y = 1; y <= h; y++) w.set(new Cell(cx + dx, g + y, cz + dz), "minecraft:dirt");
            }
        }
        tree(w, g, site.x1() - 4, site.z0() + 4);
        tree(w, g, site.x0() + 4, site.z1() - 4);
        tree(w, g, site.x1() - 6, site.z1() - 6);
        int hx = site.x1() - 12, hz = site.z1() - 4;
        for (int x = hx; x < hx + 4; x++) {
            for (int z = hz; z < hz + 4; z++) for (int y = g - 1; y <= g; y++) w.set(new Cell(x, y, z), "minecraft:air");
        }
        // one layer of water: the simulator's sight does not pass through water, so a deeper pond could not be filled
        int px = site.x0() + 11, pz = site.z0() + 4;
        for (int x = px; x < px + 3; x++) {
            for (int z = pz; z < pz + 3; z++) w.set(new Cell(x, g, z), "minecraft:water[level=0]");
        }
        w.set(new Cell(px + 1, g, pz + 1), "minecraft:seagrass");
    }

    private static void tree(SimWorld w, int g, int x, int z) {
        for (int y = 1; y <= 4; y++) w.set(new Cell(x, g + y, z), LOG);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int y = 3; y <= 4; y++) {
                    if (Math.abs(dx) + Math.abs(dz) <= 3 && !(dx == 0 && dz == 0)) w.set(new Cell(x + dx, g + y, z + dz), LEAVES);
                }
            }
        }
        for (int[] d : new int[][] {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}}) w.set(new Cell(x + d[0], g + 5, z + d[1]), LEAVES);
    }
}
