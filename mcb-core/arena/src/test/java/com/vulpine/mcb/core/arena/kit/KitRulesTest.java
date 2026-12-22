package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The give-list profile reproduces the codes the old KitPolicy returned; the library profile has the Python caps. */
class KitRulesTest {
    static GiveEntry give(String item, int count) {
        return new GiveEntry(item, count, Map.of(), null);
    }

    static GiveEntry give(String item, int count, Map<String, Integer> enchants) {
        return new GiveEntry(item, count, enchants, null);
    }

    static GiveEntry potion(String item, int count, String potion) {
        return new GiveEntry(item, count, Map.of(), potion);
    }

    static String firstCode(List<GiveEntry> gives) {
        var issues = KitRules.check(gives, Limits.GIVE_LIST);
        return issues.isEmpty() ? null : issues.get(0).code();
    }

    @Test
    void theTwoProfilesAreNamed() {
        assertEquals("give list", Limits.GIVE_LIST.name());
        assertEquals("library kit", Limits.LIBRARY.name());
        assertEquals(6, Limits.GIVE_LIST.maxWeapons());
        assertEquals(4, Limits.LIBRARY.maxWeapons());
        assertEquals(16, Limits.GIVE_LIST.maxPotions());
        assertEquals(6, Limits.LIBRARY.maxPotions());
        assertEquals(36, Limits.LIBRARY.maxGive());
        assertEquals(36, Limits.GIVE_LIST.maxGive());
    }

    @Test
    void aFullKitPasses() {
        var gives = List.of(
                give("minecraft:diamond_sword", 1, Map.of("minecraft:sharpness", 2)),
                give("minecraft:bow", 1),
                give("minecraft:arrow", 64),
                give("minecraft:iron_helmet", 1),
                give("minecraft:shield", 1),
                give("minecraft:cooked_beef", 32),
                give("minecraft:golden_apple", 4),
                potion("minecraft:splash_potion", 1, "minecraft:healing"));
        assertTrue(KitRules.check(gives, Limits.GIVE_LIST).isEmpty());
        assertTrue(KitRules.check(gives, Limits.LIBRARY).isEmpty());
    }

    @Test
    void codesMatchTheOldPolicy() {
        assertEquals("item_not_allowed", firstCode(List.of(give("minecraft:tnt", 1))));
        assertEquals("kit_cap_exceeded", firstCode(List.of(give("minecraft:iron_sword", 2))));
        assertEquals("kit_cap_exceeded", firstCode(List.of(give("minecraft:arrow", 65))));
        assertEquals("kit_cap_exceeded", firstCode(List.of(give("minecraft:arrow", 0))));
        assertEquals("potion_required", firstCode(List.of(give("minecraft:splash_potion", 1))));
        assertEquals("potion_not_allowed", firstCode(List.of(potion("minecraft:splash_potion", 1, "minecraft:luck"))));
        assertEquals("bad_request", firstCode(List.of(potion("minecraft:iron_sword", 1, "minecraft:healing"))));
        assertEquals("incompatible_enchantment",
                firstCode(List.of(give("minecraft:bow", 1, Map.of("minecraft:sharpness", 1)))));
        assertEquals("incompatible_enchantment",
                firstCode(List.of(give("minecraft:bow", 1, Map.of("minecraft:nonsense", 1)))));
        assertEquals("illegal_enchantment_level",
                firstCode(List.of(give("minecraft:iron_sword", 1, Map.of("minecraft:sharpness", 6)))));
        assertEquals("illegal_enchantment_level",
                firstCode(List.of(give("minecraft:iron_sword", 1, Map.of("minecraft:sharpness", 0)))));
        assertEquals("conflicting_enchantments", firstCode(List.of(
                give("minecraft:iron_sword", 1, Map.of("minecraft:sharpness", 1, "minecraft:smite", 1)))));
        assertEquals("bad_request", firstCode(List.of(give("minecraft:iron_sword", 1, Map.of(
                "minecraft:sharpness", 1, "minecraft:knockback", 1, "minecraft:fire_aspect", 1,
                "minecraft:sweeping_edge", 1, "minecraft:unbreaking", 1)))));
        assertEquals("kit_cap_exceeded", firstCode(List.of(
                give("minecraft:iron_helmet", 1), give("minecraft:diamond_helmet", 1))));
    }

