package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A gather job takes from its crew's chests before it gathers, and learns them from any body of the crew.
 * Most chests here stand further from home than the job looks for a chest of its own (one it would put things into),
 * which a job that delivers never takes from.
 */
class GatherCrewTest {
    private static final String PLANKS = "minecraft:oak_planks";
    private static final Cell STORE = new Cell(-30, 64, 0), NEAR = new Cell(-3, 64, 0);

    private final GatherRig rig = new GatherRig();
    private final CrewStock stock = new CrewStock(rig.world);
    private final ActingBody bot = rig.body("bot", 0, 0);

    GatherCrewTest() {
        rig.stocks = (job, context) -> stock;
        for (int z = -2; z <= 2; z++) rig.put(5, 64, z, LOG);
    }

    private static String at(String op, Cell cell) {
        return "container " + op + " " + cell.text();
    }

    private void store(Cell cell, int there, int remembered) {
        rig.chest(cell.x(), cell.y(), cell.z(), Map.of(PLANKS, there));
        stock.observe(cell, Map.of(PLANKS, remembered), 0, "earlier");
    }

    @Test
    void aKnownChestIsTakenFromBeforeAnythingIsGathered() {
        store(STORE, 16, 16);
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        assertEquals("done", rig.run(2000).stop(), String.valueOf(rig.missing()));
        assertEquals(8, bot.count(PLANKS));
        assertEquals(0, bot.asked("break"), bot.log.toString());
        assertEquals(8, rig.chests.get(STORE).get(PLANKS));
        assertEquals(Map.of(PLANKS, 8), stock.container(STORE).orElseThrow().contents());
    }

    @Test
    void theWantIsTakenAndNotWhatWouldHaveMadeIt() {
        rig.chest(STORE.x(), STORE.y(), STORE.z(), Map.of(PLANKS, 16, LOG, 16));
        stock.observe(STORE, Map.of(PLANKS, 16, LOG, 16), 0, "earlier");
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        assertEquals("done", rig.run(2000).stop(), String.valueOf(rig.missing()));
        assertEquals(8, bot.count(PLANKS));
        assertEquals(0, bot.count(LOG), bot.log.toString());
        assertEquals(Map.of(PLANKS, 8, LOG, 16), rig.chests.get(STORE));
    }

    @Test
    void whatMakesTheWantIsTakenWhenTheWantIsNotThere() {
        rig.chest(STORE.x(), STORE.y(), STORE.z(), Map.of(LOG, 16));
        stock.observe(STORE, Map.of(LOG, 16), 0, "earlier");
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        assertEquals("done", rig.run(2000).stop(), String.valueOf(rig.missing()));
        assertEquals(8, bot.count(PLANKS));
        assertEquals(0, bot.asked("break"), bot.log.toString());
        assertEquals(14, rig.chests.get(STORE).get(LOG));
    }

    @Test
    void whatEveryTierNeedsIsTakenFromOneChestInOneTrip() {
        rig.chest(STORE.x(), STORE.y(), STORE.z(), Map.of(PLANKS, 4, LOG, 16));
        stock.observe(STORE, Map.of(PLANKS, 4, LOG, 16), 0, "earlier");
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        assertEquals("done", rig.run(2000).stop(), String.valueOf(rig.missing()));
        assertTrue(bot.count(PLANKS) >= 8);
        assertEquals(0, bot.asked("break"), bot.log.toString());
        assertEquals(1, bot.asked(at("WITHDRAW", STORE)), bot.log.toString());
        assertEquals(15, rig.chests.get(STORE).get(LOG), "one log makes the four planks that are short");
    }

    @Test
    void whatOneJobSawAnotherTakesWithoutLooking() {
        var first = rig.body("first", STORE.x() + 2, 0);
        first.give(PLANKS, 16);
        rig.chest(STORE.x(), STORE.y(), STORE.z(), Map.of());
        rig.start("g1", Map.of("want", Map.of(PLANKS, 16), "starter_tools", false,
            "deliver", Map.of("container", List.of(STORE.x(), STORE.y(), STORE.z()))), List.of(first));
        assertEquals("done", rig.run("g1", 800).stop("g1"));
        assertEquals(16, stock.container(STORE).orElseThrow().contents().get(PLANKS));

        rig.start("g2", Map.of("want", Map.of(PLANKS, 8), "starter_tools", false), List.of(bot));
        assertEquals("done", rig.run("g2", 2000).stop("g2"));
        assertEquals(8, bot.count(PLANKS));
        assertEquals(0, bot.asked(at("PEEK", STORE)), bot.log.toString());
        assertEquals(1, bot.asked(at("WITHDRAW", STORE)), bot.log.toString());
        assertEquals(0, bot.asked("break"));
    }

