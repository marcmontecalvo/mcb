package com.vulpine.mcb.core.gather;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TeamTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private static final Cell NEAR = new Cell(-3, 64, 0);

    private static Map<String, Integer> full() {
        var full = new LinkedHashMap<String, Integer>();
        full.put("minecraft:dirt", 27 * 64);
        return full;
    }

    @Test
    void twoBodiesSplitAndFinish() {
        for (int x = 3; x < 11; x++) for (int z = -4; z < 5; z++) rig.put(x, 64, z, "minecraft:sand");
        var second = rig.body("second", 0, 2);
        rig.start(Map.of("want", Map.of("minecraft:sand", 64), "starter_tools", false));
        assertEquals("done", rig.run(4000).stop());
        // Sand is dug anywhere: the team count stops them, so what each has is not 32 and 32.
        assertTrue(bot.count("minecraft:sand") + second.count("minecraft:sand") >= 64);
        assertTrue(bot.count("minecraft:sand") > 0 && second.count("minecraft:sand") > 0);
    }

    @Test
    void aSuspendedBodyGivesItsWorkBackWhileTheOtherKeepsDiggingAndTheJobWaitsForNobody() {
        field(10);
        var second = rig.body("second", 0, 2);
        rig.start(Map.of("want", Map.of(SAND, 150), "starter_tools", false));
        rig.until(() -> bot.count(SAND) > 0 && second.count(SAND) > 0);
        var stop = Held.by(rig.hub, "defend", "bot");
        rig.run(1);
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).isEmpty(), "its claims are free for the other");
        int held = bot.count(SAND), asked = bot.log.size(), secondHeld = second.count(SAND);
        rig.run(300);
        assertEquals(asked, bot.log.size(), "nothing is asked of a body the guard has");
        assertEquals(held, bot.count(SAND));
        assertTrue(second.count(SAND) > secondHeld, "the other body goes on");
        assertTrue(rig.running(), "the suspended body is still of the job");
        assertTrue(rig.state().get("bodies").toString().contains("bot"), "and still named in it");

        stop.cancel();
        rig.run(4000);
        assertEquals("done", rig.stop());
        assertTrue(bot.count(SAND) + second.count(SAND) >= 150);
        assertTrue(bot.log.size() > asked, "the resumed body took work again");
    }

    @Test
    void whenEveryBodyIsSuspendedTheJobWaitsAndResumesWhereItWas() {
        field(10);
        rig.start(Map.of("want", Map.of(SAND, 150), "starter_tools", false));
        rig.until(() -> bot.count(SAND) > 0);
        var stop = Held.by(rig.hub, "defend", "bot");
        rig.run(500);
        assertTrue(rig.running(), "the job waits for its only body");
        stop.cancel();
        assertEquals("done", rig.run(4000).stop());
    }

    private void field(int rows) {
        for (int x = 3; x < 11; x++) for (int z = -rows; z < rows; z++) rig.put(x, 64, z, "minecraft:sand");
    }

    @Test
    void aFastBodyKeepsDiggingWhileASlowOneDoes() {
        field(10);
        var second = rig.body("second", 0, 2);
        second.breakTicks = 200;
        rig.start(Map.of("want", Map.of("minecraft:sand", 150), "starter_tools", false));
        assertEquals("done", rig.run(12_000).stop());
        assertTrue(bot.count("minecraft:sand") > 100, bot.count("minecraft:sand") + "+" + second.count("minecraft:sand"));
    }

    private static final String SAND = "minecraft:sand";

    private java.util.List<Map<String, Object>> waits() {
        return rig.hub.events(0).stream().filter(e -> e.type().equals("job_wait")).map(e -> e.data()).toList();
    }

    /** oak_log_two: one done at its 32 stood while the other, 12 short, gathered them alone. */
    @Test
    void aBodyHoldingMostOfTheWantLeavesTheRestToTheOther() {
        field(10);
        var second = rig.body("second", 0, 2);
        rig.start(Map.of("want", Map.of(SAND, 64), "starter_tools", false));
        rig.until(() -> bot.count(SAND) > 0 && second.count(SAND) > 0);
        bot.give(SAND, 20 - bot.count(SAND));
        bot.breakTicks = 40;
        second.give(SAND, 32 - second.count(SAND));
        assertEquals("done", rig.run(6000).stop());
        assertTrue(second.count(SAND) >= 36, bot.count(SAND) + "+" + second.count(SAND) + " " + waits());
        // A break under way when the count is reached still lands.
        int got = bot.count(SAND) + second.count(SAND);
        assertTrue(got >= 64 && got <= 66, "got " + got);
    }

    /** Design 8.1, test 4: bulk has no deposit to finish, so the team's count is the only stop. */
    @Test
    void bulkCobbleStopsAtTheCount() {
        for (int x = 3; x < 11; x++) for (int z = -5; z < 5; z++) for (int y = 62; y < 64; y++) rig.put(x, y, z, STONE);
        bot.give(PICKAXE, 1);
        var second = rig.body("second", 0, 2).give(PICKAXE, 1);
        rig.start(Map.of("want", Map.of(COBBLE, 40), "starter_tools", false));
        assertEquals("done", rig.run(6000).stop());
        int got = bot.count(COBBLE) + second.count(COBBLE);
        assertTrue(got >= 40 && got <= 42, "dug " + got);
        assertTrue(bot.count(COBBLE) > 0 && second.count(COBBLE) > 0);
        int breaks = bot.brokeWith.size() + second.brokeWith.size();
        assertTrue(breaks <= 42, "every break was needed: " + breaks);
    }

    /**
     * g6: the team held the count but each body, short of the whole want on its own, planned the rest unsized and
     * never brought it to the chest. What the team holds is a body's piece: it delivers what it has.
     */
    @Test
    void whatTheTeamHoldsIsDeliveredWithoutDiggingMore() {
        for (int x = 3; x < 9; x++) for (int z = -3; z < 4; z++) rig.put(x, 64, z, STONE);
        bot.give(PICKAXE, 1).give(COBBLE, 20);
        var second = rig.body("second", 0, 2).give(PICKAXE, 1).give(COBBLE, 20);
        rig.chest(NEAR.x(), NEAR.y(), NEAR.z(), Map.of()).start(Map.of("want", Map.of(COBBLE, 40), "starter_tools", false,
            "deliver", Map.of("container", java.util.List.of(NEAR.x(), NEAR.y(), NEAR.z()))));
        assertEquals("done", rig.run(3000).stop(), rig.missing() + " " + waits());
        assertEquals(0, bot.brokeWith.size() + second.brokeWith.size(), "nothing was short");
    }

    private void tree(int x, int z) {
        for (int y = 64; y < 68; y++) rig.put(x, y, z, LOG);
    }

    private long shareDone() {
        return rig.hub.events(0).stream().filter(e -> e.type().equals("job_wait") && GatherJob.SHARE_DONE.equals(e.data().get("reason"))).count();
    }

    /** One tree covers the want: the body that finds it taken and nothing else known says so once. */
    @Test
    void aBodyWithNothingToTakeWhileAnotherHoldsAPieceSaysSoOnce() {
        rig.put(4, 64, 0, LOG);
        bot.breakTicks = 60;
        rig.body("second", 0, 2);
        rig.start(Map.of("want", Map.of(LOG, 1), "starter_tools", false, "explore_cap", 8));
        rig.run(600);
        assertEquals(1, shareDone(), "said " + shareDone() + " " + waits() + rig.hub.events(0).stream().map(e -> e.type() + e.data()).toList());
    }

    private void tree(int x, int z, int height) {
        for (int y = 64; y < 64 + height; y++) rig.put(x, y, z, LOG);
        rig.put(x, 64 + height, z, "minecraft:oak_leaves");
    }

    /**
     * oak_log_two (qual-d8ece628): a free tree in view, but the tree another body fells still gives what the team is
     * short of, so beginning it would dig past the count. Nothing is claimed: the body's share is done, and it says
     * that once rather than a claimed block every retry, which ended the word and left it standing unexcused.
     */
    @Test
    void aBodyHoldingOffATreeTheOthersCoverSaysItsShareIsDone() {
        tree(4, 0, 4);
        tree(-4, 0, 4);
        bot.breakTicks = 100;
        var second = rig.body("second", 0, 1);
        second.breakTicks = 100;
        rig.start(Map.of("want", Map.of(LOG, 4), "starter_tools", false, "explore_cap", 8));
        rig.until(() -> bot.asked("break") + second.asked("break") > 0);
        rig.run(200);
        assertEquals(java.util.List.of(GatherJob.SHARE_DONE), waits().stream().map(w -> w.get("reason")).toList(),
            waits().toString());
        assertTrue(waits().stream().noneMatch(w -> w.containsKey("end")), waits().toString());
        assertEquals("done", rig.run(3000).stop());
        assertEquals(1, (bot.asked("break") > 0 ? 1 : 0) + (second.asked("break") > 0 ? 1 : 0),
            "one tree gives the count: the other is left standing");
    }

    /** raw_iron_two: one body held the count and stood, saying nothing, while the other brought down the tree it had begun. */
    @Test
    void aBodyDoneWhileAnotherFinishesItsTreeSaysSoOnce() {
        tree(4, 0, 6);
        bot.breakTicks = 100;
        var second = rig.body("second", -10, 10);
        rig.start(Map.of("want", Map.of(LOG, 8), "starter_tools", false, "explore_cap", 0));
        rig.until(() -> bot.asked("break") > 0);
        second.give(LOG, 8);
        assertEquals("done", rig.run(3000).stop());
        assertEquals(java.util.List.of(Map.of("body", "second", "reason", GatherJob.SHARE_DONE)), waits());
    }

    @Test
    void aBodyAloneNeverSaysItsShareIsDone() {
        field(4);
        bot.give(SAND, 25);
        rig.start(Map.of("want", Map.of(SAND, 32), "starter_tools", false));
        assertEquals("done", rig.run(6000).stop());
        assertEquals(java.util.List.of(), waits());
    }

    @Test
    void whatOneCannotGetAtTheOtherDoes() {
        field(5);
        var second = rig.body("second", 0, 2);
        for (int x = 3; x < 11; x++) for (int z = -5; z < 5; z++) second.unreachable.add(new Cell(x, 64, z));
        rig.start(Map.of("want", Map.of("minecraft:sand", 70), "starter_tools", false, "explore_cap", 0));
        assertEquals("done", rig.run(8000).stop(), rig.missing().toString());
        assertTrue(bot.count("minecraft:sand") > 50, bot.count("minecraft:sand") + "+" + second.count("minecraft:sand"));
        assertEquals(java.util.List.of(), waits(), "one that gave up has not done its share");
    }

    @Test
    void aHelpersStockIsFetchedAsHelpAndTheDeskKeepsCount() {
        var second = rig.body("second", 1, 1);
        bot.give(PICKAXE, 1).give(TABLE, 1);
        second.give(PICKAXE, 1);
        for (int x = 3; x < 9; x++) for (int z = -3; z < 4; z++) rig.put(x, 64, z, STONE);
        rig.chest(NEAR.x(), NEAR.y(), NEAR.z(), Map.of("minecraft:dirt", 64));
        var job = started(Map.of("want", Map.of(FURNACE, 1)));
        assertEquals("done", rig.run(3000).stop(), rig.missing().toString());
        assertTrue(second.asked("container DEPOSIT") >= 1);
        assertTrue(bot.asked("container WITHDRAW " + NEAR.text()) >= 1, bot.log.toString());
        assertEquals(rig.chests.get(NEAR).getOrDefault(COBBLE, 0), job.help.credit(NEAR, COBBLE),
            "what helpers brought is taken as help, so the desk counts what lies there: " + rig.chests.get(NEAR));
        assertEquals(64, rig.chests.get(NEAR).get("minecraft:dirt"), "what the job has no use for stays");
        assertTrue(bot.asked("break") + second.asked("break") <= 12, "mined " + bot.asked("break") + "+" + second.asked("break"));
    }

    /** Starts the job on every body and hands it back. */
    private GatherJob started(Map<String, Object> payload) {
        var made = GatherJob.factory(rig.pack, ReachFixtures::world);
        var job = new GatherJob[1];
        rig.hub.register(GatherJob.KIND, (request, context) -> {
            var created = made.create(request, context);
            job[0] = (GatherJob) created;
            return created;
        });
        rig.hub.start(new JobRequest("g", GatherJob.KIND, payload), rig, List.copyOf(rig.bodies.values()));
        return job[0];
    }

    @Test
    void aFullChestIsPassedOver() {
        bot.give(LOG, 2);
        rig.chest(NEAR.x(), NEAR.y(), NEAR.z(), full()).chest(6, 64, 0, Map.of())
            .start(Map.of("want", Map.of(LOG, 2), "deliver", Map.of()));
        assertEquals("done", rig.run(800).stop());
        assertEquals(2, rig.chests.get(new Cell(6, 64, 0)).get(LOG));
    }

    @Test
    void aDestroyedChestIsReplaced() {
        bot.give(CHEST, 1);
        rig.put(4, 64, 0, LOG).chest(NEAR.x(), NEAR.y(), NEAR.z(), Map.of())
            .start(Map.of("want", Map.of(LOG, 1), "deliver", Map.of())).run(3);
        rig.world.set(NEAR, "minecraft:air");
        rig.chests.remove(NEAR);
        assertEquals("done", rig.run(800).stop());
        assertEquals(1, rig.chests.values().iterator().next().get(LOG));
    }

    @Test
    void bothHalvesOfADoubleChestCount() {
        bot.give(LOG, 1);
        rig.put(NEAR.x(), NEAR.y(), NEAR.z(), "minecraft:chest[type=left]");
        rig.chests.put(NEAR, full());
        rig.start(Map.of("want", Map.of(LOG, 1), "deliver", Map.of("container", java.util.List.of(-3, 64, 0))));
        assertEquals("done", rig.run(400).stop());
    }

    @Test
    void onlyOneSharedTableIsPlaced() {
        var second = rig.body("second", 1, 1);
        for (var body : new ActingBody[] {bot, second}) body.give(TABLE, 1).give("minecraft:oak_planks", 8 * 32);
        rig.start(Map.of("want", Map.of(CHEST, 64)));
        for (int i = 0; i < 600 && rig.running(); i++) {
            rig.tick();
            assertTrue(rig.placed(TABLE) <= 1, "tick " + rig.now);
        }
        assertEquals("done", rig.stop());
    }

    @Test
    void aGroupAndItsMemberAreBothFilled() {
        for (int x = 3; x < 9; x++) rig.put(x, 64, 0, LOG);
        rig.start(Map.of("want", Map.of(LOG, 2, "#minecraft:logs", 2)));
        assertEquals("done", rig.run(800).stop(), rig.missing() + " " + bot.count(LOG));
        // The six logs are one vein; the body that began it mines it out.
        assertEquals(6, bot.count(LOG));
    }

    @Test
    void aBodyJoinsAndLeavesMidJob() {
        for (int x = 3; x < 13; x++) for (int z = -4; z < 4; z++) rig.put(x, 64, z, "minecraft:sand");
        rig.start(Map.of("want", Map.of("minecraft:sand", 64), "starter_tools", false)).run(60);
        var second = rig.body("second", 0, 2);
        rig.hub.join("g", second);
        rig.run(60);
        rig.hub.leave("g", "second");
        rig.bodies.remove("second");
        assertEquals("done", rig.run(6000).stop());
        assertEquals(64, bot.count("minecraft:sand"));
    }

    @Test
    void noChestToBeHadEndsDeclared() {
        bot.give("minecraft:sand", 2);
        rig.start(Map.of("want", Map.of("minecraft:sand", 2), "deliver", Map.of(), "explore_cap", 8));
        assertEquals("missing", rig.run(3000).stop());
        assertEquals(java.util.List.of(Map.of("item", "minecraft:sand", "reason", "no_delivery_chest")), rig.missing());
    }

    @Test
    void aTableFarFromTheSharedOneIsPlacedAndTakenBack() {
        var far = rig.body("second", 15, 15);
        for (var body : new ActingBody[] {bot, far}) body.give(TABLE, 1).give("minecraft:oak_planks", 8 * 32);
        rig.start(Map.of("want", Map.of(CHEST, 64)));
        assertEquals("done", rig.run(2000).stop());
        assertTrue(far.asked("place " + TABLE) == 1 && bot.asked("place " + TABLE) == 1, far.log.toString());
        assertEquals(1, rig.placed(TABLE));
        assertEquals(1, bot.count(TABLE) + far.count(TABLE));
    }

    @Test
    void whenOneHoldsTheWholeWantTheOtherStopsOnItsWay() {
        for (int x = 12; x < 16; x++) rig.put(x, 64, 12, LOG);
        var second = rig.body("second", 0, 2);
        second.planTicks = 2000;
        rig.start(Map.of("want", Map.of(LOG, 64), "starter_tools", false));
        rig.until(() -> second.asked("goTo") > 0);
        bot.give(LOG, 64);
        rig.run(40);
        assertFalse(rig.running(), "still running: " + rig.state());
        assertEquals("done", rig.stop());
        assertEquals(0, second.asked("break"), second.log.toString());
    }

    @Test
    void whenOneHoldsTheWholeWantTheOtherStopsExploring() {
        var second = rig.body("second", 0, 2);
        second.planTicks = 2000;
        rig.start(Map.of("want", Map.of(LOG, 64), "starter_tools", false, "explore_cap", 16));
        rig.until(() -> second.asked("goTo") > 0);
        bot.give(LOG, 64);
        rig.run(40);
        assertFalse(rig.running(), "still running: " + rig.state());
        assertEquals("done", rig.stop());
        assertEquals(1, second.asked("goTo"), second.log.toString());
        assertTrue(rig.hub.claims().keysOf("second", rig.now).isEmpty());
    }

    @Test
    void aCookingBatchIsStillCollectedWhenTheTeamHoldsTheWant() {
        bot.give(FURNACE, 1).give(RAW, 2).give(COAL, 2);
        rig.start(Map.of("want", Map.of(IRON, 2)));
        rig.until(() -> bot.asked("furnace LOAD") > 0);
        var second = rig.body("second", 5, 5);
        rig.hub.join("g", second);
        second.give(IRON, 2);
        rig.run(5);
        assertTrue(rig.running(), "ended before the batch was taken out");
        assertEquals("done", rig.run(1500).stop());
        assertEquals(2, bot.count(IRON), bot.log.toString());
        assertTrue(rig.furnaces.values().stream().allMatch(f -> f.outputs == 0 && f.inputs == 0));
    }

    @Test
    void aTreeBeingFelledComesDownWhole() {
        var logs = new java.util.LinkedHashSet<Cell>();
        for (int y = 64; y < 70; y++) {
            rig.put(4, y, 0, LOG);
            logs.add(new Cell(4, y, 0));
        }
        rig.put(4, 70, 0, "minecraft:oak_leaves");
        var second = rig.body("second", -10, 10);
        rig.start(Map.of("want", Map.of(LOG, 64), "starter_tools", false, "explore_cap", 0));
        rig.until(() -> bot.asked("break") > 0);
        second.give(LOG, 64);
        assertEquals("done", rig.run(2000).stop());
        logs.removeIf(c -> com.vulpine.mcb.core.world.BlockState.isAir(rig.world.state(c)));
        assertEquals(java.util.Set.of(), logs, bot.log.toString());
        assertEquals(6, bot.count(LOG));
    }

    @Test
    void aTreeBeingFelledComesDownWholeWithFinishingOff() {
        var logs = new java.util.LinkedHashSet<Cell>();
        for (int y = 64; y < 70; y++) {
            rig.put(4, y, 0, LOG);
            logs.add(new Cell(4, y, 0));
        }
        rig.put(4, 70, 0, "minecraft:oak_leaves");
        var second = rig.body("second", -10, 10);
        rig.start(Map.of("want", Map.of(LOG, 64), "starter_tools", false, "finish_deposits", false, "explore_cap", 0));
        rig.until(() -> bot.asked("break") > 0);
        second.give(LOG, 64);
        assertEquals("done", rig.run(2000).stop());
        logs.removeIf(c -> com.vulpine.mcb.core.world.BlockState.isAir(rig.world.state(c)));
        assertEquals(java.util.Set.of(), logs, bot.log.toString());
        assertEquals(6, bot.count(LOG));
    }

    @Test
    void aSpotThatCannotBeReachedIsNotTheOnlyOne() {
        bot.give(TABLE, 1).give("minecraft:oak_planks", 8);
        Cell feet = new Cell(0, 64, 0);
        Cell spot = com.vulpine.mcb.core.supply.StationSpots.reach(() -> com.vulpine.mcb.core.reach.ReachFixtures.world(rig.world))
            .near(feet, feet, java.util.Set.of()).orElseThrow();
        bot.unreachable.add(spot);
        rig.start(Map.of("want", Map.of(CHEST, 1)));
        assertEquals("done", rig.run(800).stop());
    }
}
