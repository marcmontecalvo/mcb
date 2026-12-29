package com.vulpine.mcb.core.gather;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * The chests by the base are one store: they fill one after the other, what the crew knows to be full is not walked to,
 * and when none has room a new one goes beside them.
 */
class BaseChestsTest {
    private static final Cell FIRST = new Cell(-3, 64, 0), SECOND = new Cell(-5, 64, 0);
    private static final String JUNK = "minecraft:stone_axe", PLANKS = "minecraft:oak_planks";

    private final GatherRig rig = new GatherRig();
    private final CrewStock stock = new CrewStock(rig.world);
    private final ActingBody bot = rig.body("bot", 0, 0);

    BaseChestsTest() {
        rig.stocks = (job, context) -> stock;
    }

    private void chest(Cell cell, Map<String, Integer> holds) {
        rig.chest(cell.x(), cell.y(), cell.z(), holds);
    }

    /** What the crew saw in it, as it was {@code tick}s into the game. */
    private void seen(Cell cell, long tick) {
        stock.observe(cell, rig.chests.get(cell), tick, "earlier");
    }

    private void deliver(Map<String, Integer> want, Map<String, Object> how) {
        var payload = new TreeMap<String, Object>(Map.of("want", want, "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0, "home", List.of(0, 64, 0)));
        payload.put("deliver", how);
        rig.start(payload);
    }

    private long opened(Cell cell) {
        return bot.log.stream().filter(l -> l.startsWith("container") && l.contains(cell.text())).count();
    }

    private int stored(String item) {
        return rig.chests.values().stream().mapToInt(c -> c.getOrDefault(item, 0)).sum();
    }

    private void done(int ticks) {
        assertEquals("done", rig.run(ticks).stop(), rig.missing() + " " + bot.log);
    }

    @Test
    void aChestTheCrewKnowsToBeFullIsNotWalkedTo() {
        chest(FIRST, Map.of(JUNK, 27));
        chest(SECOND, Map.of());
        seen(FIRST, 0);
        bot.give(COBBLE, 32);
        deliver(Map.of(COBBLE, 32), Map.of());
        done(600);
        assertEquals(0, opened(FIRST), bot.log.toString());
        assertEquals(32, rig.chests.get(SECOND).get(COBBLE));
    }

    @Test
    void aChestWithRoomInAStackOfTheSameIsNotFull() {
        chest(FIRST, Map.of(JUNK, 26, COBBLE, 32));
        chest(SECOND, Map.of());
        seen(FIRST, 0);
        bot.give(COBBLE, 32);
        deliver(Map.of(COBBLE, 32), Map.of());
        done(600);
        assertEquals(64, rig.chests.get(FIRST).get(COBBLE));
        assertEquals(0, opened(SECOND), bot.log.toString());
    }

    @Test
    void aChestTurningOutFullIsLookedIntoOnce() {
        chest(FIRST, Map.of(JUNK, 27));
        chest(SECOND, Map.of());
        bot.give(COBBLE, 32);
        deliver(Map.of(COBBLE, 32), Map.of());
        done(600);
        assertEquals(1, opened(FIRST), bot.log.toString());
        assertEquals(32, rig.chests.get(SECOND).get(COBBLE));
    }

    @Test
    void whatDoesNotFitGoesIntoTheNext() {
        chest(FIRST, Map.of(JUNK, 26));
        chest(SECOND, Map.of());
        bot.give(COBBLE, 100);
        deliver(Map.of(COBBLE, 100), Map.of());
        done(800);
        assertEquals(64, rig.chests.get(FIRST).get(COBBLE));
        assertEquals(36, rig.chests.get(SECOND).get(COBBLE));
        assertTrue(bot.log.stream().noneMatch(l -> l.startsWith("container WITHDRAW")), "nothing is taken back out: " + bot.log);
    }

    @Test
    void theOneTheOrderNamesGoesFirstAndTheOthersAfterIt() {
        chest(FIRST, Map.of());
        chest(SECOND, Map.of(JUNK, 26));
        bot.give(COBBLE, 100);
        deliver(Map.of(COBBLE, 100), Map.of("container", List.of(SECOND.x(), SECOND.y(), SECOND.z())));
        done(800);
        assertEquals(64, rig.chests.get(SECOND).get(COBBLE));
        assertEquals(36, rig.chests.get(FIRST).get(COBBLE));
    }

    @Test
    void whenAllAreFullANewOneIsMadeAndStandsInTheirRow() {
        rig.put(-3, 64, 0, "minecraft:chest[facing=north,type=single]");
        rig.chests.put(FIRST, new TreeMap<>(Map.of(JUNK, 27)));
        seen(FIRST, 0);
        bot.give(COBBLE, 32).give(PLANKS, 8).give(TABLE, 1);
        deliver(Map.of(COBBLE, 32), Map.of());
        done(1500);
        assertEquals(0, opened(FIRST), bot.log.toString());
        var made = rig.chests.keySet().stream().filter(c -> !c.equals(FIRST)).toList();
        assertEquals(1, made.size(), made.toString());
        assertEquals(1, Math.abs(made.getFirst().x() - FIRST.x()), "beside it: " + made);
        assertEquals(FIRST.z(), made.getFirst().z(), "its front stays free: " + made);
        assertEquals(32, rig.chests.get(made.getFirst()).get(COBBLE));
    }

    @Test
    void theFirstChestStandsByTheBaseNotWhereTheBodyIs() {
        rig.bodies.clear();
        var far = rig.body("far", 14, 14);
        far.give(COBBLE, 32).give(CHEST, 1);
        deliver(Map.of(COBBLE, 32), Map.of("base", List.of(-12, 64, -12)));
        assertEquals("done", rig.run(1500).stop(), rig.missing() + " " + far.log);
        Cell made = rig.chests.keySet().iterator().next();
        assertTrue(made.distanceSquared(new Cell(-12, 64, -12)) <= 9, made.text());
        assertEquals(32, stored(COBBLE));
    }

    /** Too far off to be loaded: the crew's memory says which chest has room. */
    @Test
    void aBaseOutOfSightIsKnownFromMemory() {
        chest(FIRST, Map.of(JUNK, 27));
        chest(SECOND, Map.of());
        seen(FIRST, 0);
        seen(SECOND, 0);
        for (Cell c : List.of(FIRST, SECOND, new Cell(0, 64, 0))) rig.world.unload(c);
        bot.give(COBBLE, 32);
        deliver(Map.of(COBBLE, 32), Map.of("base", List.of(0, 64, 0)));
        rig.until(() -> walks() == 1);
        assertTrue(bot.log.contains("goTo " + SECOND.text()), bot.log.toString());
    }

    /** Nobody makes a chest because he cannot see from here whether there is one at home. */
    @Test
    void aBaseOutOfSightNobodyKnowsOfIsGoneToFirst() {
        rig.bodies.clear();
        var far = rig.body("far", 90, 0);
        far.give(COBBLE, 32).give(CHEST, 1);
        var middle = new Cell(0, 64, 0);
        rig.world.unload(middle);
        deliver(Map.of(COBBLE, 32), Map.of("base", List.of(0, 64, 0)));
        rig.until(() -> far.pose().x() < 20);
        rig.world.set(middle, "minecraft:air");
        chest(FIRST, Map.of());
        assertEquals("done", rig.run(1500).stop(), far.log.toString());
        assertEquals("goTo " + middle.text(), far.log.getFirst());
        assertEquals(32, rig.chests.get(FIRST).get(COBBLE));
        assertEquals(1, far.count(CHEST));
    }

    private long walks() { return bot.log.stream().filter(l -> l.startsWith("goTo")).count(); }

    /** Somebody may have emptied it since: a look costs less than a new chest. */
    @Test
    void aFullChestSeenLongAgoIsLookedIntoBeforeANewOneIsMade() {
        chest(FIRST, Map.of(JUNK, 27));
        seen(FIRST, 0);
        rig.chests.put(FIRST, new TreeMap<>());
        rig.now = 5000;
        bot.give(COBBLE, 32).give(CHEST, 1);
        deliver(Map.of(COBBLE, 32), Map.of());
        done(600);
        assertEquals(32, rig.chests.get(FIRST).get(COBBLE));
        assertEquals(1, rig.chests.size());
    }

    /** The order is to bring it in: what lies in the base already is not carried from one of its chests to the next. */
    @Test
    void whatIsInTheBaseAlreadyIsNotTheHaul() {
        chest(FIRST, Map.of());
        chest(SECOND, Map.of(LOG, 32));
        seen(SECOND, 0);
        for (int z = -2; z <= 1; z++) rig.put(5, 64, z, LOG);
        deliver(Map.of(LOG, 4), Map.of());
        done(3000);
        assertTrue(bot.log.stream().noneMatch(l -> l.startsWith("container WITHDRAW")), bot.log.toString());
        assertEquals(36, stored(LOG));
    }

    @Test
    void bothHalvesOfADoubleChestAreOneStore() {
        rig.put(-3, 64, 0, "minecraft:chest[facing=north,type=right]").put(-4, 64, 0, "minecraft:chest[facing=north,type=left]");
        rig.chests.put(FIRST, new TreeMap<>());
        rig.chests.put(new Cell(-4, 64, 0), new TreeMap<>());
        stock.observe(FIRST, Map.of(JUNK, 54), 0, "earlier");
        chest(new Cell(-7, 64, 0), Map.of());
        bot.give(COBBLE, 32);
        deliver(Map.of(COBBLE, 32), Map.of());
        done(600);
        assertEquals(32, rig.chests.get(new Cell(-7, 64, 0)).get(COBBLE), bot.log.toString());
        assertEquals(0, opened(FIRST) + opened(new Cell(-4, 64, 0)), bot.log.toString());
    }
}
