package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

class CatalogTest {
    @Test
    void theCatalogKnowsTheCombatItemsAndNothingElse() {
        assertEquals(10, Catalog.item("minecraft:copper_sword").powerPoints());
        assertEquals(18, Catalog.item("minecraft:netherite_spear").powerPoints());
        assertEquals("melee", Catalog.item("minecraft:mace").group());
        assertEquals("ranged", Catalog.item("minecraft:crossbow").group());
        assertEquals(5, Catalog.item("minecraft:turtle_helmet").powerPoints());
        assertEquals("helmet", Catalog.item("minecraft:turtle_helmet").category());
        assertEquals(13, Catalog.item("minecraft:netherite_chestplate").powerPoints());
        assertEquals("Turtle Shell", Catalog.item("minecraft:turtle_helmet").label());
        assertEquals("Iron Sword", Catalog.item("minecraft:iron_sword").label());
        assertTrue(Catalog.item("minecraft:tipped_arrow").requiresPotion());
        assertEquals(1, Catalog.item("minecraft:splash_potion").maxStack());
        assertEquals(64, Catalog.item("minecraft:arrow").maxStack());
        assertFalse(Catalog.item("minecraft:totem_of_undying").damageable());
        assertTrue(Catalog.item("minecraft:shield").damageable());
        var charge = Catalog.item("minecraft:wind_charge");
        assertEquals("utility", charge.group());
        assertEquals("utility", charge.slot());
        assertEquals(64, charge.maxStack());
        assertEquals(0, charge.powerPoints());
        assertNull(Catalog.item("minecraft:enchanted_golden_apple"));
        assertNull(Catalog.item("minecraft:diamond_pickaxe"));
        assertNull(Catalog.item(null));
    }

    @Test
    void thereAreThirtyOneCombatPotionsInADeclaredOrder() {
        assertEquals(31, Catalog.potions().size());
        assertEquals("minecraft:healing", Catalog.potions().get(0));
        assertEquals("minecraft:long_slow_falling", Catalog.potions().get(30));
        assertTrue(Catalog.isPotion("minecraft:turtle_master"));
        assertFalse(Catalog.isPotion("minecraft:invisibility"));
        assertFalse(Catalog.isPotion("strong_healing"));
        assertFalse(Catalog.isPotion(null));
    }

    @Test
    void enchantmentsCarryLevelsCategoriesAndConflicts() {
        var sharp = Catalog.enchant("minecraft:sharpness");
        assertEquals(5, sharp.maxLevel());
        assertEquals(3, sharp.powerPerLevel());
        assertTrue(sharp.categories().contains("sword"));
        assertTrue(sharp.categories().contains("spear"), "vanilla 1.21.11 spears take sharpness");
        assertFalse(sharp.categories().contains("bow"));
        assertTrue(sharp.conflicts().contains("minecraft:smite"));
        assertFalse(sharp.conflicts().contains("minecraft:sharpness"));
        var smite = Catalog.enchant("minecraft:smite");
        assertTrue(smite.conflicts().containsAll(
                java.util.Set.of("minecraft:sharpness", "minecraft:bane_of_arthropods",
                        "minecraft:density", "minecraft:breach")));
        assertTrue(Catalog.enchant("minecraft:riptide").conflicts().containsAll(
                java.util.Set.of("minecraft:loyalty", "minecraft:channeling")));
        assertTrue(Catalog.enchant("minecraft:unbreaking").categories().contains("spear"));
        assertNull(Catalog.enchant("minecraft:super_crit"));
        assertNull(Catalog.enchant(null));
        assertEquals(35, Catalog.enchantments().size());
    }

    @Test
    void theCatalogExportsEverythingTheBuilderNeeds() {
        JsonObject meta = KitJson.catalog();
        assertEquals(1, meta.get("schema").getAsInt());
        assertEquals(5, meta.getAsJsonArray("kit_modes").size());
        assertEquals("random", meta.get("random_sentinel").getAsString());
        var caps = meta.getAsJsonObject("caps");
        assertEquals(36, caps.get("max_give").getAsInt());
        assertEquals(4, caps.get("max_enchantments_per_item").getAsInt());
        assertEquals(4, caps.get("max_weapons").getAsInt());
        assertEquals(128, caps.get("max_arrows").getAsInt());
        assertEquals(64, caps.get("max_food").getAsInt());
        assertEquals(8, caps.get("max_golden_apples").getAsInt());
        assertEquals(6, caps.get("max_potions").getAsInt());
        assertEquals(16, caps.get("max_wind_charges").getAsInt());
        assertEquals(64, caps.get("max_firework_rockets").getAsInt());
        assertEquals(16, caps.get("max_ender_pearls").getAsInt());
        assertEquals(40, caps.get("max_name_len").getAsInt());
        assertEquals(200, caps.get("max_description_len").getAsInt());
        var ids = new java.util.HashSet<String>();
        meta.getAsJsonArray("items").forEach(e -> ids.add(e.getAsJsonObject().get("id").getAsString()));
        assertTrue(ids.contains("minecraft:iron_sword"));
        assertTrue(ids.contains("minecraft:mace"));
        assertTrue(ids.contains("minecraft:turtle_helmet"));
        assertFalse(ids.contains("minecraft:enchanted_golden_apple"));
        var first = meta.getAsJsonArray("items").get(0).getAsJsonObject();
        for (var key : new String[] {"id", "label", "category", "group", "slot", "max_stack", "damageable",
                "requires_potion", "power_points"}) {
            assertNotNull(first.get(key), key);
        }
        assertEquals(31, meta.getAsJsonArray("potions").size());
        var sharpness = meta.getAsJsonArray("enchantments").asList().stream()
                .map(e -> e.getAsJsonObject())
                .filter(o -> o.get("id").getAsString().equals("minecraft:sharpness"))
                .findFirst().orElseThrow();
        assertEquals(5, sharpness.get("max_level").getAsInt());
        assertTrue(sharpness.getAsJsonArray("conflicts").toString().contains("minecraft:smite"));
        var tiers = meta.getAsJsonArray("tiers");
        assertEquals(4, tiers.size());
        assertEquals(44, tiers.get(0).getAsJsonObject().get("max_score").getAsInt());
        assertTrue(tiers.get(3).getAsJsonObject().get("max_score").isJsonNull());
    }

    @Test
    void theCatalogIsReadOnly() {
        assertThrows(UnsupportedOperationException.class, () -> Catalog.potions().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> Catalog.items().clear());
        assertThrows(UnsupportedOperationException.class, () -> Catalog.enchantments().clear());
    }

    @Test
    void theMovesTheBotsAlreadyHaveAreCarriableGear() {
        var elytra = Catalog.item("minecraft:elytra");
        assertEquals("armor", elytra.group());
        assertEquals("chestplate", elytra.slot());
        assertTrue(elytra.damageable());
        assertEquals("firework_rocket", Catalog.item("minecraft:firework_rocket").category());
        assertEquals(64, Catalog.item("minecraft:firework_rocket").maxStack());
        assertEquals("utility", Catalog.item("minecraft:ender_pearl").group());
        assertEquals(16, Catalog.item("minecraft:ender_pearl").maxStack());
        var lunge = Catalog.enchant("minecraft:lunge");
        assertEquals(3, lunge.maxLevel());
        assertTrue(lunge.categories().contains("spear"));
        assertTrue(Catalog.enchant("minecraft:mending").categories().contains("elytra"));
        assertTrue(Catalog.enchant("minecraft:unbreaking").categories().contains("elytra"));
        assertFalse(Catalog.enchant("minecraft:protection").categories().contains("elytra"));
    }
}
