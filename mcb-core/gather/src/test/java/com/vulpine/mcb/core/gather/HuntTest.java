package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.consume.Hunger;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

class HuntTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);

    @Test
    void anAnimalThatGotAwayIsNotAKill() {
        bot.escapes.add("a");
        rig.cow("a", 4, 0).cow("b", 6, 0).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(400).stop());
        assertEquals(1, rig.metrics("bot").get("killed"));
        assertEquals(1, bot.asked("fight b"));
    }

    @Test
    void dropsAreCollectedWhereTheAnimalDied() {
        bot.chase = 14;
        // The beef lands past the rig's floor, on ground of its own.
        rig.world.set(new Cell(20, 63, 0), STONE);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1), "explore_cap", 0));
        assertEquals("done", rig.run(400).stop());
        assertEquals(2, bot.count(BEEF));
    }

    /** A kill's meat lying when its hunter leaves is the job's: the next body to hunt near it brings it in too. */
    @Test
    void theMeatOfAKillLeftLyingByAHunterThatLeftIsCollectedByTheNextHunter() {
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 4), "explore_cap", 0));
        rig.until(() -> !rig.drops.isEmpty());
        rig.tick();
        rig.tick();
        assertEquals(1, rig.drops.size(), "the kill's meat lies where it fell");
        var other = rig.body("other", 0, 3);
        rig.cow("b", 2, 3);
        rig.hub.join("g", other);
        rig.hub.leave("g", "bot");
        assertEquals("done", rig.run(3000).stop(), other.log.toString());
        assertEquals(4, other.count(BEEF), other.log.toString());        assertEquals(List.of(), rig.drops);
    }

    @Test
    void animalsThatCannotBeCaughtEndMissing() {
        bot.escapes.add("a");
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1), "explore_cap", 8)).run(3000);
        assertEquals("missing", rig.stop(), rig.hub.events(0).stream().map(e -> e.type() + e.data()).toList().toString());
        assertEquals(0, rig.metrics("bot").get("killed"));
        assertEquals(List.of(Map.of("item", BEEF, "reason", "animals_not_caught")), rig.missing());
    }

    @Test
    void aWeakBodyHealsBeforeItHunts() {
        bot.vitals = new Vitals(4, 20, 20, 5);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1)));
        for (int i = 0; i < 400 && rig.running(); i++) {
            if (i % 40 == 39) bot.vitals = new Vitals(Math.min(20, bot.vitals.health() + 1), 20, 20, 5);
            if (bot.vitals.health() < 10) assertEquals(0, bot.asked("fight"));
            rig.tick();
        }
        assertEquals("done", rig.run(200).stop());
    }

    // ---- what it hunts with ----

    @Test
    void aBodyWithABowAndArrowsShootsFromAStandOff() {
        bot.give("minecraft:bow", 1).give("minecraft:arrow", 16);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(400).stop());
        var order = bot.fights.getFirst();
        assertEquals("minecraft:bow", order.weapon());
        assertEquals(FightOrder.Style.SNIPE, order.tactic().style());
        assertEquals(6, order.tactic().keepMin());
        assertEquals(12, order.tactic().keepMax());
        assertTrue(order.tactic().standsOff());
    }

    @Test
    void aBowWithNoArrowsIsNotHuntedWith() {
        bot.give("minecraft:bow", 1);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(400).stop());
        var order = bot.fights.getFirst();
        assertNotEquals("minecraft:bow", order.weapon());
        assertNotEquals(FightOrder.Style.SNIPE, order.tactic().style());
    }

    @Test
    void aBodyWithASwordRunsTheAnimalDownAndStrikesWithCrits() {
        bot.give("minecraft:iron_sword", 1);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(400).stop());
        var order = bot.fights.getFirst();
        assertEquals("minecraft:iron_sword", order.weapon());
        assertEquals(FightOrder.Style.HUNT, order.tactic().style());
        assertTrue(order.tactic().crit());
        assertFalse(order.tactic().standsOff());
    }

    @Test
    void aBodyWithNothingToHuntWithUsesItsHandsWithoutCrits() {
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(400).stop());
        var order = bot.fights.getFirst();
        assertNull(order.weapon());
        assertEquals(FightOrder.Style.HUNT, order.tactic().style());
        assertFalse(order.tactic().crit());
    }

    // ---- going to the animal ----

    @Test
    void anAnimalThatMovedOutOfRangeWhileItWasWalkedToIsWalkedToAgain() {
        // The meat lands on ground of its own, past the rig's floor.
        for (int x = 46; x <= 48; x++) rig.world.set(new Cell(x, 63, 0), STONE);
        rig.cow("a", 20, 0).start(Map.of("want", Map.of(BEEF, 1), "vision_radius", 64, "explore_cap", 0));
        for (int i = 0; i < 5; i++) rig.tick();
        // It wandered off while the body was on its way.
        rig.living.clear();
        rig.cow("a", 45, 0);
        assertEquals("done", rig.run(1000).stop(), bot.log.toString());
        assertEquals("goTo 20,64,0", bot.log.get(0));
        assertEquals("goTo 45,64,0", bot.log.get(1));
        assertEquals("fight a", bot.log.get(2));
        assertEquals(1, bot.fights.size());
        assertEquals(1, rig.metrics("bot").get("killed"));
    }

    @Test
    void anAnimalInRangeIsFoughtWithoutAWalk() {
        rig.cow("a", 10, 0).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(400).stop());
        assertEquals("fight a", bot.log.getFirst(), "a cow 10 away is fought from where the body stands");
    }

    // ---- the health floor ----

    @Test
    void aBodyJustAboveTheFloorHuntsAndBreaksOffAtTheFloor() {
        bot.vitals = new Vitals(Hunger.WEAK_HEALTH + 1, 20, 20, 5);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1)));
        assertEquals("done", rig.run(400).stop());
        assertEquals(Hunger.WEAK_HEALTH, bot.fights.getFirst().floor());
    }

    @Test
    void aBodyAtTheFloorDoesNotHuntAndSaysWhy() {
        bot.vitals = new Vitals(Hunger.WEAK_HEALTH, 20, 4, 0);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1), "explore_cap", 0)).run(3000);
        assertEquals(0, bot.fights.size());
        assertEquals("missing", rig.stop());
        assertEquals(List.of(Map.of("item", BEEF, "reason", "low_health")), rig.missing());
    }

    @Test
    void aWeakHungryBodyEatsFirst() {
        bot.vitals = new Vitals(4, 20, 17, 0);
        bot.give("minecraft:apple", 3);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1))).run(5);
        assertEquals("eat minecraft:apple", bot.log.getFirst());
    }

    @Test
    void aWeakBodyThatCannotHealStillDoesItsOtherWork() {
        bot.vitals = new Vitals(4, 20, 4, 0);
        rig.cow("a", 4, 0).put(3, 64, 3, LOG).start(Map.of("want", Map.of(BEEF, 1, LOG, 1), "explore_cap", 8)).run(3000);
        assertEquals(1, bot.count(LOG));
        assertEquals("missing", rig.stop(), rig.hub.events(0).stream().map(e -> e.type() + e.data()).toList().toString());
        assertEquals(List.of(Map.of("item", BEEF, "reason", "low_health")), rig.missing());
    }
}
