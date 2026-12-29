package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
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
        SAND = "minecraft:sand", LEAVES = "minecraft:oak_leaves", BREAD = "minecraft:bread";

    private final GatherRig rig = new GatherRig();
    private GatherJob job;

    private void start(Map<String, Object> want, com.vulpine.mcb.core.body.Body... bodies) {
        start(want, 0, bodies);
    }

    private void start(Map<String, Object> want, int exploreCap, com.vulpine.mcb.core.body.Body... bodies) {
        start(want, exploreCap, Map.of(), bodies);
    }

    private void start(Map<String, Object> want, int exploreCap, Map<String, Object> options, com.vulpine.mcb.core.body.Body... bodies) {
        var factory = GatherJob.factory(rig.pack, ReachFixtures::world);
        rig.hub.register(GatherJob.KIND, (request, context) -> {
            var made = factory.create(request, context);
            job = (GatherJob) made;
            return made;
        });
        var payload = new java.util.HashMap<String, Object>(Map.of("want", want, "starter_tools", false, "explore_cap", exploreCap));
        payload.putAll(options);
        rig.hub.start(new JobRequest("g", GatherJob.KIND, payload), rig, List.of(bodies));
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

    /** It comes in where the vein is nearest, though the blocks further in have more about them. */
    @Test
    void aBodyThatPicksAVeinIsSeatedAtItsNearestBlock() {
        line(5, 15, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(RAW, 64), a);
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
    void aSecondBodyOnTheOnlyVeinComesInFromTheFarEndAndTakesItsSide() {
        var vein = line(6, 15, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", 0.5, 2.5);
        start(Map.of(RAW, 64), a, b);
        untilTold(a, b);
        assertEquals(Set.of("a", "b"), deposit(at(6, 0)).seats().keySet());
        assertEquals(at(6, 0), deposit(at(6, 0)).seats().get("a").anchor(), "the near end");
        assertEquals(at(15, 0), deposit(at(6, 0)).seats().get("b").anchor(), "the far end");
        assertEquals(vein, union(walk(a), walk(b)));
        assertTrue(walk(a).stream().allMatch(c -> walk(b).stream().allMatch(d -> c.x() < d.x())), walk(a) + " and " + walk(b));
        assertEquals(Set.of(at(6, 0)), claimed("a"), "a walk holds the first block of a vein only");
        assertEquals(Set.of(at(15, 0)), claimed("b"));
        assertEquals(2, events("job_deposit_seat").size());
    }

    private static Set<Cell> union(Set<Cell> one, Set<Cell> other) {
        var all = new LinkedHashSet<>(one);
        all.addAll(other);
        return all;
    }

    /** Fewer blocks than one walk takes: each holds its own side, and neither waits for what the other holds. */
    @Test
    void aVeinOfFewBlocksIsHeldOnlySideBySide() {
        var vein = line(6, 11, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", 0.5, 2.5);
        start(Map.of(RAW, 64), a, b);
        untilTold(a, b);
        assertEquals(3, walk(a).size(), walk(a).toString());
        assertEquals(vein, union(walk(a), walk(b)));
        assertEquals(1, claimed("a").size());
        assertEquals(1, claimed("b").size());
        assertTrue(events("job_wait").stream().noneMatch(e -> e.get("reason").equals("candidate_claimed")),
            events("job_wait").toString());
    }

    @Test
    void aWalkIsForTheBlocksOfOneDepositAndAnotherBodyTakesTheNext() {
        var first = line(6, 8, 0, IRON_ORE);
        var second = line(11, 13, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        var b = miner("b", 0.5, 2.5);
        start(Map.of(RAW, 64), a, b);
        untilTold(a, b);
        assertEquals(first, walk(a));
        assertEquals(second, walk(b));
    }

    @Test
    void aBodyThatJoinsTakesTheVeinWithTheMostLeftForEachBodyOnIt() {
        var big = line(5, 12, 0, IRON_ORE);
        line(-14, -12, 0, IRON_ORE);
        var a = miner("a", 3.5, 2.5);
        var b = miner("b", -9.5, 2.5);
        var c = miner("c", -8.5, -2.5);
        start(Map.of(RAW, 96), a, b, c);
        untilTold(a, b, c);
        assertEquals(Set.of("a", "c"), deposit(at(5, 0)).seats().keySet());
        assertEquals(Set.of("b"), deposit(at(-14, 0)).seats().keySet());
        assertTrue(big.containsAll(walk(c)), walk(c).toString());
        assertTrue(walk(c).stream().noneMatch(claimed("a")::contains), claimed("a") + " and " + walk(c));
    }

    /** Six blocks twenty off are worth less to it than four beside it. */
    @Test
    void aBodyThatJoinsGoesByHowFarTheVeinIsToo() {
        line(14, 19, 0, IRON_ORE);
        line(-14, -11, 0, IRON_ORE);
        var a = miner("a", 12.5, 2.5);
        var b = miner("b", -9.5, 2.5);
        var c = miner("c", -8.5, -2.5);
        start(Map.of(RAW, 96), 0, Map.of("home", List.of(0, 64, 0)), a, b, c);
        untilTold(a, b, c);
        assertEquals(Set.of("a"), deposit(at(14, 0)).seats().keySet());
        assertEquals(Set.of("b", "c"), deposit(at(-14, 0)).seats().keySet());
    }

    @Test
    void aSeatedBodyTakesItsDepositsBlocksBeyondItsView() {
        var vein = line(5, 11, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        var factory = GatherJob.factory(rig.pack, ReachFixtures::world);
        rig.hub.register(GatherJob.KIND, (request, context) -> {
            var made = factory.create(request, context);
            job = (GatherJob) made;
            return made;
        });
        rig.hub.start(new JobRequest("g", GatherJob.KIND, Map.of("want", Map.of(RAW, 64), "starter_tools", false,
            "vision_radius", 6)), rig, List.of(a));
        untilTold(a);
        assertEquals(vein, walk(a));
    }

    @Test
    void aTreeBesideWhereAnotherDigsIsLeftForOneThatIsNot() {
        var beside = tree(5, 0, 4);
        var apart = tree(5, 12, 4);
        line(8, 9, 1, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(LOG, 4), a);
        job.deposits.note(at(8, 1));
        job.takeSeat("x", at(8, 1));
        untilTold(a);
        assertTrue(walk(a).stream().noneMatch(beside::contains), "someone digs at the foot of that tree: " + walk(a));
        assertEquals(apart, walk(a));
    }

    /** The piece of a body that has broken blocks of its vein ends when its side is empty, wanted count or not. */
    @Test
    void aStartedSideThatIsEmptyEndsTheStepAndTheBodyTakesOtherWork() {
        var near = line(1, 3, 0, IRON_ORE);
        var far = line(-12, -10, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(RAW, 64), a);
        untilTold(a);
        assertEquals("breakBlock", a.calls().getLast().op());
        near.forEach(cell -> rig.world.set(cell, "minecraft:air"));
        a.last().done("");
        rig.until(() -> a.calls().getLast().op().equals("goTo"));
        assertEquals(far, walk(a));
        assertEquals(1, events("job_step_done").size(), events("job_step_done").toString());
    }

    /** What others hold of a vein is not its side: with nothing left to it, it gets up and its piece ends, once. */
    @Test
    void aBodyWhoseSideOthersHoldGetsUpFromTheVein() {
        var vein = line(1, 6, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(RAW, 64), a);
        untilTold(a);
        var first = (Cell) a.calls().getLast().args().getFirst();
        vein.stream().filter(cell -> !cell.equals(first))
            .forEach(cell -> assertTrue(rig.hub.claims().claim(ClaimKey.cell(cell), "x", rig.now)));
        rig.world.set(first, "minecraft:air");
        a.last().done("");
        rig.until(() -> !events("job_step_done").isEmpty());
        rig.run(3);
        assertTrue(seated().isEmpty(), seated().toString());
        assertEquals(1, events("job_step_done").size(), events("job_step_done").toString());
    }

    @Test
    void aSideThatIsGoneBeforeItWasStartedIsLeftForOtherWorkInTheSameStep() {
        var near = line(8, 10, 0, IRON_ORE);
        var far = line(-12, -10, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(RAW, 64), a);
        untilTold(a);
        assertEquals(near, walk(a));
        near.forEach(cell -> rig.world.set(cell, "minecraft:air"));
        a.last().done("");
        rig.run(2);
        assertEquals(far, walk(a));
        assertEquals(Set.of("a"), deposit(at(-12, 0)).seats().keySet());
        assertTrue(events("job_step_done").isEmpty(), events("job_step_done").toString());
    }

    /** A new share ends the mining task, not the mining: the body keeps its place on the vein. */
    @Test
    void aSeatOutlastsAMiningTaskThatAnotherFollows() {
        line(1, 6, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(RAW, 64), a);
        untilTold(a);
        assertEquals("breakBlock", a.calls().getLast().op());
        var first = (Cell) a.calls().getLast().args().getFirst();
        job.worker("a").reassign(Map.of(RAW, 32));
        rig.world.set(first, "minecraft:air");
        a.inventory(new Inventory(Map.of(STONE_PICKAXE, 1, RAW, 1), 30));
        a.last().done("");
        rig.until(() -> a.calls().size() > 1);
        assertEquals(1, events("job_step_done").size(), events("job_step_done").toString());
        assertEquals(Set.of("a"), seated());
        assertEquals(1, events("job_deposit_seat").size(), events("job_deposit_seat").toString());
    }

    /** It eats where it digs. */
    @Test
    void aBodyThatEatsKeepsItsSeat() {
        line(1, 6, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        a.inventory(new Inventory(Map.of(STONE_PICKAXE, 1, BREAD, 2), 30));
        start(Map.of(RAW, 64), a);
        untilTold(a);
        var first = (Cell) a.calls().getLast().args().getFirst();
        a.vitals(new Vitals(20, 20, 14, 0));
        job.worker("a").reassign(Map.of(RAW, 32));
        rig.world.set(first, "minecraft:air");
        a.last().done("");
        rig.until(() -> a.calls().getLast().op().equals("eat"));
        assertEquals(Set.of("a"), seated());
    }

    /** A body that goes to do something else holds no side: the others split the vein without it. */
    @Test
    void aSeatEndsWhenItsBodyTurnsToOtherWork() {
        line(6, 11, 0, IRON_ORE);
        var a = miner("a", 0.5, 0.5);
        start(Map.of(RAW, 3, TABLE, 1), a);
        untilTold(a);
        assertEquals(Set.of("a"), seated());
        a.inventory(new Inventory(Map.of(STONE_PICKAXE, 1, RAW, 3, "minecraft:oak_planks", 4), 30));
        a.last().done("");
        rig.until(() -> !events("job_step_done").isEmpty());
        rig.run(2);
        assertTrue(rig.running(), "the table is still to be made");
        assertTrue(seated().isEmpty(), seated().toString());
    }

    /** The waits for what a break gave to show and be picked up: the body is bringing it in, not standing about. */
    private static final Set<String> DROP_WAITS = Set.of("drops_falling_or_spawning", "pickup_delay");

    /** Design 8.1, test 1, without the pool's stop rule (steps 5 and 6): the vein is mined out by both. */
    @Test
    void twoBodiesSplitOneVeinFromOppositeSidesAndBothMineItOut() {
        var vein = line(-6, 5, 0, IRON_ORE);
        var a = rig.body("a", -10, 0).give(STONE_PICKAXE, 1);
        var b = rig.body("b", 10, 0).give(STONE_PICKAXE, 1);
        a.breakTicks = b.breakTicks = 20;
        start(Map.of(RAW, 64), a, b);
        var idle = new java.util.HashMap<ActingBody, Integer>();
        rig.until(() -> {
            var standing = vein.stream().filter(c -> rig.world.state(c).equals(IRON_ORE)).toList();
            boolean unclaimed = standing.stream().anyMatch(c -> rig.hub.claims().owner(ClaimKey.cell(c), rig.now).isEmpty());
            for (var body : List.of(a, b)) {
                int ticks = idle.merge(body, 1, Integer::sum);
                if (body.busy() || !unclaimed || rig.now < 5 || DROP_WAITS.contains(job.worker(body.id()).ops.wait)) idle.put(body, 0);
                else assertTrue(ticks <= 3, body.id() + " stands while there is vein nobody holds, tick " + rig.now + " " + job.worker(body.id()).ops.wait);
            }
            return standing.isEmpty();
        });
        var brokenByA = broken(a);
        var brokenByB = broken(b);
        assertEquals(vein.size(), brokenByA.size() + brokenByB.size(), a.log + " " + b.log);
        assertEquals(vein, union(Set.copyOf(brokenByA), Set.copyOf(brokenByB)), "no block twice");
        assertTrue(brokenByA.size() >= 4 && brokenByB.size() >= 4, brokenByA.size() + " and " + brokenByB.size());
        assertEquals(at(5, 0), brokenByB.getFirst(), "from the end away from the other");
        assertTrue(brokenByA.stream().allMatch(c -> brokenByB.stream().allMatch(d -> c.x() < d.x())), brokenByA + " and " + brokenByB);
    }

    /** Design 8.1, test 1: both mine the vein from their ends, and the job is done when the count is held. */
    @Test
    void twoBodiesSplitOneVeinFromOppositeSidesAndBothMineUntilDone() {
        var vein = line(-6, 5, 0, IRON_ORE);
        var a = rig.body("a", -10, 0).give(STONE_PICKAXE, 1);
        var b = rig.body("b", 10, 0).give(STONE_PICKAXE, 1);
        a.breakTicks = b.breakTicks = 20;
        start(Map.of(RAW, 12), a, b);
        rig.until(() -> !rig.running());
        assertEquals("done", rig.stop());
        var brokenByA = broken(a);
        var brokenByB = broken(b);
        assertEquals(vein.size(), brokenByA.size() + brokenByB.size(), a.log + " " + b.log);
        assertEquals(vein, union(Set.copyOf(brokenByA), Set.copyOf(brokenByB)), "no block twice");
        assertTrue(brokenByA.size() >= 4 && brokenByB.size() >= 4, brokenByA.size() + " and " + brokenByB.size());
        assertEquals(at(5, 0), brokenByB.getFirst(), "from the end away from the other");
        assertTrue(brokenByA.stream().allMatch(c -> brokenByB.stream().allMatch(d -> c.x() < d.x())), brokenByA + " and " + brokenByB);
        assertEquals(12, a.count(RAW) + b.count(RAW));
    }

    /** Design 8.1, test 2: a vein holding more than the want is mined out by the body that began it. */
    @Test
    void aVeinHoldingMoreThanTheWantIsMinedOut() {
        var vein = line(-6, 5, 0, IRON_ORE);
        var a = rig.body("a", -10, 0).give(STONE_PICKAXE, 1);
        a.breakTicks = 20;
        start(Map.of(RAW, 5), a);
        rig.until(() -> !rig.running());
        assertEquals("done", rig.stop());
        assertEquals(vein.size(), broken(a).size(), a.log.toString());
        assertEquals(12, a.count(RAW));
        assertTrue(vein.stream().noneMatch(c -> rig.world.state(c).equals(IRON_ORE)));
    }

    /** Design 8.1, test 3: with finishing off the count stops the mining, a break in flight finishing. */
    @Test
    void withFinishingOffMiningStopsAtTheCount() {
        var vein = line(-6, 5, 0, IRON_ORE);
        var a = rig.body("a", -10, 0).give(STONE_PICKAXE, 1);
        a.breakTicks = 20;
        start(Map.of(RAW, 5), 0, Map.of("finish_deposits", false), a);
        rig.until(() -> !rig.running());
        assertEquals("done", rig.stop());
        assertTrue(a.count(RAW) >= 5 && a.count(RAW) <= 6, "" + a.count(RAW));
        assertTrue(vein.stream().anyMatch(c -> rig.world.state(c).equals(IRON_ORE)));
    }

    /** Two bodies, the count met by the first alone: the second, not yet at a block of the vein, is unseated and settles. */
    @Test
    void aBodySeatedButNotStartedAtTheCountIsUnseatedAndSettles() {
        line(-6, 5, 0, IRON_ORE);
        var a = rig.body("a", -10, 0).give(STONE_PICKAXE, 1);
        var b = rig.body("b", 150, 0).give(STONE_PICKAXE, 1);
        a.breakTicks = 20;
        start(Map.of(RAW, 5), a, b);
        rig.until(() -> !rig.running());
        assertEquals("done", rig.stop());
        assertEquals(List.of(), broken(b), b.log.toString());
        assertEquals(12, a.count(RAW));
        assertTrue(job.deposits.deposits().stream().allMatch(d -> d.seats().isEmpty()));
    }

    private List<String> pieces(String kind) {
        return events("job_piece").stream().filter(e -> e.get("kind").equals(kind)).map(e -> (String) e.get("body")).toList();
    }

    /** Design 8.1, test 5a: what the known deposits cover is worked, and nobody goes looking for more. */
    @Test
    void aFreeBodyExploresOnlyWhenKnownDepositsDoNotCover() {
        line(-6, 5, 0, IRON_ORE);
        line(-6, 5, 12, IRON_ORE);
        var a = rig.body("a", -10, 0).give(STONE_PICKAXE, 1);
        var b = rig.body("b", 10, 12).give(STONE_PICKAXE, 1);
        start(Map.of(RAW, 20), 8, a, b);
        rig.until(() -> !rig.running());
        assertEquals("done", rig.stop());
        assertEquals(List.of(), pieces("find"), events("job_piece").toString());
        assertEquals(2, pieces("deposit").size(), events("job_piece").toString());
        assertTrue(rig.hub.events(0).stream().noneMatch(e -> e.type().equals("job_wait")
            && "no_source_in_view".equals(e.data().get("reason"))));
        assertTrue(a.count(RAW) > 0 && b.count(RAW) > 0, a.count(RAW) + " " + b.count(RAW));
    }

    /** Design 8.1, test 5b: what they do not cover is looked for by the body the known vein has no side for. */
    @Test
    void aFreeBodyExploresWhenKnownDepositsDoNotCover() {
        line(-6, 5, 0, IRON_ORE);
        var a = rig.body("a", -10, 0).give(STONE_PICKAXE, 1);
        var b = rig.body("b", 10, 0).give(STONE_PICKAXE, 1);
        start(Map.of(RAW, 30), 8, a, b);
        rig.run(200);
        assertTrue(pieces("find").contains("b"), events("job_piece").toString());
        assertEquals(List.of("a"), pieces("deposit"), events("job_piece").toString());
    }

    /** Design 4.3: a free body starts no deposit while what the others work gives what the team is short of. */
    @Test
    void aFreeBodyStartsNoTreeWhileTheTreeAnotherFellsCoversTheShortage() {
        var first = tree(4, 0, 4);
        var second = tree(-4, 0, 4);
        var a = rig.body("a", 2, 0);
        var b = rig.body("b", -2, 0);
        start(Map.of(LOG, 4), a, b);
        rig.until(() -> !rig.running());
        assertEquals("done", rig.stop());
        var standing = java.util.stream.Stream.of(first, second)
            .filter(t -> t.stream().allMatch(c -> String.valueOf(rig.world.state(c)).startsWith(LOG))).count();
        assertEquals(1, standing, events("job_deposit_seat").toString());
        assertEquals(4, a.count(LOG) + b.count(LOG));
    }

    /** A body with nothing to take says so once, and again only after it was given a piece since. */
    @Test
    void shareDoneIsSaidOnceUntilTheBodyIsGivenAPiece() {
        start(Map.of(LOG, 8), miner("a", 0.5, 0.5), miner("b", 3.5, 0.5));
        var bulk = new WorkPool.Piece(LOG, WorkPool.Kind.BULK, null);
        job.pool.idle("b");
        assertEquals(0, shareDones("b"), "nobody else holds a piece: nobody to wait for");
        job.pool.given("a", bulk, 4);
        job.pool.idle("b");
        job.pool.idle("b");
        assertEquals(1, shareDones("b"));
        job.pool.given("b", bulk, 4);
        job.pool.release("b");
        job.pool.idle("b");
        assertEquals(2, shareDones("b"), "given a piece since, it says so anew");
    }

    /** A body done with all it was given says so once, whoever holds a piece, until it is given work again. */
    @Test
    void aDoneBodySaysSoOnceUntilItIsGivenWorkAgain() {
        start(Map.of(LOG, 8), miner("a", 0.5, 0.5), miner("b", 3.5, 0.5));
        job.pool.done("b");
        job.pool.done("b");
        assertEquals(1, shareDones("b"), "the job goes on, so another is at work, piece or not");
        job.pool.idle("b");
        assertEquals(1, shareDones("b"), "done or idle, it is the same stretch");
        job.pool.working("b");
        job.pool.done("b");
        assertEquals(2, shareDones("b"), "given work since, it says so anew");
    }

    private long shareDones(String body) {
        return events("job_wait").stream().filter(e -> body.equals(e.get("body")) && GatherJob.SHARE_DONE.equals(e.get("reason"))).count();
    }

    /** What the others' deposits are still to give is counted against the shortage, and not this body's own. */
    @Test
    void theDepositsOthersSitOnAreComingIn() {
        var log = tree(6, 0, 4).iterator().next();
        start(Map.of(LOG, 8), miner("a", 0.5, 0.5));
        rig.run(2);
        assertEquals(Set.of("a"), deposit(log).seats().keySet());
        assertTrue(job.raw(LOG));
        assertEquals(java.util.Optional.of(LOG), job.rawWant(List.of(LOG)));
        assertEquals(4, job.deposits.coming(LOG, "b"), 1e-9);
        assertEquals(0, job.deposits.coming(LOG, "a"), 1e-9);
    }

    private static List<Cell> broken(ActingBody body) {
        return body.log.stream().filter(l -> l.startsWith("break ")).map(l -> Cell.parse(l.substring("break ".length()))).toList();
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
    void bodiesAreUnseatedWhenTheTeamHoldsTheCountAndVeinIsLeft() {
        for (int z = 2; z <= 4; z++) line(-15, 15, z, IRON_ORE);
        var a = rig.body("a", 0, 0).give(STONE_PICKAXE, 1);
        var b = rig.body("b", -6, 0).give(STONE_PICKAXE, 1);
        start(Map.of(RAW, 64), 0, Map.of("finish_deposits", false), a, b);
        rig.until(() -> a.inventory().count(RAW) + b.inventory().count(RAW) >= 64 && seated().isEmpty());
        assertTrue(events("job_deposit_seat").stream().anyMatch(e -> e.get("body").equals("a")));
        assertTrue(job.deposits.deposits().stream().anyMatch(d -> !d.finished()), "there is vein left to sit on");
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
