package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** What another owner holds is never a stall and never a lost source: do other work, use another, or wait declared. */
class ClaimedWorkTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);

    @Test
    void waitsForALiveOwnersBlock() {
        rig.put(3, 64, 0, LOG).hold(ClaimKey.cell(new Cell(3, 64, 0)), 900).start(Map.of("want", Map.of(LOG, 1))).run(800);
        assertEquals("candidate_claimed", rig.metrics("bot").get("state"));
        assertEquals(0, rig.metrics("bot").get("stalls"));
        assertEquals("done", rig.run(400).stop());
    }

    /** A grown oak at x, z: its logs. */
    private Set<Cell> tree(int x, int z, int height) {
        rig.put(x, 64 + height, z, "minecraft:oak_leaves").put(x, 63 + height, z + 1, "minecraft:oak_leaves");
        var logs = new LinkedHashSet<Cell>();
        for (int y = 64; y < 64 + height; y++) {
            rig.put(x, y, z, LOG);
            logs.add(new Cell(x, y, z));
        }
        return logs;
    }

    /** Another body fells the tree: it holds the tree and each of its logs, as a feller does. */
    private GatherRig felling(Set<Cell> logs, long ticks) {
        rig.hold(ClaimKey.tree(logs.iterator().next()), ticks);
        logs.forEach(c -> rig.hold(ClaimKey.cell(c), ticks));
        return rig;
    }

    /** The tree being felled covers the want: there is nothing to look for, so the body waits for it. */
    @Test
    void waitsWhileAnotherFellsATreeThatCoversTheWant() {
        felling(tree(3, 0, 4), 900).start(Map.of("want", Map.of(LOG, 1), "explore_cap", 8)).run(300);
        assertEquals("candidate_claimed", rig.metrics("bot").get("state"));
        assertFalse(rig.failed("bot").containsKey("no_source_in_view"), rig.failed("bot").toString());
        assertTrue(bot.log.stream().noneMatch(l -> l.startsWith("goTo ")), bot.log.toString());
    }

    @Test
    void exploresWhileAnotherFellsTheOnlyTree() {
        felling(tree(3, 0, 4), 900).start(Map.of("want", Map.of(LOG, 8), "explore_cap", 8));
        for (int i = 0; i < 300 && rig.running(); i++) {
            rig.tick();
            assertNotEquals("candidate_claimed", rig.metrics("bot").get("state"), "tick " + rig.now);
        }
        assertTrue(rig.failed("bot").containsKey("no_source_in_view"), rig.failed("bot").toString());
        assertTrue(bot.log.stream().anyMatch(l -> l.startsWith("goTo ")), "it went to look elsewhere: " + bot.log);
        assertTrue(bot.log.stream().noneMatch(l -> l.startsWith("break")), bot.log.toString());
    }

    @Test
    void takesALogOfATreeItsFellerLetGo() {
        var logs = tree(3, 0, 4);
        felling(logs, 150).start(Map.of("want", Map.of(LOG, 1), "explore_cap", 16)).run(100);
        // The feller took the lower half and left.
        rig.world.set(new Cell(3, 64, 0), "minecraft:air");
        rig.world.set(new Cell(3, 65, 0), "minecraft:air");
        assertTrue(bot.log.stream().noneMatch(l -> l.startsWith("break")), bot.log.toString());
        assertEquals("done", rig.run(3000).stop());
        assertTrue(bot.count(LOG) >= 1);
        assertTrue(bot.log.stream().anyMatch(l -> l.equals("break " + new Cell(3, 66, 0).text())
            || l.equals("break " + new Cell(3, 67, 0).text())), bot.log.toString());
    }

    @Test
    void doesOtherWorkWhileABlockIsClaimed() {
        bot.give(PICKAXE, 1);
        rig.put(3, 64, 0, LOG).put(-3, 64, 0, STONE).hold(ClaimKey.cell(new Cell(3, 64, 0)), 900)
            .start(Map.of("want", Map.of(LOG, 1, COBBLE, 1))).run(200);
        assertEquals(1, bot.count(COBBLE));
        assertEquals("done", rig.run(1200).stop());
    }

    @Test
    void waitsForTheOnlyAnimal() {
        rig.cow("cow", 4, 0).hold(ClaimKey.zone("mob:cow"), 900).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(1400).stop());
        assertEquals(1, rig.metrics("bot").get("killed"));
    }

    @Test
    void takesAnAnimalNobodyClaimed() {
        rig.cow("a", 4, 0).cow("b", 6, 0).hold(ClaimKey.zone("mob:a"), 900).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(300).stop());
        assertEquals(0, bot.asked("fight a"));
    }

    @Test
    void waitsForAnotherJobsFurnaceClaim() {
        bot.give(FURNACE, 1).give(RAW, 1).give(COAL, 1);
        rig.start(Map.of("want", Map.of(IRON, 1)));
        rig.until(() -> !(bot.asked("place") == 0));
        // Claimed while it is being placed: the job must not load it.
        Cell furnace = Cell.parse(bot.log.getLast().substring(("place " + FURNACE + " ").length()));
        rig.hold(ClaimKey.zone("furnace:" + furnace.text()), 900).run(700);
        assertEquals(0, bot.asked("furnace LOAD"));
        assertEquals("furnace_claimed", rig.metrics("bot").get("state"));
        assertEquals("done", rig.run(900).stop());
    }

    @Test
    void waitsForTheBodyThatPlacesTheTable() {
        bot.give(TABLE, 1).give("minecraft:oak_planks", 8).give("minecraft:stick", 2);
        rig.hold(ClaimKey.zone("gather-station:g:" + TABLE), 900)
            .start(Map.of("want", Map.of("minecraft:wooden_axe", 1)));
        assertEquals("done", rig.run(1200).stop());
    }

    @Test
    void transformPicksAnotherSpotThanAClaimedOne() {
        bot.give("minecraft:stone_axe", 1).give(LOG, 1);
        Cell feet = new Cell(0, 64, 0);
        Cell spot = StationSpots.reach(() -> ReachFixtures.world(rig.world)).near(feet, feet, Set.of()).orElseThrow();
        rig.hold(ClaimKey.cell(spot), 2000).start(Map.of("want", Map.of("minecraft:stripped_oak_log", 1)));
        assertEquals("done", rig.run(200).stop());
        assertEquals(0, bot.asked("place " + LOG + " " + spot.text()));
    }

    @Test
    void waitsForAClaimedDeliveryChest() {
        bot.give(LOG, 1);
        rig.chest(3, 64, 0, Map.of()).hold(ClaimKey.container(new Cell(3, 64, 0)), 900)
            .start(Map.of("want", Map.of(LOG, 1), "deliver", Map.of()));
        assertEquals("done", rig.run(1300).stop());
    }

    @Test
    void twoBodiesShareOneTree() {
        for (int y = 64; y < 112; y++) rig.put(4, y, 0, LOG);
        for (int y = 64; y < 82; y++) rig.put(4, y, 3, LOG);
        bot.breakTicks = 60;
        rig.body("second", 1, 3);
        rig.start(Map.of("want", Map.of(LOG, 64)));
        assertEquals("done", rig.run(8000).stop());
        assertEquals(0, rig.metrics("second").get("stalls"));
        // Design 4.5: blocks stop at the count, a break under way completes, so each other body may bring one over.
        int logs = rig.have().get(LOG);
        assertTrue(logs >= 64 && logs <= 65, "logs " + logs);
    }

    @Test
    void claimOutlivesALongBreak() {
        bot.breakTicks = 400;
        Cell log = new Cell(2, 64, 0);
        rig.put(2, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1)));
        rig.until(() -> !(bot.asked("break") == 0));
        for (int i = 0; i < 390; i++) {
            rig.tick();
            assertEquals("bot", rig.hub.claims().owner(ClaimKey.cell(log), rig.now).orElse(null), "tick " + rig.now);
        }
        assertEquals("done", rig.run(60).stop());
        assertEquals(1, bot.asked("break"));
    }

    @Test
    void aLapsedClaimNobodyTookIsTakenAgain() {
        bot.planTicks = 150;
        rig.put(4, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1), "explore_cap", 0));
        assertEquals("done", rig.run(400).stop());
        assertEquals(Map.of(), rig.failed("bot"));
    }
}