    @Test
    void theGiveListAllowsSixWeaponsAndSixteenPotionsButTheLibraryDoesNot() {
        var weapons = new ArrayList<GiveEntry>();
        for (var w : List.of("iron_sword", "iron_axe", "bow", "crossbow", "trident", "mace")) {
            weapons.add(give("minecraft:" + w, 1));
        }
        assertTrue(KitRules.check(weapons, Limits.GIVE_LIST).isEmpty());
        assertEquals("kit_cap_exceeded", KitRules.check(weapons, Limits.LIBRARY).get(0).code());
        weapons.add(give("minecraft:diamond_sword", 1));
        assertEquals("kit_cap_exceeded", KitRules.check(weapons, Limits.GIVE_LIST).get(0).code());

        var potions = List.of(potion("minecraft:potion", 16, "minecraft:healing"));
        assertTrue(KitRules.check(potions, Limits.GIVE_LIST).isEmpty());
        assertEquals("kit_cap_exceeded", KitRules.check(potions, Limits.LIBRARY).get(0).code());
        assertEquals("kit_cap_exceeded",
                KitRules.check(List.of(potion("minecraft:potion", 17, "minecraft:healing")),
                        Limits.GIVE_LIST).get(0).code());
    }

    @Test
    void aGiveListCountsEntriesNotInventorySlots() {
        // 36 entries of 1 food each is fine (36 entries); a 37th is refused.
        var gives = new ArrayList<GiveEntry>();
        for (int i = 0; i < 36; i++) gives.add(give("minecraft:cooked_beef", 1));
        assertTrue(KitRules.check(gives, Limits.GIVE_LIST).isEmpty());
        gives.add(give("minecraft:bread", 1));
        assertEquals("kit_cap_exceeded", KitRules.check(gives, Limits.GIVE_LIST).get(0).code());
    }

    @Test
    void nullListIsABadRequest() {
        assertEquals("bad_request", KitRules.check(null, Limits.GIVE_LIST).get(0).code());
    }

    @Test
    void aTotemAndAShieldAreOneEachPerEntry() {
        assertEquals("kit_cap_exceeded", firstCode(List.of(give("minecraft:totem_of_undying", 2))));
        assertEquals("kit_cap_exceeded", firstCode(List.of(
                give("minecraft:shield", 1), give("minecraft:shield", 1))));
    }

    @Test
    void checksRunInEntryOrderThenAggregates() {
        var issues = KitRules.check(List.of(
                give("minecraft:tnt", 1),
                give("minecraft:arrow", 64), give("minecraft:arrow", 64), give("minecraft:arrow", 64)),
                Limits.GIVE_LIST);
        assertEquals("item_not_allowed", issues.get(0).code());
        assertTrue(issues.stream().anyMatch(i -> i.code().equals("kit_cap_exceeded")));
    }

    @Test
    void rocketsAndPearlsAreCountedByTheirOwnCaps() {
        var ok = List.of(give("minecraft:elytra", 1), give("minecraft:firework_rocket", 64),
                give("minecraft:ender_pearl", 16), give("minecraft:wind_charge", 16));
        assertTrue(KitRules.check(ok, Limits.LIBRARY).isEmpty(), KitRules.check(ok, Limits.LIBRARY).toString());
        assertEquals("kit_cap_exceeded", firstCode(List.of(give("minecraft:ender_pearl", 17))));
        assertEquals("kit_cap_exceeded", firstCode(List.of(give("minecraft:firework_rocket", 65))));
        var twoStacks = List.of(give("minecraft:ender_pearl", 16), give("minecraft:ender_pearl", 8));
        assertFalse(KitRules.check(twoStacks, Limits.LIBRARY).isEmpty(), "more than 16 pearls in all");
        var charges = List.of(give("minecraft:wind_charge", 16), give("minecraft:ender_pearl", 16));
        assertTrue(KitRules.check(charges, Limits.LIBRARY).isEmpty(), "pearls no longer count as wind charges");
    }

    @Test
    void anElytraTakesTheChestSlotAndOnlyDurabilityEnchants() {
        var clash = List.of(give("minecraft:elytra", 1), give("minecraft:netherite_chestplate", 1));
        assertEquals("kit_cap_exceeded", firstCode(clash));
        var good = List.of(give("minecraft:elytra", 1, Map.of("minecraft:unbreaking", 3, "minecraft:mending", 1)));
        assertTrue(KitRules.check(good, Limits.LIBRARY).isEmpty());
        var bad = List.of(give("minecraft:elytra", 1, Map.of("minecraft:protection", 4)));
        assertFalse(KitRules.check(bad, Limits.LIBRARY).isEmpty());
        var lunge = List.of(give("minecraft:netherite_spear", 1, Map.of("minecraft:lunge", 3, "minecraft:sharpness", 5)));
        assertTrue(KitRules.check(lunge, Limits.LIBRARY).isEmpty());
    }
}