    @Test
    void aChestFarFromHomeIsNotTheJobs() {
        store(new Cell(70, 64, 0), 16, 16);
        rig.start(Map.of("want", Map.of(PLANKS, 4), "starter_tools", false));
        assertEquals("done", rig.run(2000).stop(), String.valueOf(rig.missing()));
        assertEquals(0, bot.asked("container"), bot.log.toString());
        assertTrue(bot.asked("break") >= 1);
    }

    @Test
    void aChestEmptierThanRememberedIsReplannedAround() {
        store(STORE, 2, 16);
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertTrue(bot.count(PLANKS) >= 8);
        assertTrue(bot.asked("break") >= 1);
        assertTrue(bot.asked(at("WITHDRAW", STORE)) >= 1, bot.log.toString());
        assertTrue(stock.container(STORE).orElseThrow().contents().getOrDefault(PLANKS, 0) <= 2,
            stock.container(STORE) + " " + bot.log);
    }

    @Test
    void theDeliveryChestIsNeverASource() {
        store(NEAR, 16, 16);
        rig.start(Map.of("want", Map.of(PLANKS, 4), "starter_tools", false,
            "deliver", Map.of("container", List.of(NEAR.x(), NEAR.y(), NEAR.z()))));
        assertEquals("done", rig.run(2000).stop(), String.valueOf(rig.missing()));
        assertEquals(0, bot.asked(at("WITHDRAW", NEAR)), bot.log.toString());
        assertEquals(20, rig.chests.get(NEAR).get(PLANKS));
    }

    /** A build's gather errand delivers nothing: the build's own chest by the site is the first place to look. */
    @Test
    void aJobThatDeliversNothingTakesFromTheChestByHome() {
        store(NEAR, 16, 16);
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        assertEquals("done", rig.run(2000).stop(), String.valueOf(rig.missing()));
        assertEquals(8, bot.count(PLANKS));
        assertEquals(0, bot.asked("break"), bot.log.toString());
        assertEquals(1, bot.asked(at("WITHDRAW", NEAR)), bot.log.toString());
        assertEquals(8, rig.chests.get(NEAR).get(PLANKS));
    }

    @Test
    void coalInTheChestByHomeIsBurntBeforeTheLogsTheBodyCarries() {
        bot.give(FURNACE, 1).give(RAW, 8).give(LOG, 16);
        rig.chest(NEAR.x(), NEAR.y(), NEAR.z(), Map.of(COAL, 4));
        stock.observe(NEAR, Map.of(COAL, 4), 0, "earlier");
        rig.start(Map.of("want", Map.of(IRON, 8), "starter_tools", false));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertEquals(8, bot.count(IRON));
        assertEquals(1, bot.asked(at("WITHDRAW", NEAR)), bot.log.toString());
        assertEquals(List.of(COAL), rig.furnaces.values().stream().map(f -> f.fuel).toList(), bot.log.toString());
        assertEquals(16, bot.count(LOG), bot.log.toString());
    }

    /** A build's errand: the planks in the chest are still to be placed, so they are not the errand's fuel. */
    @Test
    void whatTheBuildReservesIsNotBurnt() {
        bot.give(FURNACE, 1).give(RAW, 8);
        for (int z = -2; z <= 2; z++) rig.put(6, 64, z, LOG); // five logs fuel only 7 of the 8 to smelt
        rig.chest(NEAR.x(), NEAR.y(), NEAR.z(), Map.of(PLANKS, 20));
        stock.observe(NEAR, Map.of(PLANKS, 20), 0, "earlier");
        rig.start(Map.of("want", Map.of(IRON, 8), "starter_tools", false, "reserve", Map.of(PLANKS, 20)));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertEquals(8, bot.count(IRON));
        assertEquals(0, bot.asked(at("WITHDRAW", NEAR)), bot.log.toString());
        assertEquals(20, rig.chests.get(NEAR).get(PLANKS));
    }

