package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The job and its workers with scripted bodies on an in-memory world: claims, failures, members coming and going. */
class BuildJobTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String COBBLE = "minecraft:cobblestone";
    static final String STONE = "minecraft:stone";

    final MemoryWorld world = new MemoryWorld();
    final JobHub hub = new JobHub();
    final BuildRig rig = new BuildRig(world, hub);
    long tick;

    BuildJobTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), STONE);
    }

    /** A row of planks along x at y 65, z 0. */
    static Map<Cell, String> row(int n) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < n; x++) cells.put(new Cell(x, 65, 0), PLANKS);
        return cells;
    }

    BuildJob start(Map<Cell, String> cells, ScriptedBody... bodies) {
        return start(cells, BuildOptions.defaults(), bodies);
    }

    BuildJob start(Map<Cell, String> cells, BuildOptions options, ScriptedBody... bodies) {
        BuildJob job = rig.job(BuildRig.template(cells), options);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(bodies));
        return job;
    }

    static ScriptedBody body(String id, Cell feet, Object... items) {
        return new ScriptedBody(id).pose(Puppet.at(feet)).inventory(Puppet.items(items));
    }

    void step() {
        hub.tick(++tick);
    }

    /** Ticks, playing every running action as a success, until the job ends or {@code max} ticks. */
    void run(BuildJob job, int max, ScriptedBody... bodies) {
        for (int i = 0; i < max && !job.status().terminal(); i++) {
            step();
            for (ScriptedBody b : bodies) Puppet.play(b, world);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> bodyStats(BuildJob job, String id) {
        return (Map<String, Object>) ((Map<String, Object>) job.snapshot().get("bodies")).get(id);
    }

    static long placesAt(ScriptedBody b, Cell c) {
        return b.calls().stream().filter(k -> k.op().equals("placeBlock") && k.args().get(0).equals(c)).count();
    }

    @Test
    void claimsKeepTwoWorkersOffOneCell() {
        Cell cell = new Cell(2, 65, 0);
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4);
        ScriptedBody b = body("b", new Cell(3, 65, 2), PLANKS, 4);
        BuildJob job = start(Map.of(cell, PLANKS), a, b);
        step();
        assertEquals(1, placesAt(a, cell) + placesAt(b, cell));
        assertTrue(rig.claims.owner(ClaimKey.cell(cell), tick).isPresent());
        run(job, 20, a, b);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(PLANKS, world.state(cell));
    }

    @Test
    void twoWorkersSplitARow() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 8);
        ScriptedBody b = body("b", new Cell(5, 65, 2), PLANKS, 8);
        BuildJob job = start(row(6), a, b);
        step();
        // both start an edit on the first tick, on different cells
        assertEquals("placeBlock", a.calls().getLast().op());
        assertEquals("placeBlock", b.calls().getLast().op());
        assertFalse(a.calls().getLast().args().get(0).equals(b.calls().getLast().args().get(0)));
        run(job, 40, a, b);
        assertEquals(JobStatus.DONE, job.status());
        assertTrue((int) bodyStats(job, "a").get("placed") > 0);
        assertTrue((int) bodyStats(job, "b").get("placed") > 0);
    }

    @Test
    void failedPlaceWhoseCellNowMatchesCountsAsAlready() {
        Cell cell = new Cell(2, 65, 0);
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4);
        BuildJob job = start(Map.of(cell, PLANKS), a);
        step();
        world.set(cell, PLANKS); // a person got there first
        a.last().fail("occupied", "");
        step();
        assertEquals(1, bodyStats(job, "a").get("already"));
        assertEquals(Map.of(), bodyStats(job, "a").get("failed"));
        assertEquals(JobStatus.DONE, job.status());
    }

    @Test
    void repeatedFailuresDeferTheCellJobWide() {
        Cell cell = new Cell(2, 65, 0);
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4);
        BuildJob job = start(Map.of(cell, PLANKS, new Cell(8, 65, 0), PLANKS), a);
        step();
        assertEquals(1, placesAt(a, cell));
        a.last().fail("occupied", "");
        step(); // one failure does not set it aside: the worker tries again
        assertFalse(job.crew().deferrals.deferred(cell, tick));
        assertEquals(2, placesAt(a, cell));
        a.last().fail("occupied", "");
        step();
        assertTrue(job.crew().deferrals.deferred(cell, tick));
        // meanwhile the worker goes on with the other cell
        assertTrue(a.calls().getLast().op().equals("goTo") || a.calls().getLast().args().get(0).equals(new Cell(8, 65, 0)));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> listed = (List<Map<String, Object>>) job.snapshot().get("deferred");
        assertEquals(cell.text(), listed.getFirst().get("cell"));
    }

    /**
     * A cell whose place fails the same way every time is not tried forever, nor skipped for good (Python's
     * MAX_CELL_STALLS): the job builds the rest, tries the cell from other stands, at most {@link Deferrals#TRIES} times
     * from any one, and when nothing works it ends FAILED with the cell and the failure.
     */
    @Test
    void aCellThatAlwaysFailsEndsTheJobNamingIt() {
        Cell bad = new Cell(2, 65, 0);
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 8);
        BuildJob job = start(row(4), a);
        Map<Cell, Integer> triesFrom = new LinkedHashMap<>();
        int seen = 0;
        for (int i = 0; i < 20_000 && !job.status().terminal(); i++) {
            step();
            if (a.calls().isEmpty() || a.last().status() != com.vulpine.mcb.core.body.Action.Status.RUNNING) continue;
            ScriptedBody.Call call = a.calls().getLast();
            if (call.op().equals("placeBlock") && call.args().get(0).equals(bad)) {
                if (a.calls().size() > seen) triesFrom.merge(a.pose().cell(), 1, Integer::sum);
                seen = a.calls().size();
                a.last().fail("out_of_reach", "");
            } else {
                Puppet.play(a, world);
            }
        }
        assertEquals(JobStatus.FAILED, job.status(), String.valueOf(job.snapshot()));
        for (int x : new int[] {0, 1, 3}) assertEquals(PLANKS, world.state(new Cell(x, 65, 0)));
        assertEquals("stalled", job.snapshot().get("stop"));
        assertTrue(String.valueOf(job.snapshot().get("stall_reason")).contains(bad.text() + ": out_of_reach"),
            String.valueOf(job.snapshot().get("stall_reason")));
        assertTrue(triesFrom.size() > 1, "another stand is tried: " + triesFrom);
        assertTrue(triesFrom.values().stream().allMatch(n -> n <= Deferrals.TRIES), "the same stand again and again: " + triesFrom);
        assertTrue(tick < 2 * com.vulpine.mcb.core.job.StallWatch.DEAD_TICKS, "ended at tick " + tick);
    }

    @Test
    void raiseLooksAgainOnlyAtCellsNoStanceReached() {
        Deferrals d = new Deferrals();
        Cell stanceless = new Cell(0, 70, 0);
        Cell failed = new Cell(9, 65, 0);
        assertFalse(d.raise(), "nothing set aside, nothing to raise");
        d.noStance(stanceless, 0);
        d.failed(failed, "out_of_reach", 0);
        d.failed(failed, "out_of_reach", 1);
        long generation = d.generation();
        assertTrue(d.raise());
        assertFalse(d.deferred(stanceless, 2));
        assertTrue(d.deferred(failed, 2), "a failure waits out its backoff");
        assertTrue(d.generation() > generation);
        assertFalse(d.raise());
    }

    @Test
    void deferralExpiresAndBacksOff() {
        Deferrals d = new Deferrals();
        Cell c = new Cell(1, 2, 3);
        assertFalse(d.failed(c, "out_of_reach", 10));
        assertTrue(d.failed(c, "out_of_reach", 11));
        assertTrue(d.deferred(c, 11 + Deferrals.BACKOFF - 1));
        assertFalse(d.deferred(c, 11 + Deferrals.BACKOFF));
        assertTrue(d.active(11 + Deferrals.BACKOFF).isEmpty());
        // the second time it waits twice as long
        d.failed(c, "out_of_reach", 500);
        d.failed(c, "out_of_reach", 501);
        assertTrue(d.deferred(c, 501 + 2 * Deferrals.BACKOFF - 1));
        // a change next to it clears it at once
        d.changed(c.offset(1, 0, 0));
        assertFalse(d.deferred(c, 502));
        // a stand that failed is avoided for a while, then forgotten
        d.avoid(c, c.offset(0, 0, 2), 0);
        assertTrue(d.avoided(c, c.offset(0, 0, 2), Deferrals.AVOID_TICKS - 1));
        assertFalse(d.onlyNoStance(1));
        d.prune(Deferrals.AVOID_TICKS);
        assertFalse(d.avoided(c, c.offset(0, 0, 2), Deferrals.AVOID_TICKS));
        d.noStance(c, 0);
        assertTrue(d.onlyNoStance(1));
        d.done(c);
        assertTrue(d.snapshot(1).isEmpty());
    }

    @Test
    void joinAndLeaveMidPhase() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 16);
        ScriptedBody b = body("b", new Cell(7, 65, 2), PLANKS, 16);
        BuildJob job = start(row(10), a);
        run(job, 3, a);
        assertFalse(job.status().terminal());
        hub.join(BuildRig.JOB, b);
        run(job, 3, a, b);
        assertTrue(hub.leave(BuildRig.JOB, "a"));
        assertTrue(rig.claims.keysOf("a", tick).isEmpty());
        run(job, 200, b);
        assertEquals(JobStatus.DONE, job.status());
        assertTrue((int) bodyStats(job, "a").get("placed") > 0);
        assertTrue((int) bodyStats(job, "b").get("placed") > 0);
        assertEquals("left", bodyStats(job, "a").get("state"));
        for (Cell c : row(10).keySet()) assertEquals(PLANKS, world.state(c));
    }

    /**
     * The server takes a dead body out of its job. With nobody left the job fails naming it, as a gather does; it
     * ran on with no crew for 100 minutes after a cave spider killed the only body (house-large run
     * 20261207T040005699536Z).
     */
    @Test
    void aJobWhoseLastBodyDiesFailsNamingTheDeath() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 16);
        BuildJob job = start(row(10), a);
        run(job, 3, a);
        a.vitals(new Vitals(0, 20, 20, 0));
        assertTrue(hub.leave(BuildRig.JOB, "a"));
        run(job, 3);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("died", job.snapshot().get("stop"));
        assertEquals("died", bodyStats(job, "a").get("state"));
    }

    /** A body taken off the job alive (disconnected, sent elsewhere) leaves nobody to build either. */
    @Test
    void aJobWhoseLastBodyLeavesFailsNamingIt() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 16);
        BuildJob job = start(row(10), a);
        run(job, 3, a);
        assertTrue(hub.leave(BuildRig.JOB, "a"));
        run(job, 3);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("left", job.snapshot().get("stop"));
    }

    @Test
    void stalledWorkerLeavesAndAnotherFinishes() {
        Cell near = new Cell(0, 65, 0);
        Cell far = new Cell(14, 65, 0);
        // a is far from both cells and none of its walks get anywhere; b is busy on the near cell
        ScriptedBody a = body("a", new Cell(14, 65, 14), PLANKS, 4);
        ScriptedBody b = body("b", new Cell(0, 65, 2), PLANKS, 4);
        BuildJob job = start(Map.of(near, PLANKS, far, PLANKS), b, a);
        long cursor = hub.cursor();
        boolean left = false;
        for (int i = 0; i < 6000 && !left; i++) {
            step();
            if (!a.calls().isEmpty() && a.last().status() == com.vulpine.mcb.core.body.Action.Status.RUNNING) {
                a.last().fail("unreachable", "");
            }
            left = hub.jobOf("a").isEmpty();
        }
        assertTrue(left, "the stall rule took a out");
        List<String> types = new ArrayList<>();
        for (JobEvent e : hub.events(cursor)) types.add(e.type());
        assertTrue(types.contains("job_worker_stalled"));
        assertNotNull(job.snapshot().get("stall_reason"));
        assertFalse(job.status().terminal());
        Puppet.play(b, world);
        run(job, 400, b);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(PLANKS, world.state(far));
    }

    @Test
    void lastMemberStallingFailsTheJob() {
        ScriptedBody a = body("a", new Cell(14, 65, 14), PLANKS, 4);
        BuildJob job = start(Map.of(new Cell(0, 65, 0), PLANKS), a);
        for (int i = 0; i < 6000 && !job.status().terminal(); i++) {
            step();
            if (!a.calls().isEmpty() && a.last().status() == com.vulpine.mcb.core.body.Action.Status.RUNNING) {
                a.last().fail("unreachable", "");
            }
        }
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("stalled", job.snapshot().get("stop"));
    }

    @Test
    void doorsGoInLast() {
        String lower = "minecraft:oak_door[facing=south,half=lower,hinge=right,open=false,powered=false]";
        String upper = "minecraft:oak_door[facing=south,half=upper,hinge=right,open=false,powered=false]";
        Map<Cell, String> cells = new LinkedHashMap<>(row(4));
        cells.put(new Cell(4, 65, 0), lower);
        cells.put(new Cell(4, 66, 0), upper);
        ScriptedBody a = body("a", new Cell(2, 65, 2), PLANKS, 8, "minecraft:oak_door", 1);
        BuildJob job = start(cells, a);
        run(job, 100, a);
        assertEquals(JobStatus.DONE, job.status());
        List<ScriptedBody.Call> places = a.calls().stream().filter(k -> k.op().equals("placeBlock")).toList();
        assertTrue(((String) places.getLast().args().get(1)).startsWith("minecraft:oak_door"));
    }

    @Test
    void wrongBlockInATemplateCellIsBrokenAndReplaced() {
        Cell cell = new Cell(2, 65, 0);
        world.set(cell, COBBLE);
        // cobblestone gives way only to a pickaxe, so the body carries one
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4, "minecraft:wooden_pickaxe", 1);
        BuildJob job = start(Map.of(cell, PLANKS), a);
        run(job, 20, a);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals("breakBlock", a.calls().getFirst().op());
        assertEquals(1, bodyStats(job, "a").get("broken"));
        assertEquals(1, bodyStats(job, "a").get("placed"));
        assertEquals(PLANKS, world.state(cell));
    }

    @Test
    void correctBlockBySomeoneElseIsAccepted() {
        Map<Cell, String> cells = row(3);
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4);
        BuildJob job = start(cells, a);
        world.set(new Cell(0, 65, 0), PLANKS);
        world.set(new Cell(1, 65, 0), PLANKS);
        run(job, 20, a);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(1, bodyStats(job, "a").get("placed"));
    }

    @Test
    void foreignBlockIsReportedAndLeftAlone() {
        Cell foreign = new Cell(1, 65, -1); // inside the watch margin, not in the template
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 8);
        BuildJob job = start(row(3), a);
        long cursor = hub.cursor();
        // it turns up while building, after the site was passed (site prep would cut a block it finds in its area)
        for (int i = 0; i < 10 && !((Map<?, ?>) job.snapshot().get("milestones")).containsKey("site_ready"); i++) run(job, 1, a);
        assertTrue(((Map<?, ?>) job.snapshot().get("milestones")).containsKey("site_ready"));
        world.set(foreign, COBBLE);
        run(job, 30, a);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(COBBLE, world.state(foreign));
        assertTrue(a.calls().stream().noneMatch(k -> k.op().equals("breakBlock")));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> listed = (List<Map<String, Object>>) job.snapshot().get("foreign");
        assertEquals(foreign.text(), listed.getFirst().get("cell"));
        assertTrue(hub.events(cursor).stream().anyMatch(e -> e.type().equals("job_foreign")));
    }

    @Test
    void untilStructureStopsAtTheMilestone() {
        Map<Cell, String> cells = new LinkedHashMap<>(row(2));
        cells.put(new Cell(0, 66, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4, "minecraft:lantern", 1);
        BuildJob job = start(cells, BuildOptions.defaults().withUntil(BuildOptions.UNTIL_STRUCTURE), a);
        run(job, 30, a);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals("until_structure", job.snapshot().get("stop"));
        @SuppressWarnings("unchecked")
        Map<String, Object> milestones = (Map<String, Object>) job.snapshot().get("milestones");
        assertTrue(milestones.containsKey("structure_done"));
        assertTrue(BlockState.isAir(world.state(new Cell(0, 66, 0))));
    }

    @Test
    void protectedCellsAreNeverTouched() {
        Cell kept = new Cell(1, 65, 0);
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4);
        BuildJob job = start(row(3), BuildOptions.defaults().withProtected(java.util.Set.of(kept)), a);
        run(job, 100, a);
        assertEquals(0, placesAt(a, kept));
        assertTrue(BlockState.isAir(world.state(kept)));
    }

    @Test
    void walkRulesCarryOnlyProtectedCellsAndReservedItems() {
        Cell kept = new Cell(5, 65, 5);
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4);
        BuildJob job = start(row(3), BuildOptions.defaults().withProtected(java.util.Set.of(kept)), a);
        step();
        WalkRules rules = job.walkRules();
        assertTrue(rules.protectedCells().contains(kept));
        assertTrue(rules.protectedCells().contains(new Cell(0, 65, 0)));
        assertFalse(rules.protectedCells().contains(new Cell(9, 65, 9)));
        assertTrue(rules.reserved().getOrDefault(PLANKS, 0) >= 1, String.valueOf(rules.reserved()));
        assertTrue(rules.costlyCells().isEmpty() && rules.keepShut().isEmpty() && !rules.noFallDamage(), rules.toString());
        run(job, 100, a);
        assertTrue(job.reservedItems().isEmpty(), String.valueOf(job.reservedItems()));
    }

    static List<WalkRules> walksOf(ScriptedBody b) {
        return b.calls().stream().filter(c -> c.op().equals("goTo")).map(c -> (WalkRules) c.args().get(1)).toList();
    }

    @Test
    void aWorkersWalksAreMadeUnderTheJobsRules() {
        Cell kept = new Cell(5, 65, 5);
        ScriptedBody a = body("a", new Cell(12, 65, 12), PLANKS, 4);
        BuildJob job = start(row(3), BuildOptions.defaults().withProtected(Set.of(kept)), a);
        step();
        List<WalkRules> walks = walksOf(a);
        assertEquals(1, walks.size(), "the row is out of reach: the first thing it does is walk");
        assertEquals(job.walkRules().withPurpose(WalkPurpose.BUILD), walks.get(0));
        assertTrue(walks.get(0).protectedCells().contains(kept));
        assertTrue(walks.get(0).reserved().getOrDefault(PLANKS, 0) >= 1, walks.toString());
    }

    @Test
    void theJobHandsOutOneRulesObjectWhileNothingItDependsOnChanges() {
        ScriptedBody a = body("a", new Cell(12, 65, 12), PLANKS, 4);
        BuildJob job = start(row(3), a);
        step();
        WalkRules first = job.walkRules();
        assertSame(first, job.walkRules());
        step();
        assertSame(first, job.walkRules(), "a tick with no edit and no new chest leaves the rules as they were");
        assertEquals(first.withPurpose(WalkPurpose.BUILD), walksOf(a).get(0),
                "the walk was made under the rules the job hands out, tagged as a build walk");
    }

    @Test
    void aChestLearntMakesNewRulesThatProtectIt() {
        ScriptedBody a = body("a", new Cell(12, 65, 12), PLANKS, 4);
        BuildJob job = start(row(3), a);
        step();
        WalkRules before = job.walkRules();
        Cell chest = new Cell(12, 65, 14);
        world.set(chest, "minecraft:chest[facing=north,type=single,waterlogged=false]");
        rig.ledger.addContainer(chest);
        WalkRules after = job.walkRules();
        assertNotSame(before, after);
        assertTrue(after.protectedCells().contains(chest));
        assertFalse(before.protectedCells().contains(chest), "the earlier rules stay as they were");
        assertSame(after, job.walkRules());
    }

    @Test
    void whatTheJobHasPlacedMakesNewRulesThatReserveLess() {
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4);
        BuildJob job = start(row(3), a);
        step();
        WalkRules before = job.walkRules();
        assertTrue(before.reserved().getOrDefault(PLANKS, 0) >= 1, before.toString());
        run(job, 100, a);
        WalkRules after = job.walkRules();
        assertNotSame(before, after);
        assertTrue(after.reserved().isEmpty(), after.toString());
        assertSame(after, job.walkRules());
    }

    @Test
    void aFetchForTheJobWalksUnderTheJobsRulesToo() {
        Cell chest = new Cell(12, 65, 12);
        world.set(chest, "minecraft:chest[facing=north,type=single,waterlogged=false]");
        rig.ledger.addContainer(chest);
        ScriptedBody a = body("a", new Cell(0, 65, 3));
        BuildJob job = start(row(3), a);
        step();
        List<WalkRules> walks = walksOf(a);
        assertEquals(1, walks.size(), "it carries nothing: it goes to the chest");
        assertEquals(job.protectedCells(), walks.get(0).protectedCells());
    }

    @Test
    void cancelEndsTheJobAndFreesClaims() {
        ScriptedBody a = body("a", new Cell(1, 65, 2), PLANKS, 4);
        BuildJob job = start(row(3), a);
        step();
        assertTrue(hub.cancel(BuildRig.JOB, "test"));
        assertEquals(JobStatus.CANCELLED, job.status());
        assertTrue(rig.claims.keysOf("a", tick).isEmpty());
        assertEquals("cancelled", job.snapshot().get("stop"));
    }

    /**
     * A temporary block sealed in unbreakable rock has no way to it that can be made: the house is done, the job
     * says so and names the block it left and why, rather than failing "blocked".
     */
    @Test
    void anUnreachableScaffoldIsLeftAfterTwoCleanupRoundsAndTheJobEnds() {
        Map<Cell, String> house = row(2);
        house.forEach(world::set);
        Cell stray = new Cell(8, 66, 8);
        world.set(stray, STONE);
        for (int[] d : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
            world.set(stray.offset(d[0], d[1], d[2]), "minecraft:bedrock");
        }
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 2);
        BuildJob job = start(house, a);
        job.adoptScaffolds(List.of(stray));
        run(job, 3000, a);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals("done", job.snapshot().get("stop"));
        assertEquals(STONE, world.state(stray), "it is left standing");
        String left = String.valueOf(job.snapshot().get("leftover"));
        assertTrue(left.contains(stray.text()) && left.contains("reason="), left);
    }

    /** The body's first walk digs a hole in the yard on its way, as a walk through the ground does. */
    ScriptedBody digger(Cell hole, Object... items) {
        ScriptedBody a = body("a", new Cell(8, 65, 8), items);
        boolean[] dug = {false};
        a.onCall(call -> {
            if (!call.op().equals("goTo") || dug[0]) return;
            dug[0] = true;
            call.handle().broke(hole, world.state(hole));
            world.set(hole, BlockState.AIR);
        });
        return a;
    }

    /** Ground a job's own walk dug out round the house is filled before the house is called done. */
    @Test
    void aHoleTheJobsWalkDugIsFilledBeforeTheJobEnds() {
        Cell hole = new Cell(6, 64, 6);
        ScriptedBody a = digger(hole, PLANKS, 2, COBBLE, 2);
        BuildJob job = start(row(2), a);
        run(job, 400, a);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals(COBBLE, world.state(hole), "stone comes back as the cobblestone it dropped");
        assertEquals(1, placesAt(a, hole));
        assertEquals(List.of(), job.snapshot().get("unrestored"));
    }

    /** With nothing to fill it the house is still done, and the hole is named. */
    @Test
    void aHoleNothingHeldCanFillIsNamedAndTheJobIsDone() {
        Cell hole = new Cell(6, 64, 6);
        ScriptedBody a = digger(hole, PLANKS, 2);
        long cursor = hub.cursor();
        BuildJob job = start(row(2), a);
        run(job, 3000, a);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals("done", job.snapshot().get("stop"));
        assertEquals(BlockState.AIR, world.state(hole));
        List<JobEvent> named = hub.events(cursor).stream().filter(e -> e.type().equals("job_unrestored")).toList();
        assertEquals(1, named.size());
        String cells = String.valueOf(named.getFirst().data().get("cells"));
        assertTrue(cells.contains(hole.text()) && cells.contains("not held: minecraft:stone"), cells);
        assertEquals(named.getFirst().data().get("cells"), job.snapshot().get("unrestored"));
    }

    @Test
    void whatItBuildsProtectsAndScaffoldsIsTheJobsOwn() {
        Cell kept = new Cell(9, 65, 9), prop = new Cell(1, 66, 5);
        BuildJob job = start(row(3), BuildOptions.defaults().withProtected(Set.of(kept)), body("a", new Cell(1, 65, 2)));
        world.set(prop, STONE);
        job.adoptScaffolds(List.of(prop));
        for (Cell own : List.of(new Cell(0, 65, 0), kept, prop)) assertTrue(hub.ownedByOther("g", "minecraft:overworld", own), own.text());
        assertFalse(hub.ownedByOther("g", "minecraft:overworld", new Cell(5, 65, 5)));
        assertFalse(hub.ownedByOther(BuildRig.JOB, "minecraft:overworld", kept));
    }

    @Test
    void aSuspendedWorkerGivesItsCellBackAndTheOtherBuildsIt() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 8);
        ScriptedBody b = body("b", new Cell(5, 65, 2), PLANKS, 8);
        BuildJob job = start(row(6), a, b);
        step();
        Cell held = (Cell) a.calls().getLast().args().get(0);
        assertEquals("a", rig.claims.owner(ClaimKey.cell(held), tick).orElseThrow());
        int aCalls = a.calls().size();
        long aPlaced = placesAt(a, held);

        StopTicket ofA = Held.by(hub, "defend", "a");
        step();
        assertFalse(rig.claims.owner(ClaimKey.cell(held), tick).map("a"::equals).orElse(false), "its cell is free");
        run(job, 60, b);
        assertEquals(aCalls, a.calls().size(), "nothing is asked of a suspended body");
        assertEquals(aPlaced, placesAt(a, held));
        for (int x = 0; x < 6; x++) assertEquals(PLANKS, world.state(new Cell(x, 65, 0)), "the other body built the whole row");
        assertEquals(JobStatus.RUNNING, job.status(), "the one that is away still has planks to put back");
        ofA.cancel();
        run(job, 200, a, b);
        assertEquals(JobStatus.DONE, job.status());
    }

    @Test
    void aResumedWorkerTakesCellsLikeAFreshJoiner() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 8);
        ScriptedBody b = body("b", new Cell(5, 65, 2), PLANKS, 8);
        BuildJob job = start(row(6), a, b);
        step();
        StopTicket ofA = Held.by(hub, "defend", "a");
        step();
        int aCalls = a.calls().size();
        step();
        StopTicket ofB = Held.by(hub, "defend", "b");
        step();
        for (int i = 0; i < 5; i++) step();
        assertEquals(JobStatus.RUNNING, job.status(), "the job waits while every body is with the guard");
        ofA.cancel();
        run(job, 60, a);
        assertTrue(a.calls().size() > aCalls, "the resumed body works again");
        ofB.cancel();
        run(job, 60, a, b);
        assertEquals(JobStatus.DONE, job.status());
    }

    /** The only body is killed while the guard has it: the job fails naming the death, as when a worker dies. */
    @Test
    void theLastBodyDyingWhileDefendingFailsNamingTheDeath() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 16);
        BuildJob job = start(row(10), a);
        run(job, 3, a);
        StopTicket ofA = Held.by(hub, "defend", "a");
        step();
        a.vitals(new Vitals(0, 20, 20, 0));
        assertTrue(hub.leave(BuildRig.JOB, "a"));
        run(job, 3);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("died", job.snapshot().get("stop"));
    }

    @Test
    void aResumedJobDoesNotAdoptACellTheTemplateAlreadyWants() {
        Cell built = new Cell(0, 65, 0), temporary = new Cell(1, 66, 5);
        BuildJob job = start(row(3), body("a", new Cell(1, 65, 2)));
        world.set(built, PLANKS);
        world.set(temporary, STONE);
        job.adoptScaffolds(List.of(built, temporary));
        assertEquals(Set.of(temporary), job.crew().board.scaffolds().keySet());
    }

    /** The only stands for a cell are ones a walk missed from: nothing reaches it now, so it is set aside at once. */
    @Test
    void aCellWhoseOnlyStandsKeepFailingIsSetAsideNotCountedReached() {
        Cell cell = new Cell(2, 65, 0);
        ScriptedBody a = body("a", new Cell(1, 65, 6), PLANKS, 4);
        BuildJob job = start(Map.of(cell, PLANKS), a);
        Deferrals deferrals = job.crew().deferrals;
        for (int x = -6; x <= 10; x++) {
            for (int z = -8; z <= 8; z++) {
                for (int y = 63; y <= 68; y++) {
                    for (int miss = 0; miss < Deferrals.SPENT; miss++) deferrals.avoid(cell, new Cell(x, y, z), 1);
                }
            }
        }
        step();
        assertTrue(deferrals.stanceless(cell, tick), String.valueOf(job.snapshot()));
    }

    static List<Object> shareWaits(JobHub hub, String bodyId) {
        return hub.events(0).stream().filter(e -> e.type().equals("job_wait") && "share_done".equals(e.data().get("reason"))
            && bodyId.equals(e.data().get("body"))).map(e -> (Object) e).toList();
    }

    /** One body's edit hangs while its teammate has nothing left: the teammate's wait is named, once a stretch. */
    @Test
    void anIdleTeammateOfAWorkingBodyIsReportedOnceAStretch() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 8);
        ScriptedBody b = body("b", new Cell(1, 65, 2), PLANKS, 8);
        start(row(2), a, b);
        step();
        Cell mine = (Cell) b.calls().getLast().args().get(0);
        Puppet.play(b, world);
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS; i++) step();
        assertEquals(1, shareWaits(hub, "b").size());
        assertEquals(List.of(), shareWaits(hub, "a"));
        world.set(mine, BlockState.AIR); // its cell is to be done again
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS && !Puppet.play(b, world); i++) step();
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS; i++) step();
        assertEquals(2, shareWaits(hub, "b").size());
    }

    @Test
    void aWholeCrewStandingIdleWaitsForNobodysShare() {
        ScriptedBody a = body("a", new Cell(0, 65, 2));
        ScriptedBody b = body("b", new Cell(1, 65, 2));
        start(row(2), a, b);
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS; i++) step();
        assertEquals(List.of(), shareWaits(hub, "a"));
        assertEquals(List.of(), shareWaits(hub, "b"));
    }

    /** A single geometry miss off-centre from the only stand must set the cell no_stance at once instead of idling 400 ticks. */
    @Test
    void aSingleGeometryMissFromTheOnlyStandSetsTheCellNoStanceAtOnce() {
        Cell target = new Cell(2, 65, 0);
        Cell stand = new Cell(1, 65, 2);
        WorkReach onlyStand = new WorkReach() {
            private boolean exact(com.vulpine.mcb.core.body.Pose pose) {
                return pose.cell().equals(stand)
                    && Math.abs(pose.x() - stand.x() - 0.5) <= 0.05
                    && Math.abs(pose.z() - stand.z() - 0.5) <= 0.05;
            }
            @Override public String check(Cell feet, BuildTask t) { return feet.equals(stand) ? null : "out_of_reach"; }
            @Override public String check(com.vulpine.mcb.core.body.Pose p, BuildTask t) { return exact(p) ? null : "out_of_reach"; }
            @Override public Spots spots(Cell from, java.util.Collection<BuildTask> tasks, Set<Cell> taken) {
                return new Spots(taken.contains(stand) ? List.of() : List.of(new Spot(stand, 1.0, List.copyOf(tasks))), true);
            }
            @Override public Ways ways(Cell from) { return rig.reach.ways(from); }
            @Override public List<Cell> wayOut(Cell from, Map<Cell, String> placed, java.util.function.Predicate<Cell> out) {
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
            @Override public List<Cell> dropOut(Cell from, Map<Cell, String> placed, java.util.function.Predicate<Cell> out, double h) {
                return rig.reach.dropOut(from, placed, out, h);
            }
            @Override public boolean harvests(String state, Set<String> carried) { return rig.reach.harvests(state, carried); }
            @Override public WorkReach with(Map<Cell, String> placed) { return rig.reach.with(placed); }
            @Override public com.vulpine.mcb.core.reach.ReachWorld world() { return rig.reach.world(); }
        };
        BuildContext custom = new BuildContext(world, BuildRig.NO_DROPS, com.vulpine.mcb.core.build.testing.Facts.vanilla(),
            hub, rig.ledger, onlyStand, (c, ex) -> false, BuildRig.DIMENSION, BuildRig.NOWHERE);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(target, PLANKS)), BuildOptions.defaults(), custom);
        world.listen(job.changes());
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 2);
        hub.start(job, BuildRig.DIMENSION, List.of(a));
        step();
        assertEquals("goTo", a.calls().getLast().op());
        a.pose(new com.vulpine.mcb.core.body.Pose(stand.x() + 0.6, stand.y(), stand.z() + 0.5, 0, 0, true));
        a.last().done("arrived");
        step();
        assertTrue(job.crew().deferrals.stanceless(target, tick), String.valueOf(job.snapshot()));
    }

    /** Missing from arrived stands twice in a row must defer the cell as missed_stand on miss 2, not miss 3. */
    @Test
    void missingFromTwoArrivedStandsDefersAsMissedStandOnSecondMiss() {
        Cell target = new Cell(2, 65, 0);
        Cell stand1 = new Cell(1, 65, 2), stand2 = new Cell(3, 65, 2);
        WorkReach twoStands = new WorkReach() {
            private boolean exact(com.vulpine.mcb.core.body.Pose pose) {
                Cell f = pose.cell();
                return (f.equals(stand1) || f.equals(stand2))
                    && Math.abs(pose.x() - f.x() - 0.5) <= 0.05
                    && Math.abs(pose.z() - f.z() - 0.5) <= 0.05;
            }
            @Override public String check(Cell feet, BuildTask t) { return feet.equals(stand1) || feet.equals(stand2) ? null : "out_of_reach"; }
            @Override public String check(com.vulpine.mcb.core.body.Pose p, BuildTask t) { return exact(p) ? null : "out_of_reach"; }
            @Override public Spots spots(Cell from, java.util.Collection<BuildTask> tasks, Set<Cell> taken) {
                List<Spot> out = new ArrayList<>();
                if (!taken.contains(stand1)) out.add(new Spot(stand1, 1.0, List.copyOf(tasks)));
                if (!taken.contains(stand2)) out.add(new Spot(stand2, 2.0, List.copyOf(tasks)));
                return new Spots(out, true);
            }
            @Override public Ways ways(Cell from) { return rig.reach.ways(from); }
            @Override public List<Cell> wayOut(Cell from, Map<Cell, String> placed, java.util.function.Predicate<Cell> out) {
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
            @Override public List<Cell> dropOut(Cell from, Map<Cell, String> placed, java.util.function.Predicate<Cell> out, double h) {
                return rig.reach.dropOut(from, placed, out, h);
            }
            @Override public boolean harvests(String state, Set<String> carried) { return rig.reach.harvests(state, carried); }
            @Override public WorkReach with(Map<Cell, String> placed) { return rig.reach.with(placed); }
            @Override public com.vulpine.mcb.core.reach.ReachWorld world() { return rig.reach.world(); }
        };
        BuildContext custom = new BuildContext(world, BuildRig.NO_DROPS, com.vulpine.mcb.core.build.testing.Facts.vanilla(),
            hub, rig.ledger, twoStands, (c, ex) -> false, BuildRig.DIMENSION, BuildRig.NOWHERE);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(target, PLANKS)), BuildOptions.defaults(), custom);
        world.listen(job.changes());
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 2);
        hub.start(job, BuildRig.DIMENSION, List.of(a));
        step();
        assertEquals("goTo", a.calls().getLast().op());
        a.pose(new com.vulpine.mcb.core.body.Pose(stand1.x() + 0.6, stand1.y(), stand1.z() + 0.5, 0, 0, true));
        a.last().done("arrived");
        step();
        assertFalse(job.crew().deferrals.deferred(target, tick), "one miss does not defer yet");
        assertEquals("goTo", a.calls().getLast().op());
        a.pose(new com.vulpine.mcb.core.body.Pose(stand2.x() + 0.6, stand2.y(), stand2.z() + 0.5, 0, 0, true));
        a.last().done("arrived");
        step();
        assertTrue(job.crew().deferrals.deferred(target, tick), "second miss must defer as missed_stand");
        assertTrue(String.valueOf(job.snapshot().get("deferred")).contains(Worker.MISSED_STAND), String.valueOf(job.snapshot()));
    }

    /** A body waiting out an avoid is not done with its share and must not emit share_done. */
    @Test
    void aTeammateWaitingOutAnAvoidIsNotReportedAsShareDone() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 4);
        ScriptedBody b = body("b", new Cell(5, 65, 2), PLANKS, 4);
        Cell bCell = new Cell(5, 65, 0);
        BuildJob job = start(Map.of(new Cell(0, 65, 0), PLANKS, bCell, PLANKS), a, b);
        for (int x = 1; x <= 9; x++) {
            for (int z = -4; z <= 4; z++) {
                for (int y = 64; y <= 67; y++) {
                    job.crew().deferrals.avoid(bCell, new Cell(x, y, z), 0);
                }
            }
        }
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS; i++) step();
        assertEquals(List.of(), shareWaits(hub, "b"));
        assertEquals(List.of(), shareWaits(hub, "a"));
    }

    /** A body waiting for stock is not done with its share and must not emit share_done. */
    @Test
    void aTeammateWaitingForStockIsNotReportedAsShareDone() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 1);
        ScriptedBody b = body("b", new Cell(5, 65, 2));
        start(Map.of(new Cell(0, 65, 0), PLANKS, new Cell(5, 65, 0), PLANKS), a, b);
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS; i++) step();
        assertEquals(List.of(), shareWaits(hub, "b"));
        assertEquals(List.of(), shareWaits(hub, "a"));
    }

    /** A body with no unclaimed own-share tasks on the layer while its teammate walks emits share_done once. */
    @Test
    void aTeammateWithRemainingWorkAllCoveredByAnotherBodyIsReportedAsShareDone() {
        ScriptedBody a = body("a", new Cell(0, 65, 6), PLANKS, 2);
        ScriptedBody b = body("b", new Cell(5, 65, 6));
        start(row(2), a, b);
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS; i++) step();
        assertEquals(1, shareWaits(hub, "b").size());
        assertEquals(List.of(), shareWaits(hub, "a"));
    }

    /** The share_done wait says what is left and whose it is, so a log tells why the body stood by. */
    @Test
    void aShareDoneWaitNamesTheCellsLeftAndWhoseTheyAre() {
        ScriptedBody a = body("a", new Cell(0, 65, 6), PLANKS, 2);
        ScriptedBody b = body("b", new Cell(5, 65, 6));
        start(row(2), a, b);
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS; i++) step();
        JobEvent wait = (JobEvent) shareWaits(hub, "b").getFirst();
        assertTrue(((Number) wait.data().get("ready")).intValue() >= 1, String.valueOf(wait.data()));
        @SuppressWarnings("unchecked")
        Map<String, Integer> whose = (Map<String, Integer>) wait.data().get("whose");
        assertTrue(whose.keySet().stream().allMatch(k -> k.startsWith("a:")), String.valueOf(wait.data()));
        assertTrue(wait.data().containsKey("why"), String.valueOf(wait.data()));
    }

    /** Resuming an unloaded cell that already holds the template target in the world must not adopt it as a scaffold. */
    @Test
    void aResumedJobDoesNotAdoptAnUnloadedTemplateCellWhoseLiveStateMatchesTemplate() {
        Cell cell = new Cell(0, 65, 0);
        MemoryWorld silent = new MemoryWorld();
        silent.unload(cell);
        BuildJob loaded = new BuildRig(silent, new JobHub())
            .job(BuildRig.template(Map.of(cell, PLANKS)), BuildOptions.defaults());
        assertEquals(Verdict.UNKNOWN, loaded.crew().board.verdict(cell));
        silent.set(cell, PLANKS);
        loaded.adoptScaffolds(List.of(cell));
        assertTrue(loaded.crew().board.scaffolds().isEmpty(), String.valueOf(loaded.crew().board.scaffolds()));
    }

    /** Unpaid future-phase details (later = true) must not hold back share_done with waiting_for_stock during STRUCTURE. */
    @Test
    void aTeammateWaitingOnlyOnFuturePhaseDetailsStillReportsShareDone() {
        Map<Cell, String> cells = row(2);
        cells.put(new Cell(5, 65, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        ScriptedBody a = body("a", new Cell(0, 65, 6), PLANKS, 2);
        ScriptedBody b = body("b", new Cell(5, 65, 6));
        start(cells, a, b);
        for (int i = 0; i < 3 * BuildJob.WAIT_TICKS; i++) step();
        assertEquals(1, shareWaits(hub, "b").size(), String.valueOf(hub.events(0)));
        assertEquals(List.of(), shareWaits(hub, "a"));
    }

    /** Leaving an arrived stand for a pickup detour must clear reached and release spot claims so return never blames that stand. */
    @Test
    void pickupDetourAfterArrivingAtStandDoesNotBlameStandAsMissedOrDeferCell() {
        List<Drop> drops = new ArrayList<>();
        DropView dropView = (x, y, z, r) -> drops.stream()
            .filter(d -> Math.hypot(d.x() - x, d.z() - z) <= r && Math.abs(d.y() - y) <= r).toList();
        BuildContext custom = new BuildContext(world, dropView, com.vulpine.mcb.core.build.testing.Facts.vanilla(),
            hub, rig.ledger, rig.reach, (c, ex) -> false, BuildRig.DIMENSION, BuildRig.NOWHERE);
        Cell target = new Cell(2, 65, 0);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(target, PLANKS)), BuildOptions.defaults(), custom);
        world.listen(job.changes());
        ScriptedBody a = body("a", new Cell(2, 65, 6), PLANKS, 2);
        hub.start(job, BuildRig.DIMENSION, List.of(a));
        for (int round = 0; round < 2; round++) {
            step();
            assertEquals("goTo", a.calls().getLast().op());
            Cell stand = ((Goal.StandOn) a.calls().getLast().args().get(0)).cells().getFirst();
            assertEquals("build", ((WalkRules) a.calls().getLast().args().get(1)).purpose());
            Cell far = new Cell(9, 65, 0);
            world.set(far, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
            a.pose(Puppet.at(stand));
            a.last().done("arrived");
            world.set(far, BlockState.AIR);
            // about to despawn: worth leaving work in reach for
            drops.add(new Drop("drop-" + round, "minecraft:scaffolding", 1, 9.5, 65.0, 0.5, true, 100));
            step();
            assertEquals("goTo", a.calls().getLast().op());
            assertTrue(hub.claims().owner(ClaimKey.stand(stand), tick).isEmpty(), "pickup detour must release stand claim");
            assertTrue(hub.claims().owner(Scout.cover(target), tick).isEmpty(), "pickup detour must release cover claim");
            assertEquals("pickup", ((WalkRules) a.calls().getLast().args().get(1)).purpose());
            a.pose(Puppet.at(far));
            drops.clear();
            a.last().done("arrived");
            step();
            assertFalse(job.crew().deferrals.avoided(target, stand, tick), "pickup detour must not avoid stand");
            assertFalse(job.crew().deferrals.deferred(target, tick), "pickup detours must not defer cell as missed_stand");
            if (round == 1) assertEquals("goTo", a.calls().getLast().op(), "round 2 must walk back to target, not idle");
        }
    }

    static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    /** A job on {@code cells} whose drops are {@code drops}, with the bodies started on it. */
    BuildJob withDrops(List<Drop> drops, Map<Cell, String> cells, ScriptedBody... bodies) {
        DropView dropView = (x, y, z, r) -> drops.stream()
            .filter(d -> Math.hypot(d.x() - x, d.z() - z) <= r && Math.abs(d.y() - y) <= r).toList();
        BuildContext custom = new BuildContext(world, dropView, com.vulpine.mcb.core.build.testing.Facts.vanilla(),
            hub, rig.ledger, rig.reach, (c, ex) -> false, BuildRig.DIMENSION, BuildRig.NOWHERE);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(cells), BuildOptions.defaults(), custom);
        world.listen(job.changes());
        hub.start(job, BuildRig.DIMENSION, List.of(bodies));
        return job;
    }

    /** Scaffolding at {@code cell} comes down and gives {@code drop}. */
    void comesDown(Cell cell, List<Drop> drops, Drop drop) {
        world.set(cell, SCAFFOLD);
        world.set(cell, BlockState.AIR);
        drops.add(drop);
    }

    static String purpose(ScriptedBody.Call call) {
        return ((WalkRules) call.args().get(1)).purpose();
    }

    static List<ScriptedBody.Call> pickups(ScriptedBody b) {
        return b.calls().stream().filter(c -> c.op().equals("goTo") && purpose(c).equals("pickup")).toList();
    }

    /** A player keeps building what is in reach and picks up what fell across the site once out of work. */
    @Test
    void aBodyKeepsBuildingInReachAndGoesForAFarDropOnceItIsOutOfWork() {
        List<Drop> drops = new ArrayList<>();
        ScriptedBody a = body("a", new Cell(1, 65, 1), PLANKS, 3);
        BuildJob job = withDrops(drops, row(3), a);
        comesDown(new Cell(9, 65, 0), drops, new Drop("far", "minecraft:scaffolding", 1, 9.5, 65.0, 0.5, true));
        for (int i = 0; i < 30 && pickups(a).isEmpty(); i++) {
            step();
            Puppet.play(a, world);
        }
        assertEquals(3, row(3).keySet().stream().filter(c -> placesAt(a, c) > 0).count(), String.valueOf(a.calls()));
        int lastPlace = a.calls().stream().filter(c -> c.op().equals("placeBlock")).mapToInt(a.calls()::lastIndexOf).max().orElse(-1);
        assertFalse(pickups(a).isEmpty(), "out of work, it goes for the drop");
        assertTrue(a.calls().indexOf(pickups(a).getFirst()) > lastPlace, "not before the work in reach is done");
        assertFalse(job.status().terminal());
    }

    /** Between cells a drop a few steps off on the body's level comes before the walk to the next cell. */
    @Test
    void aBodyPicksUpADropAFewStepsOffBeforeWalkingToItsNextCell() {
        List<Drop> drops = new ArrayList<>();
        ScriptedBody a = body("a", new Cell(3, 65, 4), PLANKS, 1);
        withDrops(drops, Map.of(new Cell(10, 65, 0), PLANKS), a);
        comesDown(new Cell(1, 65, 4), drops, new Drop("near", "minecraft:scaffolding", 1, 1.5, 65.0, 4.5, true));
        step();
        assertEquals("goTo", a.calls().getLast().op());
        assertEquals("pickup", purpose(a.calls().getLast()));
    }

    /** A drop across the site waits for the body to run out of work. */
    @Test
    void aBodyWalksToItsNextCellPastAFarDrop() {
        List<Drop> drops = new ArrayList<>();
        ScriptedBody a = body("a", new Cell(3, 65, 4), PLANKS, 1);
        withDrops(drops, Map.of(new Cell(10, 65, 0), PLANKS), a);
        comesDown(new Cell(3, 65, -9), drops, new Drop("far", "minecraft:scaffolding", 1, 3.5, 65.0, -8.5, true));
        step();
        assertEquals("goTo", a.calls().getLast().op());
        assertEquals("build", purpose(a.calls().getLast()));
    }

    /** One about to despawn is fetched now, work in reach or not: the build cannot spare it. */
    @Test
    void aDropAboutToDespawnIsFetchedBeforeTheWorkInReach() {
        List<Drop> drops = new ArrayList<>();
        ScriptedBody a = body("a", new Cell(1, 65, 1), PLANKS, 3);
        withDrops(drops, row(3), a);
        comesDown(new Cell(3, 65, -9), drops,
            new Drop("due", "minecraft:scaffolding", 1, 3.5, 65.0, -8.5, true, Fallen.DESPAWN_MARGIN));
        step();
        assertEquals("goTo", a.calls().getLast().op());
        assertEquals("pickup", purpose(a.calls().getLast()));
    }

    /** Displacement away from an arrived stand after a failed edit must not blame that stand as missed. */
    @Test
    void displacementAfterArrivingAtStandDoesNotBlameStandAsMissed() {
        Cell target = new Cell(2, 65, 0);
        ScriptedBody a = body("a", new Cell(2, 65, 6), PLANKS, 2);
        BuildJob job = start(Map.of(target, PLANKS), a);
        step();
        assertEquals("goTo", a.calls().getLast().op());
        Cell stand = ((Goal.StandOn) a.calls().getLast().args().get(0)).cells().getFirst();
        a.pose(Puppet.at(stand));
        a.last().done("arrived");
        step();
        assertEquals("placeBlock", a.calls().getLast().op());
        a.last().fail("entity_in_way", "");
        a.pose(Puppet.at(new Cell(10, 65, 6)));
        step();
        assertFalse(job.crew().deferrals.avoided(target, stand, tick), "displacement after arrival must not blame original stand as missed");
        assertFalse(job.crew().deferrals.deferred(target, tick), "displacement after arrival must not double-count as missed_stand");
    }

    /** A temporary scaffold placed by a walking teammate must not be broken until that teammate finishes walking. */
    @Test
    void cleanupDoesNotBreakWalkScaffoldWhileTeammateIsStillWalking() {
        List<Drop> drops = new ArrayList<>();
        DropView dropView = (x, y, z, r) -> drops.stream()
            .filter(d -> Math.hypot(d.x() - x, d.z() - z) <= r && Math.abs(d.y() - y) <= r).toList();
        BuildContext custom = new BuildContext(world, dropView, com.vulpine.mcb.core.build.testing.Facts.vanilla(),
            hub, rig.ledger, rig.reach, (c, ex) -> false, BuildRig.DIMENSION, BuildRig.NOWHERE);
        Cell done = new Cell(0, 65, 0);
        Cell far = new Cell(8, 65, 0);
        String scaffold = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
        world.set(done, PLANKS);
        world.set(far, scaffold);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(done, PLANKS)), BuildOptions.defaults(), custom);
        world.listen(job.changes());
        job.adoptScaffolds(List.of(far));
        world.set(far, BlockState.AIR);
        drops.add(new Drop("drop-1", "minecraft:scaffolding", 1, 8.5, 65.0, 0.5, true));
        ScriptedBody a = body("a", new Cell(4, 65, 0), "minecraft:scaffolding", 8);
        ScriptedBody b = body("b", new Cell(1, 65, 0));
        hub.start(job, BuildRig.DIMENSION, List.of(a, b));
        step();
        assertEquals("goTo", a.calls().getLast().op(), "a should walk to pick up the fallen scaffolding");
        Cell walkway = new Cell(2, 65, 0);
        a.pose(Puppet.at(new Cell(3, 65, 0)));
        world.set(walkway, scaffold);
        assertTrue(job.crew().board.scaffolds().containsKey(walkway), "walker-placed scaffold must join board scaffolds");
        for (int i = 0; i < 5; i++) {
            step();
            assertEquals(0, b.calls().stream().filter(k -> k.op().equals("breakBlock") && k.args().get(0).equals(walkway)).count(),
                "peer must not break a walking teammate's scaffold while walk is still active");
            assertEquals(scaffold, world.state(walkway));
        }
        drops.clear();
        a.pose(Puppet.at(far));
        a.last().done("arrived");
        step();
        assertEquals("breakBlock", b.calls().getLast().op());
        assertEquals(walkway, b.calls().getLast().args().get(0));
        run(job, 40, a, b);
        assertEquals(JobStatus.DONE, job.status());
    }

    /** A cleanup peer must not collapse a scaffold tower under a teammate who is still busy on it. */
    @Test
    void cleanupDoesNotCollapseScaffoldTowerUnderBusyTeammate() {
        List<Drop> drops = new ArrayList<>();
        DropView dropView = (x, y, z, r) -> drops.stream()
            .filter(d -> Math.hypot(d.x() - x, d.z() - z) <= r && Math.abs(d.y() - y) <= r).toList();
        BuildContext custom = new BuildContext(world, dropView, com.vulpine.mcb.core.build.testing.Facts.vanilla(),
            hub, rig.ledger, rig.reach, (c, ex) -> false, BuildRig.DIMENSION, BuildRig.NOWHERE);
        Cell done = new Cell(0, 65, 0);
        Cell far = new Cell(8, 65, 0);
        String scaffold = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
        world.set(done, PLANKS);
        world.set(far, scaffold);
        Cell r0 = new Cell(2, 65, 0), r1 = new Cell(2, 66, 0), r2 = new Cell(2, 67, 0);
        world.set(r0, scaffold);
        world.set(r1, scaffold);
        world.set(r2, scaffold);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(done, PLANKS)), BuildOptions.defaults(), custom);
        world.listen(job.changes());
        world.listen((c, oldS, newS) -> {
            if (c.equals(r0) && BlockState.AIR.equals(newS)) {
                world.set(r1, BlockState.AIR);
                world.set(r2, BlockState.AIR);
            }
        });
        job.adoptScaffolds(List.of(far, r0, r1, r2));
        world.set(far, BlockState.AIR);
        drops.add(new Drop("drop-1", "minecraft:scaffolding", 1, 8.5, 65.0, 0.5, true));
        ScriptedBody a = body("a", new Cell(2, 68, 0));
        ScriptedBody b = body("b", new Cell(1, 65, 0));
        hub.start(job, BuildRig.DIMENSION, List.of(a, b));
        step();
        assertEquals("goTo", a.calls().getLast().op());
        for (int i = 0; i < 5; i++) {
            assertEquals(0, b.calls().stream().filter(k -> k.op().equals("breakBlock") && k.args().get(0).equals(r0)).count(),
                "peer must not break tower root while busy teammate stands atop it");
            assertEquals(scaffold, world.state(r0));
            step();
        }
        a.pose(Puppet.at(new Cell(6, 65, 0)));
        step();
        assertEquals("breakBlock", b.calls().getLast().op());
        assertEquals(r0, b.calls().getLast().args().get(0));
        drops.clear();
        run(job, 40, a, b);
        assertEquals(JobStatus.DONE, job.status());
    }

    /** Single bot idle atop its own tower during cleanup must still take the tower down instead of deadlocking. */
    @Test
    void singleBotStandingOnOwnTowerStillCleansItUp() {
        Cell done = new Cell(0, 65, 0);
        String scaffold = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
        world.set(done, PLANKS);
        Cell r0 = new Cell(2, 65, 0), r1 = new Cell(2, 66, 0), r2 = new Cell(2, 67, 0);
        world.set(r0, scaffold);
        world.set(r1, scaffold);
        world.set(r2, scaffold);
        ScriptedBody a = body("a", new Cell(2, 68, 0));
        BuildJob job = start(Map.of(done, PLANKS), a);
        world.listen((c, oldS, newS) -> {
            if (c.equals(r0) && BlockState.AIR.equals(newS)) {
                world.set(r1, BlockState.AIR);
                world.set(r2, BlockState.AIR);
            }
        });
        job.adoptScaffolds(List.of(r0, r1, r2));
        step();
        assertEquals(Phase.CLEANUP, job.crew().phase());
        step();
        assertEquals("goTo", a.calls().getLast().op(), "single bot atop own tower must walk down to clean it");
        run(job, 40, a);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(BlockState.AIR, world.state(r0));
    }

    /** A settled unstandable drop on a bottom slab must not block cleanup or skip leftovers / "built". */
    @Test
    void settledUnstandableFallenDropDoesNotBlockCleanupOrSkipLeftovers() {
        List<Drop> drops = new ArrayList<>();
        DropView dropView = (x, y, z, r) -> drops.stream()
            .filter(d -> Math.hypot(d.x() - x, d.z() - z) <= r && Math.abs(d.y() - y) <= r).toList();
        BuildContext custom = new BuildContext(world, dropView, com.vulpine.mcb.core.build.testing.Facts.vanilla(),
            hub, rig.ledger, rig.reach, (c, ex) -> false, BuildRig.DIMENSION, BuildRig.NOWHERE);
        Cell done = new Cell(0, 65, 0);
        world.set(done, PLANKS);
        String slab = "minecraft:oak_slab[type=bottom,waterlogged=false]";
        for (int z = -1; z <= 1; z++) {
            world.set(new Cell(-6, 65, z), slab);
            world.set(new Cell(-7, 65, z), STONE);
            world.set(new Cell(-7, 66, z), STONE);
        }
        Cell far = new Cell(-6, 66, 0);
        world.set(far, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(done, PLANKS)), BuildOptions.defaults(), custom);
        world.listen(job.changes());
        job.adoptScaffolds(List.of(far));
        world.set(far, BlockState.AIR);
        drops.add(new Drop("slab-drop", "minecraft:scaffolding", 1, -5.83, 65.5, 0.5, true));
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 4);
        hub.start(job, BuildRig.DIMENSION, List.of(a));
        run(job, 120, a);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals("done", job.snapshot().get("stop"), String.valueOf(job.snapshot()));
        assertTrue(((Map<?, ?>) job.snapshot().get("milestones")).containsKey("built"), String.valueOf(job.snapshot()));
        assertEquals(Map.of(), job.snapshot().get("shortfall"), String.valueOf(job.snapshot()));
    }

    /** Same-tick placement by a peer must refresh ledger need before a teammate's active Fetch settles. */
    @Test
    void intraTickPlacementRefreshesNeedBeforeTeammateFetchAvoidsPhantomShortfall() {
        String paneItem = "minecraft:glass_pane";
        String paneState = "minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]";
        Cell c1 = new Cell(0, 65, 0), c2 = new Cell(1, 65, 0), c3 = new Cell(2, 65, 0), chest = new Cell(6, 65, 0);
        world.set(chest, "minecraft:chest");
        rig.ledger.addContainer(chest);
        rig.ledger.observe(chest, Map.of(paneItem, 1), 0, "seer");

        ScriptedBody a = body("a", new Cell(0, 65, 8), paneItem, 2);
        ScriptedBody b = body("b", new Cell(6, 65, 6));
        BuildJob job = start(Map.of(c1, paneState, c2, paneState, c3, paneState), a, b);

        // Tick 1: a walks to stand, b walks to chest.
        step();
        assertEquals("goTo", a.calls().getLast().op());
        assertEquals("goTo", b.calls().getLast().op());
        Puppet.play(a, world);
        b.pose(Puppet.at(new Cell(6, 65, 1)));
        b.last().done("arrived");

        // Tick 2: a starts placing c1; b issues container WITHDRAW at the chest.
        step();
        assertEquals("placeBlock", a.calls().getLast().op());
        assertEquals("container", b.calls().getLast().op());
        Puppet.play(a, world);

        // Tick 3: a now carries 2 panes for c2 & c3 and places c2 synchronously in onCall; b's chest withdraw settles empty on the same tick.
        a.inventory(Puppet.items(paneItem, 2));
        a.onCall(call -> {
            if ("placeBlock".equals(call.op())) {
                world.set((Cell) call.args().get(0), (String) call.args().get(1));
                int left = a.inventory().count(paneItem) - 1;
                a.inventory(left > 0 ? Puppet.items(paneItem, left) : Puppet.items());
                call.handle().done("placed");
            }
        });
        b.last().done("empty");
        step();

        assertTrue(hub.events(0).stream().noneMatch(e -> e.type().equals("job_shortfall")),
            "intra-tick placement must refresh need before Fetch reports phantom shortfall: " + hub.events(0));
        run(job, 40, a);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertEquals(Map.of(), job.snapshot().get("shortfall"), String.valueOf(job.snapshot()));
    }
}
