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

    @Test
    void aFightKeepsToAPostAndMayTakeAPlayer() {
        FightOrder plain = FightOrder.target("u1", null, FightOrder.Tactic.MELEE);
        assertEquals(null, plain.anchor());
        assertEquals(FightOrder.DEFAULT_LEASH, plain.leash());
        assertEquals(false, plain.allowPlayer());
        FightOrder guard = plain.guarding(new Cell(1, 64, 2), 9).allowingPlayer().radius(20).floor(3);
        assertEquals(new Cell(1, 64, 2), guard.anchor());
        assertEquals(9, guard.leash());
        assertEquals(true, guard.allowPlayer());
        assertEquals(20, guard.radius());
        assertEquals(3, guard.floor());
        assertThrows(IllegalArgumentException.class, () -> plain.guarding(new Cell(0, 0, 0), 0));
    }

    @Test
    void aFailedFightKeepsWhatItCounted() {
        FightReport report = new FightReport(0, false, null, 3, 1, 9.5, 2, 140, 2.5, "low_health");
        body.fight(FightOrder.target("u1", null, FightOrder.Tactic.MELEE));
        body.last().fail("low_health", "", report);
        assertEquals(Action.Status.FAILED, body.last().status());
        assertEquals("low_health", body.last().reason());
        assertEquals(Optional.of(report), body.last().fight());
        assertEquals(FightReport.NONE, new FightReport(1, true, null).closest());
        assertEquals("", new FightReport(1, true, null).reason());
    }

    @Test
    void vitalsCarryEffects() {
        Vitals v = new Vitals(20, 20, 20, 5, List.of(new Vitals.Effect("minecraft:regeneration", 1, 100), new Vitals.Effect("minecraft:night_vision", 0, -1)));
        assertEquals(Vitals.FULL.health(), v.health());
        assertEquals(1, v.effect("minecraft:regeneration").amplifier());
        assertEquals(null, v.effect("minecraft:speed"));
        assertTrue(v.effect("minecraft:night_vision").lasts(1_000_000));
        assertTrue(v.effect("minecraft:regeneration").lasts(99));
        assertEquals(false, v.effect("minecraft:regeneration").lasts(100));
        assertEquals(List.of(), Vitals.FULL.effects());
        assertEquals(List.of(), new Vitals(1, 20, 1, 0, null).effects());
        assertEquals(v.effects(), Vitals.FULL.withEffects(v.effects()).effects());
        assertThrows(IllegalArgumentException.class, () -> new Vitals.Effect("", 0, 1));
    }

    @Test
    void theCombatSuppliesAreRecorded() {
        body.drink("minecraft:healing");
        body.throwPotion("minecraft:harming", ThrowAt.point(1, 2, 3));
        body.throwPotion("minecraft:slowness", "minecraft:lingering_potion", ThrowAt.entity("u9"));
        body.escape(EscapeOrder.DEFAULT);
        body.wear();
        var calls = body.calls();
        int n = calls.size();
        assertEquals("drink", calls.get(n - 5).op());
        assertEquals(List.of("minecraft:harming", "minecraft:splash_potion", ThrowAt.point(1, 2, 3)), calls.get(n - 4).args());
        assertEquals(List.of("minecraft:slowness", "minecraft:lingering_potion", ThrowAt.entity("u9")), calls.get(n - 3).args());
        assertEquals(List.of(EscapeOrder.DEFAULT), calls.get(n - 2).args());
        assertEquals("wear", calls.get(n - 1).op());
    }

    @Test
    void throwTargetsAndEscapesNeedSense() {
        assertEquals(ThrowAt.Kind.SELF, ThrowAt.SELF.kind());
        assertThrows(IllegalArgumentException.class, () -> new ThrowAt(ThrowAt.Kind.ENTITY, null, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ThrowAt(ThrowAt.Kind.POINT, "u", 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new EscapeOrder(0, 16, 200));
        assertThrows(IllegalArgumentException.class, () -> new EscapeOrder(24, 16, 0));
    }
}
