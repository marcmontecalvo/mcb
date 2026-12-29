package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.sim.ReachRules;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimCosts;
import com.vulpine.mcb.core.sim.SimItems;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.sim.Stage;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The benches' phases ({@link StageBench}, {@link SiteBench}) set up the same way, cell for cell, but with
 * the {@link BodyTicks} recorder on and the walking speed as a knob: a run with instant walking shows what
 * order, claims and supply alone allow.
 */
final class PhaseRun {
    enum What { SITE, STRUCTURE, DETAILS, DETAILS_CLEANUP, DETAILS_NO_POTS, BUILD }

    /**
     * @param walkSpeed blocks per tick; 0 keeps the measured one
     * @param dx,dz     how far from the stage's own start the bodies begin: one run says little, since who gets where
     *                  first changes all that comes after it
     */
    record Setup(What what, int bodies, double walkSpeed, long maxTicks, int dx, int dz) {
        static Setup of(What what, int bodies) {
            return new Setup(what, bodies, 0, what == What.DETAILS_CLEANUP ? BuildBenchTest.DETAIL_CAP : BuildBenchTest.MAX_TICKS, 0, 0);
        }

        Setup walking(double blocksPerTick) {
            return new Setup(what, bodies, blocksPerTick, maxTicks, dx, dz);
        }

        Setup cap(long ticks) {
            return new Setup(what, bodies, walkSpeed, ticks, dx, dz);
        }

        Setup from(int dx, int dz) {
            return new Setup(what, bodies, walkSpeed, maxTicks, dx, dz);
        }

        String name() {
            return what.name().toLowerCase() + "_" + bodies + (walkSpeed > 0 ? "_fastwalk" : "");
        }
    }

    record Out(Setup setup, SimResult result, BuildJob job, BodyTicks ticks, List<SimBody> bodies, long wallMillis) {
        long length() {
            return result.ticks();
        }

        /** Template cells that are not right at the end, by verdict. */
        Map<Verdict, Integer> left() {
            Map<Verdict, Integer> out = new TreeMap<>();
            for (Verdict v : Verdict.values()) if (v != Verdict.OK && job.board().count(v) > 0) out.put(v, job.board().count(v));
            return out;
        }
    }

    private PhaseRun() {}

    static Out run(Setup setup) {
        return run(setup, (sim, job) -> {});
    }

    /** As {@link #run(Setup)}, with {@code probe} told of every tick after the recorder. */
    static Out run(Setup setup, java.util.function.BiConsumer<Simulation, BuildJob> probe) {
        boolean site = setup.what() == What.SITE;
        boolean structure = setup.what() == What.STRUCTURE, build = setup.what() == What.BUILD;
        Stage s = StageBench.stage(site || structure || build ? StageBench.SITE_READY : StageBench.STRUCTURE_DONE);
        SimWorld world = s.world();
        StageBench.yard(world);
        Template t = StageBench.template(s);
        if (setup.what() == What.DETAILS_NO_POTS) {
            // the two cells that cost two items each are left out: what is left of the waiting is not theirs
            Map<Cell, String> cells = new java.util.LinkedHashMap<>(t.cells());
            cells.values().removeIf(state -> state.startsWith("minecraft:potted_"));
            t = BuildRig.template(cells);
        }
        Site area = site ? Site.of(t, 1) : null;
        if (site) SiteBench.terrain(world, area);
        Map<String, Integer> kit = new TreeMap<>();
        Map<String, Integer> materials = new TreeMap<>();
        s.inventory().forEach((item, n) -> {
            if (!SimItems.toolClass(item).equals("hand") || SimItems.isFood(item)) kit.put(item, n);
            else materials.put(item, n);
        });
        if (setup.what() == What.DETAILS_CLEANUP || build) materials.merge("minecraft:oak_slab", 1, Integer::sum);
        List<Cell> chests = StageBench.stock(world, materials);
        SimCosts costs = setup.walkSpeed() > 0 ? SimCosts.measured().withWalkSpeed(setup.walkSpeed()) : SimCosts.measured();
        Simulation sim = new Simulation(world, costs, ReachRules.measured());
        BuildRig rig = new BuildRig(world, sim.hub(), c -> sim.occupant(c).isPresent());
        BuildOptions options = BuildOptions.defaults();
        if (site) options = options.withUntil(BuildOptions.UNTIL_SITE);
        if (structure) options = options.withUntil(BuildOptions.UNTIL_STRUCTURE);
        BuildJob job = rig.job(t, options);
        world.listen(job.changes());
        for (Cell c : chests) rig.ledger.addContainer(c);
        if (!site) job.adoptScaffolds(s.scaffolds());
        ReachRules rules = ReachRules.measured();
        List<Cell> spots = new ArrayList<>();
        for (int r = 0; r <= 4 && spots.size() < setup.bodies(); r++) {
            for (int dx = -r; dx <= r && spots.size() < setup.bodies(); dx++) {
                for (int dz = -r; dz <= r && spots.size() < setup.bodies(); dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    Cell c = s.start().offset(setup.dx() + dx, 0, setup.dz() + dz);
                    if (rules.standable(world, c) && job.board().index(c) < 0 && (area == null || !area.contains(c)) && !spots.contains(c)) spots.add(c);
                }
            }
        }
        for (int i = 0; i < setup.bodies(); i++) sim.addBody("b" + i, spots.get(i), kit);
        BodyTicks ticks = new BodyTicks();
        long t0 = System.nanoTime();
        sim.start(job);
        SimResult r = sim.runUntil(x -> {
            ticks.sample(sim, job);
            probe.accept(sim, job);
            if (job.status().terminal()) return true;
            return (setup.what() == What.DETAILS_CLEANUP || build) && BuildBenchTest.allDone(job);
        }, setup.maxTicks());
        return new Out(setup, r, job, ticks, List.copyOf(sim.bodies()), (System.nanoTime() - t0) / 1_000_000);
    }
}