    @Test
    void onlyWhatTheBuildDoesNotReserveIsTakenFromTheChest() {
        rig.chest(NEAR.x(), NEAR.y(), NEAR.z(), Map.of(PLANKS, 24));
        stock.observe(NEAR, Map.of(PLANKS, 24), 0, "earlier");
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false, "reserve", Map.of(PLANKS, 20)));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertTrue(bot.count(PLANKS) >= 8);
        assertEquals(20, rig.chests.get(NEAR).get(PLANKS), bot.log.toString());
        assertTrue(bot.asked("break") >= 1, "the rest is gathered");
    }

    @Test
    void theReserveIsHeldOverAllTheCrewsChestsTogether() {
        rig.chest(NEAR.x(), NEAR.y(), NEAR.z(), Map.of(PLANKS, 12));
        rig.chest(STORE.x(), STORE.y(), STORE.z(), Map.of(PLANKS, 12));
        stock.observe(NEAR, Map.of(PLANKS, 12), 0, "earlier");
        stock.observe(STORE, Map.of(PLANKS, 12), 0, "earlier");
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false, "reserve", Map.of(PLANKS, 20)));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertTrue(bot.count(PLANKS) >= 8);
        assertEquals(20, rig.chests.get(NEAR).get(PLANKS) + rig.chests.get(STORE).get(PLANKS), bot.log.toString());
    }

    @Test
    void aReserveLargerThanTheStockLeavesItAll() {
        rig.chest(NEAR.x(), NEAR.y(), NEAR.z(), Map.of(PLANKS, 6));
        stock.observe(NEAR, Map.of(PLANKS, 6), 0, "earlier");
        rig.start(Map.of("want", Map.of(PLANKS, 4), "starter_tools", false, "reserve", Map.of(PLANKS, 20)));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertTrue(bot.count(PLANKS) >= 4);
        assertEquals(0, bot.asked(at("WITHDRAW", NEAR)), bot.log.toString());
    }

    @Test
    void aTeamThatDeliversNothingTakesFromTheChestByHomeToo() {
        var second = rig.body("second", 0, 2);
        store(NEAR, 16, 16);
        rig.start(Map.of("want", Map.of(PLANKS, 16), "starter_tools", false));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertEquals(16, bot.count(PLANKS) + second.count(PLANKS));
        assertEquals(0, bot.asked("break") + second.asked("break"), bot.log + " / " + second.log);
        assertEquals(0, rig.chests.get(NEAR).getOrDefault(PLANKS, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToAChestThatAnotherBodyOrTimeHinderedIsAskedAgainNotWrittenOff(String reason) {
        store(STORE, 16, 16);
        bot.hindered.put(STORE, reason);
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertEquals(8, bot.count(PLANKS));
        assertEquals(0, bot.asked("break"), bot.log.toString());
        assertEquals(1, bot.asked(at("WITHDRAW", STORE)), bot.log.toString());
    }

    @Test
    void aWalkToAChestThatMadeNoProgressStillWritesTheChestOff() {
        store(STORE, 16, 16);
        bot.hindered.put(STORE, "stuck");
        rig.start(Map.of("want", Map.of(PLANKS, 4), "starter_tools", false));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertEquals(0, bot.asked(at("WITHDRAW", STORE)), bot.log.toString());
        assertTrue(bot.asked("break") >= 1);
    }

    @Test
    void aChestOutOfReachIsLeftAndTheJobGathers() {
        store(STORE, 16, 16);
        bot.unreachable.add(STORE);
        rig.start(Map.of("want", Map.of(PLANKS, 4), "starter_tools", false));
        assertEquals("done", rig.run(2000).stop(), String.valueOf(rig.missing()));
        assertTrue(bot.count(PLANKS) >= 4);
        assertTrue(bot.asked("break") >= 1);
        assertTrue(bot.asked("goTo " + STORE.text()) <= 2, bot.log.toString());
    }
}
