package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.Spots;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** A running job records the deposits its scans find, seats bodies on them and holds the blocks of each walk. */
class DepositSeatsTest {
    private static final String IRON_ORE = "minecraft:iron_ore", STONE_PICKAXE = "minecraft:stone_pickaxe",
        SAND = "minecraft:sand", LEAVES = "minecraft:oak_leaves";

    private final GatherRig rig = new GatherRig();
    private GatherJob job;

    private void start(Map<String, Object> want, com.vulpine.mcb.core.body.Body... bodies) {
        var factory = GatherJob.factory(rig.pack, ReachFixtures::world);
        rig.hub.register(GatherJob.KIND, (request, context) -> {
            var made = factory.create(request, context);
            job = (GatherJob) made;
            return made;
        });
        rig.hub.start(new JobRequest("g", GatherJob.KIND, Map.of("want", want, "starter_tools", false, "explore_cap", 0)),
            rig, List.of(bodies));
    }

    /** A body with a pickaxe good for the little ore asked of it here, so that mining is the first thing it does. */
    private static ScriptedBody miner(String id, double x, double z) {
        return new ScriptedBody(id).pose(new Pose(x, 64, z, 0, 0, true))
            .inventory(new Inventory(Map.of(STONE_PICKAXE, 1), 30));
    }

    private static Cell at(int x, int z) { return new Cell(x, 64, z); }

    /** A line of {@code block} on the floor along x from {@code from} to {@code to}, with known air round it. */
    private Set<Cell> line(int from, int to, int z, String block) {
        var cells = new LinkedHashSet<Cell>();
        for (int x = from; x <= to; x++) {
            rig.put(x, 64, z, block);
            cells.add(at(x, z));
        }
        // Ore under ground is left alone while anything against it is unknown.
        cells.forEach(cell -> {
            for (var next : List.of(cell.offset(1, 0, 0), cell.offset(-1, 0, 0), cell.offset(0, 0, 1),
                cell.offset(0, 0, -1), cell.offset(0, 1, 0))) {
                if (rig.world.state(next) == null) rig.world.set(next, "minecraft:air");
            }
        });
        return cells;
    }

    private Set<Cell> tree(int x, int z, int height) {
        var logs = new LinkedHashSet<Cell>();
        for (int y = 64; y < 64 + height; y++) {
            rig.put(x, y, z, LOG);
            logs.add(new Cell(x, y, z));
        }
        rig.put(x, 64 + height, z, LEAVES).put(x, 63 + height, z + 1, LEAVES);
        return logs;
    }

    private List<Map<String, Object>> events(String type) {
        return rig.hub.events(0).stream().filter(e -> e.type().equals(type)).map(JobEvent::data).toList();
    }

    private static Set<Cell> walk(ScriptedBody body) {
        assertEquals("goTo", body.calls().getLast().op(), body.calls().toString());
        return ((Goal.ReachAny) body.calls().getLast().args().getFirst()).targets();
    }

    private Set<Cell> claimed(String body) {
        return rig.hub.claims().keysOf(body, rig.now).stream().filter(k -> k.kind().equals(ClaimKey.CELL))
            .map(this::cellOf).collect(Collectors.toSet());
    }

    private Cell cellOf(ClaimKey key) {
        for (Cell cell : rig.blocks) if (ClaimKey.cell(cell).equals(key)) return cell;
        throw new AssertionError("claim on nothing the rig put: " + key);
    }

    private Deposit deposit(Cell cell) {
        return job.deposits.at(cell).orElseThrow(() -> new AssertionError("no deposit at " + cell));
    }

    /** Ticks until each body has been told to do something: steps nothing here serves are tried and passed over first. */
    private void untilTold(ScriptedBody... bodies) {
        rig.until(() -> Arrays.stream(bodies).allMatch(b -> !b.calls().isEmpty()));
    }

