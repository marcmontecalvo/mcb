package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** A log of a tree that grew is the whole tree's, for one body. */
class FellTreeTest {
    private static final String LEAVES = "minecraft:oak_leaves", BIRCH = "minecraft:birch_log", SAPLING = "minecraft:oak_sapling";
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);

    private Set<Cell> trunk(int x, int z, int height, String log) {
        var logs = new LinkedHashSet<Cell>();
        for (int y = 64; y < 64 + height; y++) {
            rig.put(x, y, z, log);
            logs.add(new Cell(x, y, z));
        }
        return logs;
    }

    private Set<Cell> tree(int x, int z, int height) {
        rig.put(x, 64 + height, z, LEAVES).put(x, 63 + height, z + 1, LEAVES);
        return trunk(x, z, height, LOG);
    }

    /** Finishing is off: these are about which logs a count takes, and a leafless column is a vein finishing would empty. */
    private GatherRig want(int logs) {
        return rig.start(Map.of("want", Map.of(LOG, logs), "starter_tools", false, "explore_cap", 0, "finish_deposits", false));
    }

    private Set<Cell> standing(Set<Cell> cells) {
        var left = new LinkedHashSet<>(cells);
        left.removeIf(c -> BlockState.isAir(rig.world.state(c)));
        return left;
    }

    private static List<String> breaks(ActingBody body) { return body.log.stream().filter(l -> l.startsWith("break")).toList(); }

    @Test
    void theWholeTreeComesDownForAFewLogs() {
        var logs = tree(4, 0, 6);
        assertEquals("done", want(3).run(2000).stop());
        assertEquals(Set.of(), standing(logs));
        assertEquals(6, bot.count(LOG), "what was not asked for is kept");
        assertEquals(6, rig.metrics("bot").get("mined"));
        assertEquals(0, rig.metrics("bot").get("stalls"));
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).isEmpty());
    }

    @Test
    void theNextTreeIsLeftWhenOneWasEnough() {
        var near = tree(4, 0, 5);
        var far = tree(-9, 0, 5);
        assertEquals("done", want(5).run(2000).stop());
        assertEquals(Set.of(), standing(near));
        assertEquals(far, standing(far));
    }

    @Test
    void twoTreesWhenOneIsNotEnough() {
        var logs = tree(4, 0, 5);
        logs.addAll(tree(-9, 0, 5));
        assertEquals("done", want(6).run(4000).stop());
        assertEquals(Set.of(), standing(logs));
    }

    @Test
    void logsOfAnotherJobStand() {
        var logs = tree(4, 0, 6);
        var house = Set.of(new Cell(4, 68, 0), new Cell(4, 69, 0));
        rig.hub.start(new OwningJob(house), rig.dimension(), List.of());
        assertEquals("done", want(3).run(2000).stop());
        assertEquals(house, standing(logs));
        assertEquals(4, bot.count(LOG));
    }

    @Test
    void protectedLogsAndLeavesStand() {
        var logs = tree(4, 0, 5);
        rig.put(3, 64, 0, LEAVES).put(3, 65, 0, LEAVES);
        var keep = new LinkedHashSet<>(Set.of(new Cell(3, 64, 0), new Cell(3, 65, 0), new Cell(4, 67, 0)));
        rig.start(Map.of("want", Map.of(LOG, 2), "starter_tools", false, "explore_cap", 0, "protected_cells",
            keep.stream().map(c -> List.of(c.x(), c.y(), c.z())).toList())).run(2000);
        assertEquals("done", rig.stop());
        assertEquals(keep, standing(keep));
        assertEquals(Set.of(new Cell(4, 67, 0)), standing(Set.of(new Cell(4, 64, 0), new Cell(4, 65, 0), new Cell(4, 66, 0), new Cell(4, 67, 0))));
        assertTrue(standing(logs).contains(new Cell(4, 68, 0)), "the part over a protected log is another tree, not asked for");
    }

    @Test
    void whatHidesALogIsCut() {
        var logs = tree(4, 0, 4);
        for (int y = 66; y < 68; y++) rig.put(3, y, 0, LEAVES).put(5, y, 0, LEAVES).put(4, y, 1, LEAVES).put(4, y, -1, LEAVES);
        assertEquals("done", want(4).run(3000).stop());
        assertEquals(Set.of(), standing(logs));
        assertTrue(bot.asked("break " + new Cell(3, 66, 0).text()) > 0, bot.log.toString());
    }

    @Test
    void theLogsThatFellAreCollectedAndWhatElseDropsIsNotChased() {
        tree(4, 0, 5);
        bot.throwDrops = 2;
        rig.drops.add(new Drop("s", SAPLING, 1, 8.5, 64, 4.5));
        assertEquals("done", want(5).run(3000).stop());
        assertEquals(5, bot.count(LOG));
        assertEquals(0, bot.asked("goTo " + new Cell(8, 64, 4).text()));
        assertFalse(rig.have().containsKey(SAPLING));
    }

    @Test
    void aBodyThatLeavesHalfWayLeavesTheRestToTheOthers() {
        var logs = tree(4, 0, 6);
        want(6);
        rig.until(() -> standing(logs).size() == 4);
        assertTrue(rig.hub.claims().owner(ClaimKey.tree(new Cell(4, 64, 0)), rig.now).isPresent());
        var other = rig.body("other", -3, 0);
        rig.hub.join("g", other);
        rig.hub.leave("g", "bot");
        assertFalse(bot.busy());
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).isEmpty());
        rig.run(3000);
        assertEquals(Set.of(), standing(logs));
        assertEquals(4, other.count(LOG));
    }

    @Test
    void theLogsABodyBrokeBeforeItLeftAreCollectedByTheOneThatFinishesTheTree() {
        var logs = tree(4, 0, 6);
        bot.throwDrops = 2;
        want(6);
        rig.until(() -> standing(logs).size() == 4);
        var other = rig.body("other", -3, 0);
        rig.hub.join("g", other);
        rig.hub.leave("g", "bot");
        assertEquals(2, rig.drops.size(), "the two the first body broke lie where they were thrown");
        assertEquals("done", rig.run(4000).stop());
        assertEquals(6, other.count(LOG));
        assertEquals(List.of(), rig.drops);
    }

    @Test
    void oneBodyToATree() {
        var logs = tree(4, 0, 6);
        bot.breakTicks = 90;
        var other = rig.body("other", 0, 1);
        assertEquals("missing", want(64).run(6000).stop());
        assertEquals(Set.of(), standing(logs));
        assertTrue(breaks(bot).isEmpty() || breaks(other).isEmpty(), breaks(bot) + " and " + breaks(other));
    }

    @Test
    void twoBodiesFellTwoTreesAndNeverTheSameLog() {
        var logs = tree(4, 0, 6);
        logs.addAll(tree(-5, 0, 6));
        var other = rig.body("other", 0, 1);
        assertEquals("missing", want(64).run(6000).stop());
        assertEquals(Set.of(), standing(logs));
        var by = new HashMap<String, Integer>();
        var all = new ArrayList<>(breaks(bot));
        all.addAll(breaks(other));
        all.forEach(b -> by.merge(b, 1, Integer::sum));
        assertTrue(by.values().stream().allMatch(n -> n == 1), by.toString());
        assertEquals(6, breaks(bot).stream().filter(b -> logs.stream().anyMatch(c -> b.endsWith(" " + c.text()))).count());
    }

    @Test
    void aTreeAnotherJobsFellerIsOnIsLeftToItAndTakenOnceItIsFree() {
        var logs = tree(4, 0, 4);
        rig.hold(ClaimKey.tree(new Cell(4, 64, 0)), 300);
        want(4).run(250);
        assertEquals(logs, standing(logs));
        assertTrue(rig.running());
        assertEquals("done", rig.run(2000).stop());
        assertEquals(Set.of(), standing(logs));
    }

    @Test
    void aTreeWithALogInAnotherBodysHandsWaitsForIt() {
        var logs = tree(4, 0, 4);
        rig.hold(ClaimKey.cell(new Cell(4, 66, 0)), 300);
        var far = tree(-9, 0, 4);
        assertEquals("done", want(4).run(2000).stop());
        assertEquals(logs, standing(logs), "it went to the other tree");
        assertEquals(Set.of(), standing(far));
    }

    @Test
    void whatIsNotASingleGrownTreeIsTakenLogByLog() {
        var leafless = trunk(4, 0, 5, LOG);
        assertEquals("done", want(1).run(1000).stop());
        assertEquals(4, standing(leafless).size());
    }

    @Test
    void aLeaflessColumnIsMinedOutWhenDepositsAreFinished() {
        var leafless = trunk(4, 0, 5, LOG);
        var started = rig.start(Map.of("want", Map.of(LOG, 1), "starter_tools", false, "explore_cap", 0));
        assertEquals("done", started.run(2000).stop());
        assertEquals(Set.of(), standing(leafless));
    }

    @Test
    void leavesAPlayerPutDownMakeNoTree() {
        var logs = trunk(4, 0, 5, LOG);
        rig.put(4, 69, 0, LEAVES + "[distance=1,persistent=true,waterlogged=false]");
        assertEquals("done", want(1).run(1000).stop());
        assertEquals(4, standing(logs).size());
    }

    @Test
    void aGiantIsTakenLogByLog() {
        var logs = trunk(4, 0, 6, LOG);
        for (int[] c : new int[][] {{5, 0}, {4, 1}, {5, 1}}) logs.addAll(trunk(c[0], c[1], 6, LOG));
        rig.put(4, 70, 0, LEAVES);
        assertEquals("done", want(2).run(1000).stop());
        assertEquals(22, standing(logs).size());
    }

    @Test
    void logsThatWereNotAskedForDoNotCount() {
        var oak = tree(4, 0, 3);
        rig.put(5, 64, 0, BIRCH);
        tree(-9, 0, 3);
        assertEquals("done", want(6).run(4000).stop());
        assertEquals(Set.of(), standing(oak));
        assertEquals(6, bot.count(LOG));
    }

    @Test
    void aTreeThatCannotBeFelledIsPassedOverForThisStep() {
        var logs = tree(4, 0, 4);
        bot.breakFails.put(LOG, "obstructed");
        rig.start(Map.of("want", Map.of(LOG, 4), "starter_tools", false, "explore_cap", 0)).run(4000);
        assertEquals(logs, standing(logs));
        assertEquals("missing", rig.stop());
        assertTrue(breaks(bot).size() < 60, "no spinning: " + breaks(bot).size());
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).isEmpty());
    }
}
