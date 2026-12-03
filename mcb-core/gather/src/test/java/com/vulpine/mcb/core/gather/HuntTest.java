package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Vitals;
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