    private Set<String> seated() {
        return job.deposits.deposits().stream().flatMap(d -> d.seats().keySet().stream()).collect(Collectors.toCollection(TreeSet::new));
    }

    @Test
    void aVeinSeenByTwoBodiesIsRecordedAndSaidOnce() {
        var vein = line(5, 7, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", 0.5, 2.5);
        start(Map.of(RAW, 64), a, b);
        rig.run(4);
        assertTrue(rig.scans.size() >= 2, "both looked");
        var found = events("job_deposit_found");
        assertEquals(1, found.size(), found.toString());
        var deposit = deposit(at(5, 0));
        assertEquals(Map.of("deposit", deposit.id(), "kind", "vein", "item", RAW, "cells", vein.size(), "open", false), found.getFirst());
        assertEquals(1, job.deposits.deposits().size());
    }

    @Test
    void bulkBlocksAreNoDeposit() {
        line(5, 7, 0, SAND);
        start(Map.of(SAND, 64), miner("a", 0.5, 0.5));
        rig.run(2);
        assertTrue(job.deposits.deposits().isEmpty());
        assertTrue(events("job_deposit_found").isEmpty());
    }

    @Test
    void aTreeIsRecordedAsATree() {
        var logs = tree(6, 0, 4);
        start(Map.of(LOG, 4), miner("a", 0.5, 0.5));
        rig.run(2);
        var found = events("job_deposit_found");
        assertEquals(1, found.size(), found.toString());
        assertEquals("tree", found.getFirst().get("kind"));
        assertEquals(logs.size(), found.getFirst().get("cells"));
        assertEquals(Set.of("a"), seated());
    }

    @Test
    void aBodyThatPicksAVeinIsSeatedAtItsBestBlock() {
        line(5, 7, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(RAW, 12), a);
        untilTold(a);
        var deposit = deposit(at(5, 0));
        assertEquals(List.of(Map.of("body", "a", "deposit", deposit.id(), "entry", at(5, 0).text())), events("job_deposit_seat"));
        assertEquals(at(5, 0), deposit.seats().get("a").anchor());
    }

    @Test
    void workInReachSeatsTheBodyOnceAndMovesItsAnchor() {
        line(1, 3, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(RAW, 12), a);
        untilTold(a);
        var deposit = deposit(at(1, 0));
        assertEquals(at(1, 0), deposit.seats().get("a").anchor());
        rig.world.set(at(1, 0), "minecraft:air");
        a.last().done("");
        rig.run(2);
        assertEquals("breakBlock", a.calls().getLast().op());
        assertEquals(at(2, 0), deposit.seats().get("a").anchor());
        assertEquals(1, events("job_deposit_seat").size());
        assertTrue(deposit.started("a"), "its break was reported");
        assertEquals(1, deposit.broken());
    }

    @Test
    void aSecondBodyLeavesASeatedVeinAloneWhileAnotherIsInView() {
        var near = line(6, 15, 0, IRON_ORE);
        // Far enough that the eight best blocks of the first to choose are all of the near vein.
        var far = line(-16, -14, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", 0.5, 2.5);
        start(Map.of(RAW, 64), a, b);
        untilTold(a, b);
        assertTrue(near.containsAll(walk(a)), walk(a).toString());
        assertTrue(far.containsAll(walk(b)), "the vein a sits on is a's: " + walk(b));
        assertEquals(Set.of("a"), deposit(at(6, 0)).seats().keySet());
        assertEquals(Set.of("b"), deposit(at(-14, 0)).seats().keySet());
    }

    @Test
    void whatIsInReachOfAnothersVeinIsLeftWhileAnotherVeinIsInView() {
        line(2, 13, 0, IRON_ORE);
        var far = line(-12, -9, 0, IRON_ORE);
        var a = miner("a", 12.5, 2.5);
        var b = miner("b", 0.5, 0.5);
        start(Map.of(RAW, 64), a, b);
        untilTold(a, b);
        assertTrue(deposit(at(2, 0)).seats().containsKey("a"));
        assertTrue(far.containsAll(walk(b)), "walks away from what a sits on: " + b.calls());
    }

    @Test
    void theOnlyVeinInViewIsShared() {
        var vein = line(6, 15, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", 0.5, 2.5);
        start(Map.of(RAW, 64), a, b);
        untilTold(a, b);
        assertTrue(vein.containsAll(walk(b)), walk(b).toString());
        assertTrue(walk(b).stream().noneMatch(walk(a)::contains), walk(a) + " and " + walk(b));
        assertEquals(Set.of("a", "b"), deposit(at(6, 0)).seats().keySet());
        assertEquals(2, events("job_deposit_seat").size());
    }

    @Test
    void aTreeHasOneSeatAndABodySitsOnOneDeposit() {
        tree(6, 0, 4);
        line(-8, -6, 0, IRON_ORE);
        rig.put(0, 64, 6, SAND);
        start(Map.of(RAW, 64, LOG, 4), miner("a", 0.5, 0.5));
        rig.tick();
        job.deposits.note(new Cell(6, 64, 0));
        job.deposits.note(at(-8, 0));
        job.takeSeat("x", at(-8, 0));
        job.takeSeat("x", new Cell(6, 64, 0));
        assertTrue(deposit(new Cell(6, 64, 0)).seats().containsKey("x") ^ deposit(new Cell(6, 64, 0)).seats().containsKey("a"));
        assertFalse(deposit(at(-8, 0)).seats().containsKey("x"), "gone to the tree, whether or not it got the seat");
        job.takeSeat("x", at(-8, 0));
        int said = events("job_deposit_seat").size();
        job.takeSeat("x", at(-7, 0));
        assertEquals(said, events("job_deposit_seat").size(), "the anchor moved within the vein");
        job.takeSeat("x", at(0, 6));
        assertFalse(seated().contains("x"), "bulk work is on no deposit");
    }

    @Test
    void theBodyThatFellsATreeTakesItFromOneThatOnlySetOut() {
        var log = tree(6, 0, 4).iterator().next();
        start(Map.of(LOG, 4), miner("a", 0.5, 0.5));
        rig.run(2);
        assertEquals(Set.of("a"), deposit(log).seats().keySet());
        job.takeTree("b", log);
        assertEquals(Set.of("b"), deposit(log).seats().keySet());
        assertEquals("b", events("job_deposit_seat").getLast().get("body"));
    }

    @Test
    void aFinishedShareUnseatsTheBody() {
        for (int z = 2; z <= 4; z++) line(-15, 15, z, IRON_ORE);
        var a = rig.body("a", 0, 0).give(STONE_PICKAXE, 1);
        var b = rig.body("b", -6, 0).give(STONE_PICKAXE, 1);
        // a is done with its half, and what b is left with is too little to take over, while b is still at it.
        b.breakTicks = 80;
        start(Map.of(RAW, 64), a, b);
        rig.until(() -> events("job_wait").stream().anyMatch(e -> e.equals(Map.of("body", "a", "reason", GatherJob.SHARE_DONE))));
        assertTrue(events("job_deposit_seat").stream().anyMatch(e -> e.get("body").equals("a")));
        assertFalse(deposit(at(0, 4)).finished(), "there is vein left to sit on");
        assertFalse(seated().contains("a"), seated().toString());
    }

    @Test
    void aBodyThatLeavesAndAJobThatEndsGiveUpTheirSeatsAndClaims() {
        line(6, 15, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", 0.5, 2.5);
        start(Map.of(RAW, 64), a, b);
        untilTold(a, b);
        assertEquals(Set.of("a", "b"), seated());
        rig.hub.leave("g", "a");
        assertEquals(Set.of("b"), seated());
        assertTrue(claimed("a").isEmpty());
        rig.hub.cancel("g", "over");
        assertTrue(seated().isEmpty(), seated().toString());
        assertTrue(claimed("b").isEmpty());
    }

    @Test
    void theJobsBreaksOfAVeinAreCounted() {
        var vein = line(5, 10, 0, IRON_ORE);
        var a = rig.body("a", 0, 0).give(STONE_PICKAXE, 1);
        start(Map.of(RAW, vein.size()), a);
        var deposit = new ArrayList<Deposit>();
        rig.until(() -> {
            job.deposits.at(at(5, 0)).ifPresent(deposit::add);
            return a.count(RAW) == vein.size();
        });
        rig.run(200);
        job.deposits.refresh(deposit.getFirst());
        assertEquals(vein.size(), deposit.getFirst().broken());
    }

    @Test
    void theJobsBreaksOfATreeAreCounted() {
        var logs = tree(6, 0, 4);
        var a = rig.body("a", 0, 0);
        start(Map.of(LOG, 4), a);
        var deposit = new ArrayList<Deposit>();
        rig.until(() -> {
            job.deposits.at(new Cell(6, 64, 0)).ifPresent(deposit::add);
            return a.count(LOG) == logs.size();
        });
        rig.run(200);
        job.deposits.refresh(deposit.getFirst());
        assertEquals(logs.size(), deposit.getFirst().broken());
        assertEquals(1, events("job_deposit_seat").size());
    }

    @Test
    void aWalkHoldsAllItsBlocksAndTheStandKeepsOnlyThoseItReaches() {
        line(6, 15, 0, SAND);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(SAND, 64), a);
        rig.tick();
        var targets = walk(a);
        assertEquals(MineTargets.CANDIDATES, targets.size());
        assertEquals(targets, claimed("a"));
        a.pose(new Pose(7.5, 64, 1.5, 0, 0, true));
        var served = new Spots(ReachFixtures.world(rig.world)).served(a.pose(), Goal.reachToBreakAny(targets));
        assertTrue(!served.isEmpty() && served.size() < targets.size(), served.toString());
        a.last().done("");
        rig.tick();
        assertEquals("breakBlock", a.calls().getLast().op());
        assertEquals(Set.copyOf(served), claimed("a"));
    }

    @Test
    void anotherBodyIsNotSentToTheBlocksOfAWalk() {
        line(6, 15, 0, SAND);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", 0.5, 2.5);
        start(Map.of(SAND, 64), a, b);
        rig.run(2);
        assertTrue(walk(b).stream().noneMatch(walk(a)::contains), walk(a) + " and " + walk(b));
        assertEquals(walk(b), claimed("b"));
    }

    @Test
    void aWalkThatFindsNoWayReleasesItsBlocks() {
        line(6, 15, -1, SAND);
        line(6, 15, 3, SAND);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(SAND, 64), a);
        rig.tick();
        var first = walk(a);
        assertEquals(first, claimed("a"));
        a.last().fail("unreachable", "");
        rig.run(2);
        assertTrue(walk(a).stream().noneMatch(first::contains), walk(a).toString());
        assertEquals(walk(a), claimed("a"));
    }

    @Test
    void aWalkThatWentWrongReleasesItsBlocks() {
        line(6, 9, 0, SAND);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(SAND, 64), a);
        rig.tick();
        assertEquals(walk(a), claimed("a"));
        a.last().fail("stuck", "");
        rig.tick();
        assertTrue(claimed("a").isEmpty(), claimed("a").toString());
    }

    @Test
    void anAbandonedWalkReleasesItsBlocks() {
        line(6, 9, 0, SAND);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", -9.5, 0.5);
        start(Map.of(SAND, 8), a, b);
        rig.tick();
        assertEquals(walk(a), claimed("a"));
        // The team holds what it wants: the walk is given up.
        b.inventory(new Inventory(Map.of(SAND, 8), 30));
        rig.tick();
        assertTrue(claimed("a").isEmpty(), claimed("a").toString());
    }
}
