package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.ReachRules;
import com.vulpine.mcb.core.sim.SimInventory;
import com.vulpine.mcb.core.sim.SimItems;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Stage;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * House-large in the simulator from a saved stage, the way the lab resumes one: the stage's world and
 * chests, bodies near its start with its tools and food but no building materials. The stage file keeps
 * most materials in the bot's inventory, so they are put in the chests first (a chest more beside them
 * when they do not fit): every body then has to fetch what it places.
 */
final class StageBench {
    static final String SITE_READY = "/stages/house-large-site_ready.json.gz";
    static final String STRUCTURE_DONE = "/stages/house-large-structure_done.json.gz";
    /** The stage's chests (the stage file lists them; Stage keeps only their contents in the world). */
    static final List<Cell> CHESTS = List.of(new Cell(-27, 64, 56), new Cell(-26, 64, 55), new Cell(-26, 64, 56));

    record Run(int bodies, SimResult result, BuildJob job, List<Cell> chests, long wallMillis, long floods,
               double floodMillis, long ways, double wayMillis, Map<Cell, String> left) {}

    private StageBench() {}

    static Stage stage(String resource) {
        try {
            return Stage.load(Path.of(StageBench.class.getResource(resource).toURI()));
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    static Template template(Stage s) {
        Path repo = Golden.dir().toAbsolutePath().getParent().getParent();
        return Template.load(repo.resolve("tests/fixtures/schematics/house-large.build.json"), s.origin(), s.rotation(), false);
    }

    static Run run(String resource, int bodies, String until, long maxTicks) {
        return run(resource, bodies, until, maxTicks, Map.of(), j -> false);
    }

    static Run run(String resource, int bodies, String until, long maxTicks, java.util.function.Predicate<BuildJob> watch) {
        return run(resource, bodies, until, maxTicks, Map.of(), watch);
    }

    /**
     * {@code extra} goes in the chests on top of the stage's materials (what an operator would hand
     * over for a stage that is short); {@code watch} sees the job after every tick (true ends the run).
     */
    static Run run(String resource, int bodies, String until, long maxTicks, Map<String, Integer> extra,
                   java.util.function.Predicate<BuildJob> watch) {
        return run(resource, bodies, until, maxTicks, extra, watch, false);
    }

    /**
     * {@code asHeld}: the one body keeps the stage's whole inventory in hand, as the live body held it when the stage
     * was saved (a run's final checkpoint), instead of finding its materials in the chests.
     */
    static Run run(String resource, int bodies, String until, long maxTicks, Map<String, Integer> extra,
                   java.util.function.Predicate<BuildJob> watch, boolean asHeld) {
        return run(resource, bodies, until, maxTicks, extra, watch, asHeld, false);
    }

    /** The stage finished by a flying creative crew: empty hands, and the operator's chests stand there unopened. */
    static Run creative(String resource, int bodies, long maxTicks, java.util.function.Predicate<BuildJob> watch) {
        return run(resource, bodies, null, maxTicks, Map.of(), watch, false, true);
    }

    private static Run run(String resource, int bodies, String until, long maxTicks, Map<String, Integer> extra,
                           java.util.function.Predicate<BuildJob> watch, boolean asHeld, boolean creative) {
        Stage s = stage(resource);
        SimWorld world = s.world();
        yard(world);
        Map<String, Integer> kit = new TreeMap<>();
        Map<String, Integer> materials = new TreeMap<>();
        s.inventory().forEach((item, n) -> {
            if (asHeld || !SimItems.toolClass(item).equals("hand") || SimItems.isFood(item)) kit.put(item, n);
            else materials.put(item, n);
        });
        extra.forEach((item, n) -> materials.merge(item, n, Integer::sum));
        List<Cell> chests = stock(world, materials);
        Template t = template(s);
        BuildOptions options = until == null ? BuildOptions.defaults() : BuildOptions.defaults().withUntil(until);
        SimBuild b = new SimBuild(world, t, options, chests);
        b.job.adoptScaffolds(s.scaffolds());
        ReachRules rules = ReachRules.measured();
        List<Cell> spots = new ArrayList<>();
        for (int r = 0; r <= 3 && spots.size() < bodies; r++) {
            for (int dx = -r; dx <= r && spots.size() < bodies; dx++) {
                for (int dz = -r; dz <= r && spots.size() < bodies; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    Cell c = s.start().offset(dx, 0, dz);
                    if (rules.standable(world, c) && b.job.board().index(c) < 0 && !spots.contains(c)) spots.add(c);
                }
            }
        }
        for (int i = 0; i < bodies; i++) b.add("b" + i, spots.get(i), creative ? Map.of() : kit).creative(creative);
        long t0 = System.nanoTime();
        b.start();
        SimResult r = b.run(watch, maxTicks);
        long wall = (System.nanoTime() - t0) / 1_000_000;
        return new Run(bodies, r, b.job, chests, wall, b.rig.reach.floods(), b.rig.reach.floodMillis(),
            b.rig.reach.ways(), b.rig.reach.wayMillis(), left(b.job, world));
    }

    /**
     * A stage file holds the site box and the chests, nothing between them: the bots' start and the
     * chests stand in cells it never saved. Every cell it left unknown is made flat ground like the site's
     * own (grass at y 63, dirt below, air above), so a body can walk to a chest, and knows the ground below
     * as a live one does: with the world ending at y 50 a full-health body's drops reached the unknown from
     * every cell, and each plan was one step toward the edge.
     */
    static void yard(SimWorld world) {
        // MCB_BENCH_DROPS=entities: thrown items lie in the world, as in the game, so a body can hand its cells' items to a
        // teammate (Shares). The default world refuses a throw, which is the baseline the tables were taken in.
        if ("entities".equalsIgnoreCase(System.getenv("MCB_BENCH_DROPS"))) world.drops(SimWorld.DropMode.ENTITIES);
        world.rest(c -> c.y() < 63 ? "minecraft:dirt" : c.y() == 63 ? "minecraft:grass_block[snowy=false]" : BlockState.AIR);
    }

    /** Puts the materials in the stage's chests, and in new chests beside them when those are full. */
    static List<Cell> stock(SimWorld world, Map<String, Integer> materials) {
        List<Cell> chests = new ArrayList<>(CHESTS);
        Map<String, Integer> rest = new TreeMap<>(materials);
        for (Cell c : chests) fill(world.container(c).orElseThrow(), rest);
        ReachRules rules = ReachRules.measured();
        while (!rest.isEmpty()) {
            Cell c = chestSpot(world, rules, chests);
            world.putContainer(c, "minecraft:chest", Map.of());
            chests.add(c);
            fill(world.container(c).orElseThrow(), rest);
        }
        return chests;
    }

    /** An air cell on solid ground next to the chests, with ground a body can stand on beside it. */
    private static Cell chestSpot(SimWorld world, ReachRules rules, List<Cell> chests) {
        for (int r = 1; r <= 3; r++) {
            for (Cell near : chests) {
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        Cell c = near.offset(dx, 0, dz);
                        String below = world.state(c.offset(0, -1, 0));
                        if (chests.contains(c) || !rules.standable(world, c) || below == null) continue;
                        boolean side = false;
                        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                            Cell s = c.offset(d[0], 0, d[1]);
                            if (!chests.contains(s) && rules.standable(world, s)) side = true;
                        }
                        if (side) return c;
                    }
                }
            }
        }
        throw new IllegalStateException("no room for another chest by the stage's chests");
    }

    private static void fill(SimInventory chest, Map<String, Integer> rest) {
        for (String item : List.copyOf(rest.keySet())) {
            int n = rest.get(item);
            int added = chest.add(item, Math.min(n, chest.room(item)));
            if (added >= n) rest.remove(item);
            else rest.put(item, n - added);
        }
    }

    /** Template cells still not right, with why the job left them (its deferral, or the verdict). */
    static Map<Cell, String> left(BuildJob job, SimWorld world) {
        Map<Cell, String> out = new TreeMap<>();
        Map<Cell, Deferrals.Deferral> deferred = new LinkedHashMap<>();
        for (Map<String, Object> d : job.crew().deferrals.snapshot(job.now())) {
            Cell c = Cell.parse((String) d.get("cell"));
            deferred.put(c, new Deferrals.Deferral(c, (String) d.get("reason"), 0, 0));
        }
        BuildBoard board = job.board();
        Map<Cell, PlaceCell> plan = job.crew().work(job.now()).cells();
        for (Cell c : board.template().cells().keySet()) {
            Verdict v = board.verdict(c);
            if (v == Verdict.OK) continue;
            Deferrals.Deferral d = deferred.get(c);
            PlaceCell p = plan.get(c);
            String status = p == null ? "" : " " + p.status() + (p.gate() == null ? "" : "/" + p.gate());
            out.put(c, v + (d == null ? "" : " " + d.reason()) + status + " " + board.template().cells().get(c) + " now " + world.state(c));
        }
        return out;
    }

    /** The structure cells of the template that are not right yet. */
    static Map<Cell, String> structureLeft(Run run) {
        Map<Cell, String> out = new TreeMap<>();
        Map<Cell, PlaceCell> cells = run.job().crew().work(run.job().now()).cells();
        run.left().forEach((c, why) -> {
            PlaceCell p = cells.get(c);
            if (p != null && p.structure()) out.put(c, why);
        });
        return out;
    }
}
