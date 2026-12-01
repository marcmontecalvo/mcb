package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.FaceBody;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.ScaffoldPhysics;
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
    enum What { SITE, STRUCTURE, DETAILS, DETAILS_CLEANUP, DETAILS_NO_POTS }

    /** @param walkSpeed blocks per tick; 0 keeps the measured one */
    record Setup(What what, int bodies, double walkSpeed, long maxTicks) {
        static Setup of(What what, int bodies) {
            return new Setup(what, bodies, 0, what == What.DETAILS_CLEANUP ? BuildBenchTest.DETAIL_CAP : BuildBenchTest.MAX_TICKS);
        }

        Setup walking(double blocksPerTick) {
            return new Setup(what, bodies, blocksPerTick, maxTicks);
        }

        Setup cap(long ticks) {
            return new Setup(what, bodies, walkSpeed, ticks);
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
        boolean site = setup.what() == What.SITE;
        boolean structure = setup.what() == What.STRUCTURE;
        Stage s = StageBench.stage(site || structure ? StageBench.SITE_READY : StageBench.STRUCTURE_DONE);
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
        if (setup.what() == What.DETAILS_CLEANUP) materials.merge("minecraft:oak_slab", 1, Integer::sum);
        List<Cell> chests = StageBench.stock(world, materials);
        SimCosts costs = setup.walkSpeed() > 0 ? SimCosts.measured().withWalkSpeed(setup.walkSpeed()) : SimCosts.measured();
        Simulation sim = new Simulation(world, costs, ReachRules.measured());
        BuildRig rig = new BuildRig(world, sim.hub(), sim.rules());
        BuildOptions options = BuildOptions.defaults();
        if (site) options = options.withUntil(BuildOptions.UNTIL_SITE);
        if (structure) options = options.withUntil(BuildOptions.UNTIL_STRUCTURE);
        BuildJob job = rig.job(t, options);
        world.listen(job.changes());
        ScaffoldPhysics physics = new ScaffoldPhysics(world, Facts.vanilla(), sim);
        world.listen(physics);
        for (Cell c : chests) rig.ledger.addContainer(c);
        if (!site) job.adoptScaffolds(s.scaffolds());
        ReachRules rules = ReachRules.measured();
        List<Cell> spots = new ArrayList<>();
        for (int r = 0; r <= 4 && spots.size() < setup.bodies(); r++) {
            for (int dx = -r; dx <= r && spots.size() < setup.bodies(); dx++) {
                for (int dz = -r; dz <= r && spots.size() < setup.bodies(); dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    Cell c = s.start().offset(dx, 0, dz);
                    if (rules.standable(world, c) && job.board().index(c) < 0 && (area == null || !area.contains(c)) && !spots.contains(c)) spots.add(c);
                }
            }
        }
        List<FaceBody> members = new ArrayList<>();
        for (int i = 0; i < setup.bodies(); i++) {
            SimBody b = sim.addBody("b" + i, spots.get(i), kit);
            members.add(new FaceBody(b, sim, rig.reach));
        }
        BodyTicks ticks = new BodyTicks();
        long t0 = System.nanoTime();
        sim.start(job, List.of());
        for (FaceBody b : members) sim.hub().join(job.id(), b);
        SimResult r = sim.runUntil(x -> {
            physics.drop();
            ticks.sample(sim, job);
            if (job.status().terminal()) return true;
            return setup.what() == What.DETAILS_CLEANUP && BuildBenchTest.onlyPotsLeft(job);
        }, setup.maxTicks());
        return new Out(setup, r, job, ticks, List.copyOf(sim.bodies()), (System.nanoTime() - t0) / 1_000_000);
    }
}
