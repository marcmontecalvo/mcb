package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A cell no stand reaches is set aside {@code no_stance} with the reasons the reach unit gave, in the snapshot and the events. */
class NoStanceRefusalsTest {
    static final String COBBLE = "minecraft:cobblestone";

    final MemoryWorld world = new MemoryWorld();
    final JobHub hub = new JobHub();
    final BuildRig rig = new BuildRig(world, hub);
    long tick;

    NoStanceRefusalsTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
    }

    /** A pillar twelve high: the body lays the lower part from the ground, the top is out of reach of every stand. */
    BuildJob start(BuildContext ctx, ScriptedBody body) {
        Map<Cell, String> pillar = new LinkedHashMap<>();
        for (int y = 65; y <= 76; y++) pillar.put(new Cell(0, y, 0), COBBLE);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(pillar), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(body));
        return job;
    }

    void run(ScriptedBody body, int ticks) {
        for (int i = 0; i < ticks; i++) {
            hub.tick(++tick);
            Puppet.play(body, world);
        }
    }

    static ScriptedBody body() {
        return new ScriptedBody("a").pose(Puppet.at(new Cell(0, 65, 3))).inventory(Puppet.items(COBBLE, 12));
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> stanceless(BuildJob job) {
        return ((List<Map<String, Object>>) job.snapshot().get("deferred")).stream()
            .filter(d -> d.get("reason").equals("no_stance")).toList();
    }

    @Test
    void theSnapshotAndTheEventSayWhyNoStandReachesTheCell() {
        BuildContext ctx = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(),
            ReachFixtures.blocks(), BuildRig.DIMENSION, BuildRig.NOWHERE);
        ScriptedBody body = body();
        BuildJob job = start(ctx, body);
        run(body, 60);

        List<Map<String, Object>> aside = stanceless(job);
        assertFalse(aside.isEmpty(), String.valueOf(job.snapshot()));
        Map<String, Integer> sum = new java.util.TreeMap<>();
        for (Map<String, Object> entry : aside) {
            @SuppressWarnings("unchecked")
            Map<String, Integer> why = (Map<String, Integer>) entry.get("refusals");
            assertFalse(why == null || why.isEmpty(), entry.toString());
            assertTrue(why.getOrDefault("unstandable", 0) > 0, why.toString());
            why.forEach((reason, n) -> sum.merge(reason, n, Integer::sum));
            // the event said the same when the cell was first set aside
            List<JobEvent> said = hub.events(0).stream().filter(e -> e.type().equals("job_no_stance")
                && e.data().get("cell").equals(entry.get("cell"))).toList();
            assertEquals(1, said.size(), "once per cell, not on every look: " + entry.get("cell"));
        }
        assertEquals(sum, job.snapshot().get("no_stance_refusals"), "the totals add the cells' counts");
    }

    @Test
    void aReachPortThatCannotSayLeavesTheEntryWithoutRefusals() {
        WorkReach mute = new WorkReach() {
            @Override public String check(Cell feet, BuildTask task) { return rig.reach.check(feet, task); }
            @Override public Spots spots(Cell from, java.util.Collection<BuildTask> tasks, java.util.Set<Cell> taken) {
                return rig.reach.spots(from, tasks, taken);
            }
            @Override public List<Cell> wayOut(Cell from, java.util.Map<Cell, String> placed, java.util.function.Predicate<Cell> out) {
                return rig.reach.wayOut(from, placed, out);
            }
            @Override public List<Cell> wayOut(Cell from, Map<Cell, String> placed, java.util.function.Predicate<Cell> out, int limit,
                    java.util.function.ToIntFunction<Cell> left, java.util.Set<Cell> dead) {
                return rig.reach.wayOut(from, placed, out, limit, left, dead);
            }
            @Override public Cell beyond(java.util.Collection<Cell> starts, Map<Cell, String> placed, java.util.Set<Cell> known, int limit,
                    java.util.function.Predicate<Cell> out) {
                return rig.reach.beyond(starts, placed, known, limit, out);
            }
            @Override public List<Cell> dropOut(Cell from, java.util.Map<Cell, String> placed,
                    java.util.function.Predicate<Cell> out, double health) {
                return rig.reach.dropOut(from, placed, out, health);
            }
            @Override public boolean harvests(String state, java.util.Set<String> carried) {
                return rig.reach.harvests(state, carried);
            }
            @Override public WorkReach with(java.util.Map<Cell, String> placed) {
                return rig.reach.with(placed);
            }
            @Override public com.vulpine.mcb.core.reach.ReachWorld world() { return rig.reach.world(); }
            @Override public Ways ways(Cell from) {
                return rig.reach.ways(from);
            }
        };
        ScriptedBody body = body();
        BuildJob job = start(new BuildContext(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, mute, c -> false, BuildRig.DIMENSION, BuildRig.NOWHERE), body);
        run(body, 60);
        List<Map<String, Object>> aside = stanceless(job);
        assertFalse(aside.isEmpty(), String.valueOf(job.snapshot()));
        for (Map<String, Object> entry : aside) assertFalse(entry.containsKey("refusals"));
        assertTrue(((Map<?, ?>) job.snapshot().get("no_stance_refusals")).isEmpty());
    }

    @Test
    void aFailureDeferralCarriesNoRefusals() {
        Deferrals d = new Deferrals();
        Cell c = new Cell(1, 65, 0);
        d.failed(c, "out_of_reach", 0);
        d.failed(c, "out_of_reach", 1);
        assertFalse(d.snapshot(2).getFirst().containsKey("refusals"));
        assertTrue(d.refusalTotals(2).isEmpty());
    }

    @Test
    void aRefreshKeepsTheReasonsAndAClearedCellDropsThem() {
        Deferrals d = new Deferrals();
        Cell c = new Cell(1, 65, 0);
        d.noStance(c, 0, Map.of("unstandable", 7));
        d.noStance(c, 10);
        assertEquals(Map.of("unstandable", 7), d.snapshot(11).getFirst().get("refusals"));
        d.done(c);
        d.noStance(c, 20);
        assertFalse(d.snapshot(21).getFirst().containsKey("refusals"));
    }
}
