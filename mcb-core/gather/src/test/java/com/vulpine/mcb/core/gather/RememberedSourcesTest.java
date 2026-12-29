package com.vulpine.mcb.core.gather;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan.Found;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A body that sees none of what it is after goes where its crew has seen some, before it goes exploring. */
class RememberedSourcesTest {
    private static final Cell FAR = new Cell(60, 64, 0);
    /** Where one stands to look at it. */
    private static final Cell THERE = new Cell(61, 64, 0);

    private final GatherRig rig = new GatherRig();
    private final CrewStock stock = new CrewStock(rig.world);
    private final ActingBody bot = rig.body("bot", 0, 0);

    RememberedSourcesTest() {
        rig.stocks = (job, context) -> stock;
    }

    private void seen(String block, Cell... cells) {
        // Far off nothing is loaded until somebody is there.
        for (Cell cell : cells) if (rig.world.state(cell).equals("minecraft:air")) rig.world.unload(cell);
        stock.sightings().note(Arrays.stream(cells).map(c -> new Found(c, block)).toList(), 0);
    }

    /** Nobody else is about, so there is nothing to wait for: it looks from elsewhere, and takes the log from there. */
    @Test
    void aBodyOnTopOfTheOnlyLogDoesNotWaitForIt() {
        rig.bodies.clear();
        var up = rig.body("up", 60, 0);
        rig.put(60, 63, 0, LOG);
        rig.start(Map.of("want", Map.of(LOG, 1), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0)).run(3000);
        assertEquals("done", rig.stop(), up.log + " " + rig.state());
    }

    private GatherRig gather(int logs, int cap) {
        return rig.start(Map.of("want", Map.of(LOG, logs), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0, "explore_cap", cap));
    }

    private static List<String> walks(ActingBody body) {
        return body.log.stream().filter(l -> l.startsWith("goTo")).toList();
    }

    @Test
    void itGoesStraightToWhereSomeWasSeen() {
        rig.put(60, 64, 0, LOG);
        seen(LOG, FAR);
        assertEquals("done", gather(1, 64).run(3000).stop(), bot.log.toString());
        assertEquals("goTo " + THERE.text(), walks(bot).getFirst());
        assertEquals(1, bot.count(LOG));
    }

    @Test
    void whatIsInViewIsTakenFirst() {
        rig.put(60, 64, 0, LOG).put(6, 64, 0, LOG);
        seen(LOG, FAR);
        assertEquals("done", gather(1, 64).run(3000).stop());
        assertTrue(walks(bot).stream().noneMatch(("goTo " + THERE.text())::equals), bot.log.toString());
    }

    @Test
    void whatALookShowsIsRememberedForTheCrew() {
        rig.put(6, 64, 0, LOG).put(30, 64, 0, LOG);
        assertEquals("done", gather(1, 64).run(3000).stop());
        assertEquals(new Cell(30, 64, 0), stock.sightings().nearest(java.util.Set.of(LOG), new Cell(0, 64, 0), c -> true).orElseThrow().cell());
    }

    @Test
    void stoneIsEverywhereAndNotWorthRemembering() {
        bot.give(PICKAXE, 1);
        rig.put(6, 64, 0, STONE).put(8, 64, 0, STONE);
        rig.start(Map.of("want", Map.of(COBBLE, 1), "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0)).run(3000);
        assertEquals("done", rig.stop());
        assertTrue(stock.sightings().all().isEmpty(), stock.sightings().all().toString());
    }

    /** Somebody felled it, out of sight: the body goes there once, and then explores as ever. */
    @Test
    void aPlaceWithNothingLeftIsGoneToOnce() {
        seen(LOG, FAR);
        rig.put(0, 64, -44, LOG);
        assertEquals("done", gather(1, 64).run(12_000).stop(), bot.log.toString());
        assertEquals(1, walks(bot).stream().filter(("goTo " + THERE.text())::equals).count(), bot.log.toString());
    }

    @Test
    void aPlaceThatCannotBeReachedIsTriedOnce() {
        seen(LOG, FAR);
        bot.unreachable.add(THERE);
        rig.put(0, 64, -44, LOG);
        assertEquals("done", gather(1, 64).run(12_000).stop(), bot.log.toString());
        assertEquals(1, walks(bot).stream().filter(("goTo " + THERE.text())::equals).count(), bot.log.toString());
    }

    @Test
    void aWalkThereHeldUpIsAskedAgain() {
        rig.put(60, 64, 0, LOG);
        seen(LOG, FAR);
        bot.hindered.put(THERE, "body_in_way");
        assertEquals("done", gather(1, 64).run(3000).stop(), bot.log.toString());
        assertEquals("goTo " + THERE.text(), walks(bot).get(0));
        assertEquals("goTo " + THERE.text(), walks(bot).get(1));
    }

    /** An order to stay about home is no order to walk off to the next hill. */
    @Test
    void aJobKeptNearHomeDoesNotGoFarForWhatItRemembers() {
        rig.put(60, 64, 0, LOG);
        seen(LOG, FAR);
        gather(1, 0).run(3000);
        assertEquals("missing", rig.stop());
        assertTrue(walks(bot).isEmpty(), bot.log.toString());
        var other = new RememberedSourcesTest();
        other.rig.put(60, 64, 0, LOG);
        other.seen(LOG, FAR);
        other.gather(1, 8).run(3000);
        assertEquals("missing", other.rig.stop());
        assertTrue(walks(other.bot).stream().noneMatch(("goTo " + THERE.text())::equals), other.bot.log.toString());
    }

    @Test
    void twoBodiesDoNotGoToTheSamePlace() {
        var mate = rig.body("mate", 0, 3);
        rig.put(60, 64, 0, LOG).put(-60, 64, 0, LOG);
        seen(LOG, FAR, new Cell(-60, 64, 0));
        assertEquals("done", gather(2, 64).run(3000).stop(), bot.log + " / " + mate.log);
        assertNotEquals(walks(bot).getFirst(), walks(mate).getFirst());
        assertEquals(1, bot.count(LOG));
        assertEquals(1, mate.count(LOG));
    }

    /** Coal nobody asked for, passed on the way: the next one who needs coal knows of it. */
    @Test
    void oreComeByOnTheWayIsRemembered() {
        rig.put(6, 64, 0, LOG).put(3, 65, 2, "minecraft:coal_ore");
        assertEquals("done", gather(1, 64).run(3000).stop());
        assertEquals("minecraft:coal_ore", stock.sightings().all().stream().map(s -> s.block()).filter(b -> !b.equals(LOG)).findFirst().orElse(null));
    }
}
