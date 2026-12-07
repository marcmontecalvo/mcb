package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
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
     * from any one, and when nothing works it ends FAILED with the op, the cell and the failure.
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
        assertTrue(String.valueOf(job.snapshot().get("stall_reason")).contains("placeBlock " + bad.text() + ": out_of_reach"),
            String.valueOf(job.snapshot().get("stall_reason")));
        assertTrue(triesFrom.size() > 1, "another stand is tried: " + triesFrom);
        assertTrue(triesFrom.values().stream().allMatch(n -> n <= Deferrals.TRIES), "the same stand again and again: " + triesFrom);
        assertTrue(tick < 3 * com.vulpine.mcb.core.job.StallWatch.DEAD_TICKS, "ended at tick " + tick);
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
        String lower = "minecraft:oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]";
        String upper = "minecraft:oak_door[facing=south,half=upper,hinge=left,open=false,powered=false]";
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
        assertEquals(job.walkRules(), walks.get(0));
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
        assertSame(first, walksOf(a).get(0), "the walk was made under the very object the job hands out");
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

        assertTrue(hub.suspend("a", "defending"));
        assertFalse(rig.claims.owner(ClaimKey.cell(held), tick).map("a"::equals).orElse(false), "its cell is free");
        run(job, 60, b);
        assertEquals(aCalls, a.calls().size(), "nothing is asked of a suspended body");
        assertEquals(aPlaced, placesAt(a, held));
        assertEquals(JobStatus.DONE, job.status(), "the other body built the whole row");
        assertEquals(PLANKS, world.state(held));
    }

    @Test
    void aResumedWorkerTakesCellsLikeAFreshJoiner() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 8);
        ScriptedBody b = body("b", new Cell(5, 65, 2), PLANKS, 8);
        BuildJob job = start(row(6), a, b);
        step();
        assertTrue(hub.suspend("a", "defending"));
        int aCalls = a.calls().size();
        step();
        assertTrue(hub.suspend("b", "defending"));
        for (int i = 0; i < 5; i++) step();
        assertEquals(JobStatus.RUNNING, job.status(), "the job waits while every body is with the guard");
        hub.resume("a");
        run(job, 60, a);
        assertTrue(a.calls().size() > aCalls, "the resumed body works again");
        hub.resume("b");
        run(job, 60, a, b);
        assertEquals(JobStatus.DONE, job.status());
    }

    /** The only body is killed while the guard has it: the job fails naming the death, as when a worker dies. */
    @Test
    void theLastBodyDyingWhileDefendingFailsNamingTheDeath() {
        ScriptedBody a = body("a", new Cell(0, 65, 2), PLANKS, 16);
        BuildJob job = start(row(10), a);
        run(job, 3, a);
        assertTrue(hub.suspend("a", "defending"));
        a.vitals(new Vitals(0, 20, 20, 0));
        assertTrue(hub.leave(BuildRig.JOB, "a"));
        run(job, 3);
        assertEquals(JobStatus.FAILED, job.status());
        assertEquals("died", job.snapshot().get("stop"));
    }
}
