package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.FurnaceState.Slot;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** A furnace in the simulator: it smelts by itself while the body does other work, at the game's own rates. */
class SimFurnaceTest {
    private static final Cell AT = c(2, 1, 0);
    private static final String IRON = "minecraft:raw_iron", COAL = "minecraft:coal", STICK = "minecraft:stick";
    private static final String STEAK = "minecraft:beef";

    private final Simulation sim = T.flat();

    private SimBody body(String block, Object... items) {
        sim.world().set(AT, block);
        return sim.addBody("a", c(0, 1, 0), T.items(items));
    }

    private static FurnaceState done(Action a) {
        assertEquals(Action.Status.DONE, a.status(), a.reason() + " " + a.detail());
        return a.furnace().orElseThrow();
    }

    private static void failed(Action a, String reason) {
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals(reason, a.reason());
    }

    private FurnaceState peek(SimBody b) {
        return done(b.furnace(AT, FurnaceOrder.peek()));
    }

    @Test
    void itSmeltsOneItemInTheRecipesTimeWhileTheBodyIsFree() {
        SimBody b = body("minecraft:furnace", IRON, 3, COAL, 2);
        assertEquals(Slot.of(IRON, 3), done(b.furnace(AT, FurnaceOrder.load(IRON, 3))).input());
        FurnaceState fuelled = done(b.furnace(AT, FurnaceOrder.fuel(COAL, 1)));
        assertEquals(Slot.of(COAL, 1), fuelled.fuel());
        assertFalse(fuelled.lit(), "nothing burns before the next tick");
        assertEquals(1, b.items().count(COAL));
        assertEquals(0, b.items().count(IRON));
        T.steps(sim, 100);
        FurnaceState half = peek(b);
        assertTrue(half.lit());
        assertEquals(0.5, half.progress(), 1e-9);
        assertEquals(Slot.EMPTY, half.fuel());
        assertEquals(Slot.EMPTY, half.output());
        T.steps(sim, 100);
        assertEquals(Slot.of("minecraft:iron_ingot", 1), peek(b).output());
        assertEquals(Slot.of(IRON, 2), peek(b).input());
        T.steps(sim, 400);
        assertEquals(Slot.EMPTY, peek(b).input());
        FurnaceState taken = done(b.furnace(AT, FurnaceOrder.take()));
        assertEquals(Slot.EMPTY, taken.output());
        assertEquals(3, b.items().count("minecraft:iron_ingot"));
    }

