package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Vitals;
import java.util.List;
import java.util.Map;
import com.vulpine.mcb.core.body.EscapeOrder;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.world.Box;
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

    @Test
    void aDrunkPotionHealsAtOnceAndIsSpent() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:healing", 2, "minecraft:strong_healing", 1)).vitals(new Vitals(5, 20, 20, 5));
        assertEquals(Action.Status.DONE, b.drink("minecraft:healing").status());
        assertEquals(9, b.vitals().health());
        b.drink("minecraft:strong_healing");
        assertEquals(17, b.vitals().health());
        assertEquals(1, b.items().count("minecraft:healing"));
        b.drink("minecraft:healing");
        assertEquals(20, b.vitals().health(), "never past full");
        failed(b.drink("minecraft:healing"), "missing_item");
        failed(b.drink("minecraft:nonsense"), "not_usable");
    }

    @Test
    void aTimedEffectCountsDownAndGoes() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:swiftness", 1));
        b.drink("minecraft:swiftness");
        assertEquals(new Vitals.Effect("minecraft:speed", 0, 3600), b.vitals().effect("minecraft:speed"));
        T.steps(sim, 10);
        assertEquals(3590, b.vitals().effect("minecraft:speed").ticksLeft());
        T.steps(sim, 3600);
        assertEquals(null, b.vitals().effect("minecraft:speed"));
    }

    @Test
    void regenerationHealsWhileItRunsAndMilkClearsEffects() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:strong_regeneration", 1, "minecraft:milk_bucket", 1)).vitals(new Vitals(10, 20, 3, 0));
        b.drink("minecraft:strong_regeneration");
        T.steps(sim, 100);
        assertTrue(b.vitals().health() >= 13, "one half heart each 25 ticks: " + b.vitals().health());
        assertEquals(1, b.vitals().effects().size());
        b.drink("milk");
        assertEquals(List.of(), b.vitals().effects());
        assertEquals(1, b.items().count("minecraft:bucket"));
        assertEquals(0, b.items().count("minecraft:milk_bucket"));
    }

    @Test
    void aLongerOrStrongerEffectReplacesAndAWeakerOneDoesNot() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:regeneration", 1, "minecraft:strong_regeneration", 1, "minecraft:long_regeneration", 1));
        b.drink("minecraft:strong_regeneration");
        b.drink("minecraft:regeneration");
        assertEquals(1, b.vitals().effect("minecraft:regeneration").amplifier());
        assertEquals(450, b.vitals().effect("minecraft:regeneration").ticksLeft());
        assertEquals(1, b.vitals().effects().size());
    }

    @Test
    void aThrownPotionLandsOnTheBodyOnlyWhenAimedNearIt() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:healing", 3, "minecraft:slowness", 1)).vitals(new Vitals(4, 20, 20, 5));
        assertEquals(Action.Status.DONE, b.throwPotion("minecraft:healing", ThrowAt.SELF).status());
        assertEquals(8, b.vitals().health());
        b.throwPotion("minecraft:healing", ThrowAt.point(2.5, 1, .5));
        assertEquals(12, b.vitals().health());
        b.throwPotion("minecraft:healing", ThrowAt.point(30, 1, 0));
        assertEquals(12, b.vitals().health(), "far off");
        assertEquals(0, b.items().count("minecraft:healing"));
        failed(b.throwPotion("minecraft:healing", ThrowAt.SELF), "missing_item");
        failed(b.throwPotion("minecraft:slowness", "minecraft:potion", ThrowAt.SELF), "not_usable");
        b.throwPotion("minecraft:slowness", "minecraft:lingering_potion", ThrowAt.entity("u"));
        assertEquals(null, b.vitals().effect("minecraft:slowness"));
    }

    @Test
    void escapingFindsNothingToRunFrom() {
        SimBody b = sim.addBody("a", c(0, 1, 0));
        assertEquals(Action.Status.DONE, b.escape(EscapeOrder.DEFAULT).status());
    }

    @Test
    void wearingPutsTheBestPieceOnEachPlaceAndAShieldInTheOffhand() {
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items("minecraft:leather_helmet", 1, "minecraft:iron_helmet", 1, "minecraft:diamond_boots", 1,
            "minecraft:shield", 1, "minecraft:iron_sword", 1));
        Action a = b.wear();
        assertEquals(Action.Status.DONE, a.status());
        assertEquals(Map.of("helmet", "minecraft:iron_helmet", "boots", "minecraft:diamond_boots"), b.worn());
        assertEquals(1, b.items().count("minecraft:leather_helmet"));
        assertEquals(0, b.items().count("minecraft:iron_helmet"));
        assertEquals("minecraft:shield", b.items().offhand().item());
        assertEquals(Action.Status.DONE, b.wear().status(), "nothing more to put on is no failure");
        assertEquals(Map.of("helmet", "minecraft:iron_helmet", "boots", "minecraft:diamond_boots"), b.worn());
    }

    private static void flood(SimWorld w) {
        w.fill(new Box(c(-1, 1, -1), c(3, 6, 3)), T.STONE);
        w.fill(new Box(c(0, 1, 0), c(2, 5, 2)), "minecraft:water");
        w.fill(new Box(c(0, 6, 0), c(2, 6, 2)), T.AIR);
    }

    private static void floodRoofed(SimWorld w) {
        w.fill(new Box(c(-1, 1, -1), c(3, 4, 3)), T.STONE);
        w.fill(new Box(c(0, 1, 0), c(2, 2, 2)), "minecraft:water");
    }

    @Test
    void waterBreathingAndConduitPowerRefillAirUnderwater() {
        Simulation ws = T.flat();
        SimBody wb = ws.addBody("a", c(1, 1, 1));
        floodRoofed(ws.world());
        wb.air(100).vitals(new Vitals(20, 20, 20, 5, List.of(new Vitals.Effect("minecraft:water_breathing", 0, 200))));
        T.steps(ws, 10);
        assertEquals(140, wb.air());
        assertEquals(20.0, wb.vitals().health());

        Simulation cs = T.flat();
        SimBody cp = cs.addBody("a", c(1, 1, 1));
        floodRoofed(cs.world());
        cp.air(100).vitals(new Vitals(20, 20, 20, 5, List.of(new Vitals.Effect("minecraft:conduit_power", 0, 200))));
        T.steps(cs, 60);
        assertEquals(300, cp.air());
        assertEquals(20.0, cp.vitals().health());
    }

    @Test
    void breathOfTheNautilusPausesAirDrainWithoutRefillingUnderwater() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(1, 1, 1));
        floodRoofed(sim.world());
        b.air(120).vitals(new Vitals(20, 20, 20, 5, List.of(new Vitals.Effect("minecraft:breath_of_the_nautilus", 0, 200))));
        T.steps(sim, 30);
        assertEquals(120, b.air());
        assertEquals(20.0, b.vitals().health());
    }

    @Test
    void oxygenBonusSlowsUnderwaterAirDrain() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(1, 1, 1));
        floodRoofed(sim.world());
        b.air(40).oxygenBonus(3.0);
        T.steps(sim, 40);
        assertEquals(30, b.air());
        assertEquals(20.0, b.vitals().health());
    }

    @Test
    void breakingUnderwaterAbortsWithDrowningWhenAirReachesEmergencyReserve() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(1, 1, 1));
        flood(sim.world());
        sim.world().set(c(1, 1, 2), T.DIRT);
        b.air(70);
        Action brk = b.breakBlock(c(1, 1, 2));
        T.run(sim, brk, 200);
        failed(brk, SimReasons.DROWNING);
        assertEquals(20.0, b.vitals().health());
    }
}
