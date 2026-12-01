package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The body's action surface: what the short forms mean, its vitals, and what a furnace action reports. */
class BodySurfaceTest {
    private static final Cell C = new Cell(1, 64, 1);
    private final ScriptedBody body = new ScriptedBody("b");

    private List<Object> lastArgs() {
        return body.calls().getLast().args();
    }

    @Test
    void aWalkWithNoRulesIsOpen() {
        Goal goal = Goal.near(C, 3);
        body.goTo(goal);
        assertEquals(List.of(goal, WalkRules.OPEN), lastArgs());
        body.last().done("");
        WalkRules rules = WalkRules.OPEN.withProtected(Set.of(C));
        body.goTo(goal, rules);
        assertEquals(List.of(goal, rules), lastArgs());
    }

    @Test
    void aBreakWithNoToolLetsTheBodyChoose() {
        body.breakBlock(C);
        assertEquals(Arrays.asList(C, null), lastArgs());
        body.last().done("");
        body.breakBlock(C, "minecraft:stone_pickaxe");
        assertEquals(List.of(C, "minecraft:stone_pickaxe"), lastArgs());
    }

    @Test
    void aMealWithNoItemLetsTheBodyChoose() {
        body.eat();
        assertEquals(Arrays.asList((Object) null), lastArgs());
        body.last().done("");
        body.eat("minecraft:bread");
        assertEquals(List.of("minecraft:bread"), lastArgs());
    }

    @Test
    void furnaceOrdersNameTheirSlot() {
        body.furnace(C, FurnaceOrder.load("minecraft:raw_iron", 8));
        assertEquals(List.of(C, new FurnaceOrder(FurnaceOrder.Kind.LOAD, "minecraft:raw_iron", 8)), lastArgs());
        assertEquals(new FurnaceOrder(FurnaceOrder.Kind.FUEL, "minecraft:coal", 1), FurnaceOrder.fuel("minecraft:coal", 1));
        assertEquals(new FurnaceOrder(FurnaceOrder.Kind.TAKE, null, 0), FurnaceOrder.take());
        assertEquals(new FurnaceOrder(FurnaceOrder.Kind.PEEK, null, 0), FurnaceOrder.peek());
        assertThrows(IllegalArgumentException.class, () -> FurnaceOrder.load(null, 1));
        assertThrows(IllegalArgumentException.class, () -> FurnaceOrder.load("minecraft:raw_iron", 0));
        assertThrows(IllegalArgumentException.class, () -> FurnaceOrder.fuel("minecraft:coal", 65));
        assertThrows(IllegalArgumentException.class, () -> new FurnaceOrder(FurnaceOrder.Kind.TAKE, "minecraft:coal", 1));
    }

    @Test
    void aFurnaceActionReportsWhatTheFurnaceHolds() {
        ActionHandle h = new ActionHandle();
        assertEquals(Optional.empty(), h.furnace());
        FurnaceState state = new FurnaceState(FurnaceState.Slot.of("minecraft:raw_iron", 7), FurnaceState.Slot.EMPTY,
            FurnaceState.Slot.of("minecraft:iron_ingot", 1), true, 0.25);
        h.done("", state);
        assertEquals(Optional.of(state), h.furnace());
        assertEquals(Map.of(), h.items());
        assertTrue(FurnaceState.Slot.EMPTY.empty());
        assertThrows(IllegalArgumentException.class, () -> FurnaceState.Slot.of("minecraft:coal", 0));
        assertThrows(IllegalArgumentException.class,
            () -> new FurnaceState(FurnaceState.Slot.EMPTY, FurnaceState.Slot.EMPTY, FurnaceState.Slot.EMPTY, false, 1.5));
    }

    @Test
    void aFightIsOrderedAndReported() {
        FightOrder order = FightOrder.target("u1", "minecraft:stone_sword", FightOrder.Tactic.MELEE).radius(16).floor(4);
        assertEquals(new FightOrder("u1", "minecraft:stone_sword", FightOrder.Tactic.MELEE, 16, 4, FightOrder.DEFAULT_MAX_TICKS), order);
        body.fight(order);
        assertEquals("fight", body.calls().getLast().op());
        assertEquals(List.of(order), lastArgs());
        assertEquals(Optional.empty(), body.last().fight());
        FightReport report = new FightReport(1, true, new FightReport.At(3.5, 64, 2.5));
        body.last().done("", report);
        assertEquals(Optional.of(report), body.last().fight());
        assertEquals(Action.Status.DONE, body.last().status());
    }

    @Test
    void aFightNeedsSense() {
        FightOrder.Tactic melee = FightOrder.Tactic.MELEE;
        assertThrows(NullPointerException.class, () -> FightOrder.target(null, null, melee));
        assertThrows(IllegalArgumentException.class, () -> new FightOrder("u", null, melee, 0, 6, 100));
        assertThrows(IllegalArgumentException.class, () -> new FightOrder("u", null, melee, 5, -1, 100));
        assertThrows(IllegalArgumentException.class, () -> new FightOrder("u", null, melee, 5, 6, 0));
        assertThrows(IllegalArgumentException.class, () -> FightOrder.Tactic.snipe(8, 2));
        assertTrue(FightOrder.Tactic.snipe(0, 8).standsOff());
        assertTrue(!melee.standsOff());
    }

    @Test
    void anEntityIsUsedWithAnItemOrAnEmptyHand() {
        body.useEntity("u1", "minecraft:shears");
        assertEquals("useEntity", body.calls().getLast().op());
        assertEquals(List.of("u1", "minecraft:shears"), lastArgs());
        body.last().done("");
        body.useEntity("u1", null);
        assertEquals(Arrays.asList("u1", null), lastArgs());
    }

    @Test
    void itemsAreThrownTowardACell() {
        body.drop(Map.of("minecraft:dirt", 3), new Cell(1, 2, 3));
        assertEquals("drop", body.calls().getLast().op());
        assertEquals(List.of(Map.of("minecraft:dirt", 3), new Cell(1, 2, 3)), lastArgs());
    }

    @Test
    void vitalsAreReadableAndChecked() {
        assertEquals(Vitals.FULL, body.vitals());
        body.vitals(new Vitals(4, 20, 6, 0));
        assertEquals(4, body.vitals().health());
        assertEquals(6, body.vitals().food());
        assertEquals(new Vitals(20, 20, 20, 5), Vitals.FULL);
        assertThrows(IllegalArgumentException.class, () -> new Vitals(-1, 20, 20, 5));
        assertThrows(IllegalArgumentException.class, () -> new Vitals(20, 0, 20, 5));
        assertThrows(IllegalArgumentException.class, () -> new Vitals(20, 20, 21, 5));
        assertThrows(IllegalArgumentException.class, () -> new Vitals(20, 20, 20, -1));
    }
}