    @Test
    void shortFuelStopsHalfWayAndTheProgressFallsBack() {
        SimBody b = body("minecraft:furnace", IRON, 1, STICK, 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        b.furnace(AT, FurnaceOrder.fuel(STICK, 1));
        T.steps(sim, 100);
        assertEquals(0.5, peek(b).progress(), 1e-9, "a stick burns 100 ticks");
        T.steps(sim, 10);
        FurnaceState out = peek(b);
        assertFalse(out.lit());
        assertEquals(0.4, out.progress(), 1e-9, "a cold furnace loses two ticks a tick");
        T.steps(sim, 200);
        assertEquals(0, peek(b).progress(), 1e-9);
        assertEquals(Slot.of(IRON, 1), peek(b).input());
    }

    @Test
    void aSmokerCooksFoodTwiceAsFastAndBurnsFuelTwiceAsFast() {
        SimBody b = body("minecraft:smoker", STEAK, 1, IRON, 1, STICK, 2);
        failed(b.furnace(AT, FurnaceOrder.load(IRON, 1)), "not_smeltable");
        b.furnace(AT, FurnaceOrder.load(STEAK, 1));
        b.furnace(AT, FurnaceOrder.fuel(STICK, 2));
        T.steps(sim, 50);
        assertEquals(0.5, peek(b).progress(), 1e-9);
        T.steps(sim, 50);
        assertEquals(Slot.of("minecraft:cooked_beef", 1), peek(b).output());
        assertEquals(Slot.EMPTY, peek(b).fuel());
    }

    @Test
    void aBlastFurnaceTakesOre() {
        SimBody b = body("minecraft:blast_furnace", IRON, 1, COAL, 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        b.furnace(AT, FurnaceOrder.fuel(COAL, 1));
        T.steps(sim, 100);
        assertEquals(Slot.of("minecraft:iron_ingot", 1), peek(b).output());
    }

    @Test
    void theBlockShowsWhetherItBurns() {
        SimBody b = body("minecraft:furnace[facing=north,lit=false]", IRON, 1, STICK, 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        b.furnace(AT, FurnaceOrder.fuel(STICK, 1));
        sim.step();
        assertEquals("true", BlockState.property(sim.world().state(AT), "lit"));
        T.steps(sim, 120);
        assertEquals("false", BlockState.property(sim.world().state(AT), "lit"));
        assertEquals(Slot.of(IRON, 1), peek(b).input(), "lighting up is not replacing the block");
    }

    @Test
    void aLavaBucketLeavesItsBucket() {
        SimBody b = body("minecraft:furnace", IRON, 1, "minecraft:lava_bucket", 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        b.furnace(AT, FurnaceOrder.fuel("minecraft:lava_bucket", 1));
        sim.step();
        assertEquals(Slot.of("minecraft:bucket", 1), peek(b).fuel());
    }

    @Test
    void fuelIsNotLitForNothing() {
        SimBody b = body("minecraft:furnace", COAL, 1);
        b.furnace(AT, FurnaceOrder.fuel(COAL, 1));
        T.steps(sim, 20);
        assertEquals(Slot.of(COAL, 1), peek(b).fuel());
        assertFalse(peek(b).lit());
    }

    @Test
    void itMovesWhatIsCarriedAndWhatFits() {
        SimBody b = body("minecraft:furnace", IRON, 70);
        assertEquals(Slot.of(IRON, 60), done(b.furnace(AT, FurnaceOrder.load(IRON, 60))).input());
        assertEquals(Slot.of(IRON, 64), done(b.furnace(AT, FurnaceOrder.load(IRON, 10))).input(), "a slot holds one stack");
        assertEquals(6, b.items().count(IRON));
        assertEquals(Slot.of(IRON, 64), done(b.furnace(AT, FurnaceOrder.load(IRON, 1))).input());
        assertEquals(6, b.items().count(IRON));
    }

    @Test
    void refusalsCarryTheBodysOwnReasons() {
        SimBody b = body("minecraft:furnace", IRON, 1, COAL, 1, "minecraft:cobblestone", 1, STICK, 1);
        failed(b.furnace(AT, FurnaceOrder.load("minecraft:raw_gold", 1)), "missing_input");
        failed(b.furnace(AT, FurnaceOrder.fuel("minecraft:charcoal", 1)), "missing_fuel");
        failed(b.furnace(AT, FurnaceOrder.load(STICK, 1)), "not_smeltable");
        failed(b.furnace(AT, FurnaceOrder.fuel(IRON, 1)), "not_fuel");
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        failed(b.furnace(AT, FurnaceOrder.load("minecraft:cobblestone", 1)), "slot_occupied");
        b.furnace(AT, FurnaceOrder.fuel(COAL, 1));
        failed(b.furnace(AT, FurnaceOrder.fuel(STICK, 1)), "slot_occupied");
        failed(b.furnace(c(1, 0, 0), FurnaceOrder.peek()), "not_a_furnace");
        sim.world().set(c(30, 1, 0), "minecraft:furnace");
        failed(b.furnace(c(30, 1, 0), FurnaceOrder.peek()), "out_of_reach");
    }

    @Test
    void theOutputIsShiftClickedIntoTheBodyAndFillsAPartialStackFirst() {
        SimBody b = body("minecraft:furnace", IRON, 1, COAL, 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        b.furnace(AT, FurnaceOrder.fuel(COAL, 1));
        T.steps(sim, 200);
        b.items().put(20, "minecraft:iron_ingot", 10);
        b.items().put(3, "minecraft:iron_ingot", 10);
        done(b.furnace(AT, FurnaceOrder.take()));
        assertEquals(11, b.items().at(3).count(), "the hotbar's partial stack takes it before the main rows'");
        assertEquals(10, b.items().at(20).count());
    }

    @Test
    void aBagOfPartialStacksTakesNothingFromTheFurnace() {
        SimBody b = body("minecraft:furnace", IRON, 1, COAL, 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        b.furnace(AT, FurnaceOrder.fuel(COAL, 1));
        T.steps(sim, 200);
        for (int i = 0; i < 36; i++) b.items().put(i, "minecraft:cobblestone", 1);
        failed(b.furnace(AT, FurnaceOrder.take()), "inventory_full");
        assertEquals(Slot.of("minecraft:iron_ingot", 1), peek(b).output());
    }

    @Test
    void aFullBagTakesNothing() {
        SimBody b = body("minecraft:furnace", IRON, 1, COAL, 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        b.furnace(AT, FurnaceOrder.fuel(COAL, 1));
        T.steps(sim, 200);
        for (int i = 0; i < 36; i++) b.items().add("minecraft:filler_" + i, 1);
        failed(b.furnace(AT, FurnaceOrder.take()), "inventory_full");
        assertEquals(Slot.of("minecraft:iron_ingot", 1), peek(b).output());
        b.items().remove("minecraft:filler_0", 1);
        done(b.furnace(AT, FurnaceOrder.take()));
        assertEquals(1, b.items().count("minecraft:iron_ingot"));
        assertEquals(Slot.EMPTY, done(b.furnace(AT, FurnaceOrder.take())).output(), "an empty output gives nothing");
    }

    @Test
    void aFullOutputStopsTheSmelting() {
        SimBody b = body("minecraft:furnace", IRON, 64, COAL, 16);
        b.furnace(AT, FurnaceOrder.load(IRON, 64));
        b.furnace(AT, FurnaceOrder.fuel(COAL, 16));
        T.steps(sim, 64 * 200);
        assertEquals(Slot.of("minecraft:iron_ingot", 64), peek(b).output());
        b.items().add(IRON, 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        T.steps(sim, 300);
        assertEquals(Slot.of("minecraft:iron_ingot", 64), peek(b).output());
        assertEquals(Slot.of(IRON, 1), peek(b).input());
        assertEquals(0, peek(b).progress(), 1e-9);
    }

    @Test
    void breakingTheFurnaceLosesWhatItHolds() {
        SimBody b = body("minecraft:furnace", IRON, 1);
        b.furnace(AT, FurnaceOrder.load(IRON, 1));
        sim.world().set(AT, T.AIR);
        failed(b.furnace(AT, FurnaceOrder.peek()), "not_a_furnace");
        sim.world().set(AT, "minecraft:furnace");
        assertEquals(Slot.EMPTY, peek(b).input());
    }
}
