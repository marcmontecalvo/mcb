package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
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
        assertTrue(EscapeOrder.GLIDED.glide() && !EscapeOrder.GLIDED.pearl());
        assertFalse(EscapeOrder.DEFAULT.glide() || EscapeOrder.PEARLED.glide());
    }

    @Test
    void fightDetailsNormalizeNullsPreserveChargeLogNullsAndPutStepFields() {
        FightReport minimal = new FightReport(0, false, null);
        assertEquals(FightReport.Details.NONE, minimal.details());
        assertEquals("", minimal.details().end());
        assertNull(minimal.details().health());
        assertNull(minimal.details().killedBy());
        Map<String, Object> minOut = new LinkedHashMap<>();
        minimal.putStepFields(minOut);
        assertEquals(Map.of("kills", 0, "hits", 0, "crits", 0, "shots", 0, "damage", 0.0, "ticks", 0, "flees", 0), minOut);

        Map<String, Object> chargeEntry = new LinkedHashMap<>();
        chargeEntry.put("tick", 12);
        chargeEntry.put("eye", 3.4);
        chargeEntry.put("dealt", 8.0);
        chargeEntry.put("speed", 5.2);
        chargeEntry.put("after", null);
        List<Map<String, Object>> chargeLog = new ArrayList<>();
        chargeLog.add(chargeEntry);
        Map<String, Integer> killTypes = new LinkedHashMap<>(Map.of("minecraft:evoker", 1, "minecraft:vex", 2));
        Map<String, Double> hurtBy = new LinkedHashMap<>(Map.of("minecraft:evoker_fangs", 12.0));
        Map<String, Integer> lance = new LinkedHashMap<>(Map.of("charge", 9, "melee", 6));

        FightReport.Details details = new FightReport.Details(14.5, "clear", 2, 3, 45, killTypes, hurtBy,
            "minecraft:evoker_fangs", lance, chargeLog);
        chargeEntry.put("tick", 99);
        chargeLog.clear();
        killTypes.clear();
        assertEquals(12, details.chargeLog().getFirst().get("tick"));
        assertTrue(details.chargeLog().getFirst().containsKey("after"));
        assertNull(details.chargeLog().getFirst().get("after"));
        assertEquals(Map.of("minecraft:evoker", 1, "minecraft:vex", 2), details.killTypes());
        assertThrows(UnsupportedOperationException.class, () -> details.killTypes().put("x", 1));
        assertThrows(UnsupportedOperationException.class, () -> details.chargeLog().getFirst().put("x", 1));

        FightReport full = new FightReport(3, true, new FightReport.At(1, 64, 2), 6, 2, 24.5, 1, 95, 1.8, "", details);
        Map<String, Object> out = new LinkedHashMap<>();
        full.putStepFields(out);
        assertEquals(3, out.get("kills"));
        assertEquals(6, out.get("hits"));
        assertEquals(2, out.get("crits"));
        assertEquals(1, out.get("shots"));
        assertEquals(24.5, out.get("damage"));
        assertEquals(95, out.get("ticks"));
        assertEquals(2, out.get("flees"));
        assertEquals(1.8, out.get("closest"));
        assertEquals(14.5, out.get("health"));
        assertEquals("clear", out.get("end"));
        assertEquals(3, out.get("raises"));
        assertEquals(45, out.get("block_ticks"));
        assertEquals(Map.of("minecraft:evoker", 1, "minecraft:vex", 2), out.get("kill_types"));
        assertEquals(Map.of("minecraft:evoker_fangs", 12.0), out.get("hurt_by"));
        assertEquals("minecraft:evoker_fangs", out.get("killed_by"));
        assertEquals(Map.of("charge", 9, "melee", 6), out.get("lance"));
        assertEquals(details.chargeLog(), out.get("charge_log"));

        FightReport.Details nonFiniteHealth = new FightReport.Details(Double.NaN, null, 0, 0, 10, null, null, null, null, null);
        assertEquals("", nonFiniteHealth.end());
        Map<String, Object> nanOut = new LinkedHashMap<>();
        new FightReport(0, false, null, 0, 0, 0, 0, 5, FightReport.NONE, "timeout", nonFiniteHealth).putStepFields(nanOut);
        assertFalse(nanOut.containsKey("health"));
        assertFalse(nanOut.containsKey("end"));
        assertFalse(nanOut.containsKey("raises"));
        assertFalse(nanOut.containsKey("block_ticks"));
    }

    @Test
    void fightReportCarriesTheMaceSmashTally() {
        Map<String, Object> flight = new LinkedHashMap<>(Map.of("lift", "wind", "rise", 12.1));
        FightReport.Details smashed = new FightReport.Details(18.0, "clear", 0, 0, 0, null, null, null, null, null,
            4, 61.5, 3.0, "no_charge", List.of(flight));
        flight.clear();
        assertEquals(4, smashed.smashes());
        assertEquals(61.5, smashed.smashDamage());
        assertEquals(3.0, smashed.fallTaken());
        assertEquals("no_charge", smashed.smashGivenUp());
        Map<String, Object> out = new LinkedHashMap<>();
        new FightReport(4, true, null, 4, 4, 61.5, 0, 90, 1.0, "", smashed).putStepFields(out);
        assertEquals(4, out.get("smashes"));
        assertEquals(61.5, out.get("smash_damage"));
        assertEquals(3.0, out.get("fall_taken"));
        assertEquals("no_charge", out.get("smash_given_up"));
        assertEquals(List.of(Map.of("lift", "wind", "rise", 12.1)), out.get("smash_log"));
        var flown = new FightReport.Details(18.0, "clear", 0, 0, 0, Map.of(), Map.of(), null, Map.of(), List.of(), 0, 0, 0, "", List.of(),
            0, List.of(), Map.of(), List.of(Map.of("ended", "missed", "struck", false)));
        var flownOut = new java.util.LinkedHashMap<String, Object>();
        new FightReport(4, true, null, 4, 4, 61.5, 0, 90, 1.0, "", flown).putStepFields(flownOut);
        assertEquals(List.of(Map.of("ended", "missed", "struck", false)), flownOut.get("fly_log"));

        // The older ten-part form has no smash tally, and writes none.
        FightReport.Details plain = new FightReport.Details(null, "clear", 0, 0, 0, null, null, null, null, null);
        assertEquals(0, plain.smashes());
        assertEquals("", plain.smashGivenUp());
        Map<String, Object> quiet = new LinkedHashMap<>();
        new FightReport(1, true, null, 1, 0, 6, 0, 20, 1.0, "", plain).putStepFields(quiet);
        assertFalse(quiet.containsKey("smashes"));
        assertFalse(quiet.containsKey("smash_damage"));
        assertFalse(quiet.containsKey("fall_taken"));
        assertFalse(quiet.containsKey("smash_given_up"));
        assertFalse(quiet.containsKey("smash_log"));
        assertEquals(0, FightReport.Details.NONE.smashes());
    }

    @Test
    void reportsCarryTheFoesPushedOffWithWindCharges() {
        Map<String, Object> row = new LinkedHashMap<>(Map.of("why", "blast", "flew", 2.1));
        FightReport.Details pushed = new FightReport.Details(18.0, "clear", 0, 0, 0, null, null, null, null, null,
            0, 0, 0, "", null, 3, List.of(row));
        EscapeReport ran = new EscapeReport("clear", 28, 4, 14.5, 19.2, 11.0, 1, List.of(row));
        row.clear();
        Map<String, Object> out = new LinkedHashMap<>();
        new FightReport(0, false, null, 0, 0, 0, 0, 90, 1.0, "", pushed).putStepFields(out);
        assertEquals(3, out.get("pushes"));
        assertEquals(List.of(Map.of("why", "blast", "flew", 2.1)), out.get("push_log"));
        Map<String, Object> escaped = new LinkedHashMap<>();
        ran.putStepFields(escaped);
        assertEquals(1, escaped.get("pushes"));
        assertEquals(List.of(Map.of("why", "blast", "flew", 2.1)), escaped.get("push_log"));

        // The forms without pushes say none, and write none.
        assertEquals(0, FightReport.Details.NONE.pushes());
        assertEquals(List.of(), new EscapeReport("clear", 1, 0, 0, null, 20).pushLog());
        Map<String, Object> quiet = new LinkedHashMap<>();
        new EscapeReport("clear", 1, 0, 0, null, 20).putStepFields(quiet);
        new FightReport(1, true, null).putStepFields(quiet);
        assertFalse(quiet.containsKey("pushes"));
        assertFalse(quiet.containsKey("push_log"));
    }

    @Test
    void escapeReportAndActionHandleRecordEscapeTelemetry() {
        EscapeReport full = new EscapeReport("clear", 28, 4, 14.5, 19.2, 11.0);
        Map<String, Object> out = new LinkedHashMap<>();
        full.putStepFields(out);
        assertEquals(Map.of("ticks", 28, "jumps", 4, "distance", 14.5, "end", "clear", "nearest", 19.2, "health", 11.0), out);

        EscapeReport cornered = new EscapeReport(null, 40, 2, 3.0, Double.POSITIVE_INFINITY, Double.NaN);
        assertEquals("", cornered.end());
        Map<String, Object> partial = new LinkedHashMap<>();
        cornered.putStepFields(partial);
        assertEquals(Map.of("ticks", 40, "jumps", 2, "distance", 3.0), partial);

        EscapeReport nullNearest = new EscapeReport("timeout", 200, 9, 22.0, null, 16.0);
        Map<String, Object> timeoutOut = new LinkedHashMap<>();
        nullNearest.putStepFields(timeoutOut);
        assertFalse(timeoutOut.containsKey("nearest"));
        assertEquals("timeout", timeoutOut.get("end"));

        ActionHandle done = new ActionHandle();
        assertEquals(Optional.empty(), done.escape());
        done.done("escaped", full);
        assertEquals(Action.Status.DONE, done.status());
        assertEquals(Optional.of(full), done.escape());

        ActionHandle failed = new ActionHandle();
        failed.fail("cornered", "", cornered);
        assertEquals(Action.Status.FAILED, failed.status());
        assertEquals("cornered", failed.reason());
        assertEquals(Optional.of(cornered), failed.escape());
    }

    @Test
    void actionHandleRecordsOthersCellsWhenBlockedByOtherJobs() {
        ActionHandle h = new ActionHandle();
        assertEquals(Set.of(), h.othersCells());
        Cell b = C.offset(1, 0, 0);
        h.failOthers(Set.of(C, b), "held by peer");
        assertEquals(Action.Status.FAILED, h.status());
        assertEquals(Action.OTHERS_CELLS, h.reason());
        assertEquals("held by peer", h.detail());
        assertEquals(Set.of(C, b), h.othersCells());
        assertThrows(UnsupportedOperationException.class, () -> h.othersCells().add(C.offset(2, 0, 0)));
    }
}
