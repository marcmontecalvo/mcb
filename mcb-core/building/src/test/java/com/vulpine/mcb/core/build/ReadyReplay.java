package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.sim.ReachRules;
import com.vulpine.mcb.core.sim.SimCosts;
import com.vulpine.mcb.core.sim.SimItems;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.sim.Stage;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * How fast the ready work alone lets N hands go: no walking, no reach, no supply trip, no body in the way.
 * A hand takes the next ready layer task nobody works on, spends its measured ticks and takes another; the
 * pool is worked out again after every finished task, by the same rules the job uses ({@link Crew#work}).
 * With many hands the length is the longest chain of the order rules themselves.
 */
final class ReadyReplay {
    /** @param width ready tasks (worked on included) summed over the ticks, divided by the ticks */
    record Out(int hands, long ticks, int edits, long work, double width, int left, long structureDone) {
        double busy() {
            return (double) work / Math.max(1, ticks * hands);
        }
    }

    private record Running(BuildTask task, long done) {}

    private ReadyReplay() {}

    static Out run(PhaseRun.What what, int hands) {
        boolean site = what == PhaseRun.What.SITE;
        Stage s = StageBench.stage(site || what == PhaseRun.What.STRUCTURE ? StageBench.SITE_READY : StageBench.STRUCTURE_DONE);
        SimWorld world = s.world();
        StageBench.yard(world);
        Template t = StageBench.template(s);
        if (site) SiteBench.terrain(world, Site.of(t, 1));
        Map<String, Integer> tools = new TreeMap<>();
        Map<String, Integer> materials = new TreeMap<>();
        s.inventory().forEach((item, n) -> (SimItems.toolClass(item).equals("hand") ? materials : tools).put(item, n));
        materials.merge("minecraft:oak_slab", 1, Integer::sum);
        if (site) materials.merge("minecraft:dirt", 1000, Integer::sum); // the cuts' dirt, which the replay does not carry over
        List<Cell> chests = StageBench.stock(world, materials);
        Simulation sim = new Simulation(world, SimCosts.measured(), ReachRules.measured());
        BuildRig rig = new BuildRig(world, sim.hub(), sim.rules());
        BuildJob job = rig.job(t, BuildOptions.defaults());
        world.listen(job.changes());
        // every chest is known from the start, and the tools count as stock too (the planner asks for some)
        Map<String, Integer> all = new TreeMap<>(tools);
        for (Cell c : chests) world.container(c).orElseThrow().contents().forEach((item, n) -> all.merge(item, n, Integer::sum));
        rig.ledger.observe(chests.get(0), all, 0);
        if (!site) job.adoptScaffolds(s.scaffolds());
        Crew crew = job.crew();
        crew.phase(site ? Phase.SITE : Phase.STRUCTURE);
        List<Running> running = new ArrayList<>();
        Set<Cell> busy = new HashSet<>();
        Map<Cell, Integer> tries = new HashMap<>();
        long now = 0, worked = 0, width = 0, structureDone = -1;
        int edits = 0;
        while (now < 100_000) {
            List<BuildTask> ready = new ArrayList<>();
            for (BuildTask x : crew.work(now).pool().tasks()) {
                if (!x.reachOnly() && x.kind() != BuildTask.Kind.SCAFFOLD && !busy.contains(x.cell()) && tries.getOrDefault(x.cell(), 0) < 2) ready.add(x);
            }
            for (BuildTask x : ready) {
                if (running.size() >= hands) break;
                long ticks = x.kind() == BuildTask.Kind.BREAK ? Math.max(1, breakTicks(world.state(x.cell()).split("\\[")[0], tools)) : 1;
                running.add(new Running(x, now + ticks));
                busy.add(x.cell());
                tries.merge(x.cell(), 1, Integer::sum);
                worked += ticks;
            }
            if (running.isEmpty()) break;
            long next = running.stream().mapToLong(Running::done).min().orElseThrow();
            width += (next - now) * ready.size();
            now = next;
            for (Running r : List.copyOf(running)) {
                if (r.done() > now) continue;
                running.remove(r);
                busy.remove(r.task().cell());
                apply(world, crew.board, r.task());
                edits++;
            }
            if (structureDone < 0 && !site && crew.work(now).plan().places().stream().noneMatch(p -> p.structure())) structureDone = now;
        }
        BuildBoard b = crew.board;
        Map<String, Integer> stuck = new TreeMap<>();
        crew.work(now).plan().places().forEach(p -> stuck.merge((p.structure() ? "S " : "D ") + p.status(), 1, Integer::sum));
        crew.work(now).pool().tasks().forEach(x -> stuck.merge("pool " + x.kind() + (x.reachOnly() ? " above" : "") + (tries.getOrDefault(x.cell(), 0) >= 2 ? " tried" : ""), 1, Integer::sum));
        System.out.println("[order] " + what + " hands=" + hands + " stuck " + stuck + " shortfall " + crew.ledger().shortfall());
        crew.work(now).pool().tasks().stream().filter(x -> tries.getOrDefault(x.cell(), 0) >= 2).limit(5).forEach(x ->
            System.out.println("   tried " + x + " now " + world.state(x.cell()) + " wanted " + (b.index(x.cell()) < 0 ? "-" : b.target(b.index(x.cell())))));
        return new Out(hands, now, edits, worked, (double) width / Math.max(1, now),
            b.count(Verdict.PLACE) + b.count(Verdict.BREAK) + b.count(Verdict.USE), structureDone);
    }

    private static long breakTicks(String state, Map<String, Integer> tools) {
        long best = Long.MAX_VALUE;
        for (String tool : tools.keySet()) best = Math.min(best, SimCosts.measured().breakTicks(state, tool));
        return best == Long.MAX_VALUE ? 1 : best;
    }

    /** The cell as the template wants it (both halves of a door or bed come with the first), or air for a break. */
    private static void apply(SimWorld world, BuildBoard board, BuildTask t) {
        if (t.kind() == BuildTask.Kind.BREAK) {
            world.set(t.cell(), "minecraft:air");
            return;
        }
        int i = board.index(t.cell());
        world.set(t.cell(), i >= 0 ? board.target(i) : t.state());
        if (i < 0) return;
        String placed = board.target(i);
        for (Cell o : List.of(t.cell().offset(0, 1, 0), t.cell().offset(1, 0, 0), t.cell().offset(-1, 0, 0), t.cell().offset(0, 0, 1), t.cell().offset(0, 0, -1))) {
            int j = board.index(o);
            if (j < 0 || !placed.split("\\[")[0].equals(board.target(j).split("\\[")[0])) continue;
            if (placed.contains("half=lower") && board.target(j).contains("half=upper") || placed.contains("part=foot") && board.target(j).contains("part=head")) {
                world.set(o, board.target(j));
            }
        }
    }
}
