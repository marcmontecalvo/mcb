package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A walk that another body, another job's cells or the clock cut short says nothing about where it was going:
 * the table and the table's spot stay what they were and the walk is asked again, as for a busy body. A walk
 * that made no progress ("stuck") still blames its goal.
 */
class HinderedWalksTest {
    private static final String LANTERN = "minecraft:lantern";
    private static final String NUGGET = "minecraft:iron_nugget";
    private static final String TORCH = "minecraft:torch";
    private static final String TABLE = ItemIds.CRAFTING_TABLE;
    private static final Cell SPOT = new Cell(12, 64, 4);
    private static final Cell STANDING = new Cell(5, 64, 5);

    private Rig rig;
    private Scripted bot;
    private Ticker clock;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        bot = rig.scripted("a");
        clock = bot.ticker();
    }

    /** The crafting alone: a fetch would start another one after a failure, and hide what this one did. */
    private Crafting crafting() {
        rig.world.set(STANDING, TABLE);
        rig.ledger.noteStation(Station.CRAFTING_TABLE, STANDING);
        bot.give(NUGGET, 16).give(TORCH, 2);
        Crafting c = Crafting.start(rig.ledger, bot.body, map(LANTERN, 2), Set.of(LANTERN), Set.of(), 0);
        assertTrue(c != null, "a plan");
        return c;
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aHinderedWalkToTheTableIsAskedAgainNotFailed(String reason) {
        bot.hindered.put(STANDING, reason);

        assertEquals(Status.DONE, clock.run(crafting()));

        assertEquals(2, bot.count(LANTERN));
        assertEquals(1, bot.calls("craft").size());
        assertEquals(2, bot.calls("goTo").size(), "the table (hindered), the table again");
    }

    @Test
    void aWalkToTheTableThatMadeNoProgressStillFailsTheCraft() {
        bot.hindered.put(STANDING, "stuck");
        Crafting c = crafting();

        assertEquals(Status.FAILED, clock.run(c));

        assertEquals("stuck", c.reason());
        assertTrue(bot.calls("craft").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aHinderedWalkToTheSpotKeepsTheSpot(String reason) {
        rig.spotsAt(SPOT);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, TABLE, 1);
        bot.hindered.put(SPOT, reason);
        Fetch f = rig.ledger.fetch(bot.body, map(LANTERN, 1));

        assertEquals(Status.DONE, clock.run(f), () -> bot.body.calls().stream()
            .map(c -> c.op() + c.args() + c.handle().status()).toList().toString());

        assertEquals(1, bot.calls("placeBlock").size());
        assertEquals(SPOT, bot.calls("placeBlock").getFirst().args().getFirst());
        assertEquals(java.util.Optional.of(SPOT), rig.ledger.station(Station.CRAFTING_TABLE));
        assertTrue(rig.claims.owner(ClaimKey.station(SPOT), clock.tick()).isEmpty());
        assertTrue(rig.asked.stream().allMatch(taken -> taken.isEmpty()), "the spot was never given up: " + rig.asked);
    }

    @Test
    void aWalkToTheSpotThatMadeNoProgressGivesTheSpotUp() {
        rig.spotsAt(SPOT);
        rig.known(NEAR, NUGGET, 8, TORCH, 1, TABLE, 1);
        bot.hindered.put(SPOT, "stuck");
        Fetch f = rig.ledger.fetch(bot.body, map(LANTERN, 1));

        clock.run(f);

        assertTrue(bot.calls("placeBlock").isEmpty());
        assertTrue(rig.asked.stream().anyMatch(taken -> taken.contains(SPOT)));
    }
}
