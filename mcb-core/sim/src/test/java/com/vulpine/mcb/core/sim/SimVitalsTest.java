package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Vitals;
import org.junit.jupiter.api.Test;

/** Hunger, eating a chosen item and breaking with a chosen tool. */
class SimVitalsTest {
    private final Simulation sim = T.flat();

    private static void failed(Action a, String reason) {
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals(reason, a.reason());
    }

    private Action eaten(Action a) {
        T.run(sim, a, 100);
        assertEquals(Action.Status.DONE, a.status(), a.reason());
        return a;
    }

    @Test
    void aNewBodyIsWell() {
        assertEquals(Vitals.FULL, sim.addBody("a", c(0, 1, 0)).vitals());
    }

    @Test
    void eatingFeedsByTheFoodsWorth() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:bread", 2)).vitals(new Vitals(12, 20, 10, 0));
        eaten(b.eat("minecraft:bread"));
        assertEquals(12, b.vitals().health());
        assertEquals(15, b.vitals().food());
        assertTrue(b.vitals().saturation() > 0);
        assertEquals(1, b.items().count("minecraft:bread"));
        b.vitals(new Vitals(12, 20, 18, 0));
        eaten(b.eat("minecraft:bread"));
        assertEquals(Vitals.MAX_FOOD, b.vitals().food(), "never past a full bar");
    }

    @Test
    void theChosenFoodIsEatenElseTheMostNourishing() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:apple", 1, "minecraft:bread", 1, "minecraft:cooked_beef", 1))
            .vitals(new Vitals(20, 20, 0, 0));
        eaten(b.eat("minecraft:apple"));
        assertEquals(0, b.items().count("minecraft:apple"));
        eaten(b.eat());
        assertEquals(0, b.items().count("minecraft:cooked_beef"));
        eaten(b.eat());
        assertEquals(0, b.items().count("minecraft:bread"));
        failed(b.eat(), "no_food");
    }

    @Test
    void eatRefusals() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:bread", 1, T.STONE, 1));
        failed(b.eat(), "not_hungry");
        b.vitals(new Vitals(20, 20, 5, 0));
        failed(b.eat("minecraft:apple"), "no_food");
        failed(b.eat(T.STONE), "no_food");
    }

    @Test
    void theChosenToolIsUsedEvenWhenItIsTheSlowerOne() {
        sim.world().set(c(2, 1, 0), T.STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:wooden_pickaxe", 1, "minecraft:diamond_pickaxe", 1));
        Action a = b.breakBlock(c(2, 1, 0), "minecraft:wooden_pickaxe");
        int ticks = T.run(sim, a, 200);
        assertEquals(sim.costs().breakTicks(T.STONE, "minecraft:wooden_pickaxe"), ticks);
        assertTrue(a.detail().contains("minecraft:wooden_pickaxe"), a.detail());
        assertEquals("minecraft:wooden_pickaxe", b.held());
    }

    @Test
    void aToolNotCarriedIsRefused() {
        sim.world().set(c(2, 1, 0), T.STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:diamond_pickaxe", 1));
        failed(b.breakBlock(c(2, 1, 0), "minecraft:iron_pickaxe"), "missing_item");
        failed(b.breakBlock(c(2, 1, 0), T.STONE), "missing_item");
    }
}
