package com.vulpine.mcb.core.consume;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.item.ItemFacts;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** When a body eats, looks for food, or must rest. */
class HungerTest {
    private static final String BREAD = "minecraft:bread";
    private final ItemFacts items = ItemFacts.vanilla();

    private static ScriptedBody body(double health, int food, Map<String, Integer> held) {
        return new ScriptedBody("a").vitals(new Vitals(health, 20, food, 0)).inventory(new Inventory(held, 30));
    }

    @Test
    void aBodyEatsTheBestFoodItCarriesOnceHungryAndNotBeforeOrTwiceAtOnce() {
        Hunger h = new Hunger(body(20, 8, Map.of(BREAD, 2, "minecraft:apple", 1)), items);
        assertEquals(BREAD, h.held());
        assertEquals(BREAD, h.due(0));
        h.attempt(BREAD, 0);
        assertNull(h.due(1), "a meal just begun is not begun again");
        assertEquals(BREAD, h.due(Hunger.RETRY_TICKS), "but is tried again later");
        assertNull(new Hunger(body(20, 19, Map.of(BREAD, 2)), items).due(0));
    }

    @Test
    void aHurtBodyEatsUntilItIsFullEnoughToHeal() {
        assertEquals(BREAD, new Hunger(body(1.67, 15, Map.of(BREAD, 1)), items).due(0));
        assertNull(new Hunger(body(1.67, 18, Map.of(BREAD, 1)), items).due(0), "full enough to heal by itself");
        assertNull(new Hunger(body(20, 15, Map.of(BREAD, 1)), items).due(0), "not hurt and not hungry");
    }

    @Test
    void aStarvingBodyWithNoFoodNeedsSomeUntilItGivesUp() {
        Hunger h = new Hunger(body(20, 6, Map.of()), items);
        assertTrue(h.needsFood());
        h.giveUp();
        assertFalse(h.needsFood());
        h.ate();
        assertTrue(h.needsFood());
        assertFalse(new Hunger(body(20, 6, Map.of(BREAD, 1)), items).needsFood());
        assertFalse(new Hunger(body(20, 18, Map.of()), items).needsFood());
    }

    @Test
    void aHealthyBodyIsFit() {
        assertEquals(Hunger.Fitness.FIT, new Hunger(body(20, 20, Map.of()), items).fitness(0));
    }

    @Test
    void aWoundedBodyEatsIfItCanThenHealsThenIsWeak() {
        ScriptedBody b = body(4, 20, Map.of());
        Hunger h = new Hunger(b, items);
        assertEquals(Hunger.Fitness.HEALING, h.fitness(0), "full and healing by itself");
        assertEquals(Hunger.Fitness.WEAK, h.fitness(1000), "no gain for a long time");
        b.vitals(new Vitals(5, 20, 20, 0));
        assertEquals(Hunger.Fitness.HEALING, h.fitness(1001), "a gain restarts the wait");
        b.vitals(new Vitals(10, 20, 20, 0));
        assertEquals(Hunger.Fitness.FIT, h.fitness(1002));
        ScriptedBody hungry = body(4, 12, Map.of(BREAD, 1));
        Hunger eater = new Hunger(hungry, items);
        assertEquals(Hunger.Fitness.EAT, eater.fitness(0));
        eater.attempt(BREAD, 0);
        assertEquals(Hunger.Fitness.WEAK, eater.fitness(1));
    }
}
