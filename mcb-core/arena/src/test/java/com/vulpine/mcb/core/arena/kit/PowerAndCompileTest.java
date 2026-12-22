package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PowerAndCompileTest {
    static GiveEntry g(String item, int count) {
        return new GiveEntry("minecraft:" + item, count, Map.of(), null);
    }

    static GiveEntry g(String item, int count, String enchant, int level) {
        return new GiveEntry("minecraft:" + item, count, Map.of("minecraft:" + enchant, level), null);
    }

    static GiveEntry p(String item, int count, String potion) {
        return new GiveEntry("minecraft:" + item, count, Map.of(), "minecraft:" + potion);
    }

    static Kit builtin(String id) {
        return BuiltinKits.all().stream().filter(k -> k.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void builtinsAreTenInOrderAndAllLegalInTheLibrary() {
        assertEquals(List.of("fighter", "archer", "tank", "skirmisher", "aeronaut", "breacher", "diver", "blinker",
                        "lancer", "paladin"),
                BuiltinKits.all().stream().map(Kit::id).toList());
        for (var kit : BuiltinKits.all()) {
            assertTrue(KitRules.check(kit.items(), Limits.LIBRARY).isEmpty(), kit.id());
            assertFalse(kit.description().isBlank());
        }
        assertEquals("Fighter", builtin("fighter").name());
        assertTrue(BuiltinKits.isBuiltin("tank"));
        assertFalse(BuiltinKits.isBuiltin("mine"));
    }

    private static boolean carries(String kit, String item) {
        return builtin(kit).items().stream().anyMatch(e -> e.item().equals("minecraft:" + item));
    }

    private static Map<String, Integer> enchantsOf(String kit, String item) {
        return builtin(kit).items().stream().filter(e -> e.item().equals("minecraft:" + item)).findFirst()
                .orElseThrow().enchantments();
    }

    @Test
    void theMoveKitsCarryWhatTheBotsMovesNeed() {
        // aeronaut: wings and rockets, no chestplate (the wings are the chest slot)
        assertTrue(carries("aeronaut", "elytra") && carries("aeronaut", "firework_rocket"));
        assertFalse(builtin("aeronaut").items().stream().anyMatch(e -> e.item().endsWith("_chestplate")));
        // the dive smash needs a mace and a water bucket to land in; the glide escape needs wind charges
        assertTrue(carries("aeronaut", "mace") && carries("aeronaut", "water_bucket") && carries("aeronaut", "wind_charge"));
        // breacher: a mace with a wind charge to launch from
        assertTrue(carries("breacher", "mace") && carries("breacher", "wind_charge"));
        assertTrue(enchantsOf("breacher", "mace").containsKey("minecraft:density"));
        // diver: a Riptide trident (Riptide and Loyalty never share a trident)
        assertTrue(enchantsOf("diver", "trident").containsKey("minecraft:riptide"));
        assertFalse(enchantsOf("diver", "trident").containsKey("minecraft:loyalty"));
        // and a mace plus a bucket, so the launch can end in a smash
        assertTrue(carries("diver", "mace") && carries("diver", "water_bucket"));
        // blinker: pearls to blink with
        assertTrue(carries("blinker", "ender_pearl"));
        // lancer: a spear with Lunge
        assertTrue(enchantsOf("lancer", "diamond_spear").containsKey("minecraft:lunge"));
    }

    @Test
    void thePaladinIsTheEnchantedSetAndEveryArmorPieceIsEnchanted() {
        for (var piece : List.of("helmet", "chestplate", "leggings", "boots")) {
            var enchants = enchantsOf("paladin", "diamond_" + piece);
            assertEquals(4, enchants.get("minecraft:protection"), piece);
            assertTrue(enchants.containsKey("minecraft:unbreaking") && enchants.containsKey("minecraft:mending"), piece);
        }
        assertEquals(5, enchantsOf("paladin", "diamond_sword").get("minecraft:sharpness"));
    }

    @Test
    void builtinPowerTiers() {
        assertEquals("Balanced", PowerScore.of(builtin("fighter").items()).tier());
        assertEquals("Balanced", PowerScore.of(builtin("archer").items()).tier());
        assertTrue(List.of("Balanced", "Heavy").contains(PowerScore.of(builtin("tank").items()).tier()));
        assertTrue(PowerScore.of(builtin("fighter").items()).botNotes().isEmpty());
    }

    @Test
    void breakdownReadsThePowerPointsAndTheTiersCut() {
        var copper = PowerScore.of(List.of(g("copper_sword", 1), g("copper_chestplate", 1)));
        assertEquals(10, copper.breakdown().get("melee"));
        assertEquals(7, copper.breakdown().get("armor"));
        assertEquals("Starter", copper.tier());
        var champion = PowerScore.of(List.of(
                g("netherite_sword", 1, "sharpness", 5), g("netherite_axe", 1), g("trident", 1), g("mace", 1),
                g("netherite_helmet", 1, "protection", 4), g("netherite_chestplate", 1, "protection", 4),
                g("netherite_leggings", 1, "protection", 4), g("netherite_boots", 1, "protection", 4),
                g("shield", 1), g("totem_of_undying", 1)));
        assertEquals("Champion", champion.tier());
        assertTrue(champion.score() >= 125);
        assertEquals(champion.score(), champion.breakdown().values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void secondaryWeaponsCountAQuarterWithBankersRounding() {
        // copper 10 * .25 = 2.5 rounds to 2 (banker's rounding, as Python's round did)
        var two = PowerScore.of(List.of(g("netherite_sword", 1), g("copper_axe", 1)));
        assertEquals(20, two.breakdown().get("melee"));
        var three = PowerScore.of(List.of(g("netherite_sword", 1), g("copper_axe", 1), g("stone_sword", 1)));
        assertEquals(18 + 2 + 2, three.breakdown().get("melee")); // 2.5 -> 2 and 2.25 -> 2
    }

    @Test
    void rangedWithoutArrowsIsDiscountedUnlessInfinity() {
        assertEquals(4, PowerScore.of(List.of(g("bow", 1))).breakdown().get("ranged"));
        assertEquals(13, PowerScore.of(List.of(g("bow", 1), g("arrow", 32))).breakdown().get("ranged"));
        assertEquals(15, PowerScore.of(List.of(g("bow", 1), g("spectral_arrow", 32))).breakdown().get("ranged"));
        // infinity bow has no arrow penalty (11 + 2) and its enchantment is scored in "enchantments"
        var inf = PowerScore.of(List.of(g("bow", 1, "infinity", 1)));
        assertEquals(13, inf.breakdown().get("ranged"));
        assertEquals(3, inf.breakdown().get("enchantments"));
    }

    @Test
    void consumablesFollowFoodGoldenApplesAndPotions() {
        assertEquals(3, PowerScore.of(List.of(g("cooked_beef", 16))).breakdown().get("consumables"));
        assertEquals(2, PowerScore.of(List.of(g("cooked_beef", 8))).breakdown().get("consumables"));
        // 17 food caps the food points at 3, and the golden carrot adds 1
        assertEquals(4, PowerScore.of(List.of(g("cooked_beef", 16), g("golden_carrot", 1)))
                .breakdown().get("consumables"));
        assertEquals(6, PowerScore.of(List.of(g("golden_apple", 2))).breakdown().get("consumables"));
        assertEquals(3 + 4,
                PowerScore.of(List.of(p("potion", 1, "swiftness"), p("splash_potion", 1, "strong_healing")))
                        .breakdown().get("consumables"));
        assertEquals(4, PowerScore.of(List.of(p("potion", 1, "turtle_master"))).breakdown().get("consumables"));
    }

    @Test
    void botNotesMentionWhatBotsCannotDo() {
        assertTrue(PowerScore.of(List.of(g("crossbow", 1))).botNotes().stream().anyMatch(n -> n.contains("crossbow")));
        assertTrue(PowerScore.of(List.of(g("mace", 1))).botNotes().stream().anyMatch(n -> n.contains("mace")));
        assertTrue(PowerScore.of(List.of(g("totem_of_undying", 1))).botNotes().stream().anyMatch(n -> n.contains("otem")));
        assertTrue(PowerScore.of(List.of(p("lingering_potion", 1, "healing"))).botNotes().stream()
                .anyMatch(n -> n.contains("lingering")));
        assertTrue(PowerScore.of(List.of(g("bow", 1))).botNotes().stream().anyMatch(n -> n.contains("arrow")));
        assertTrue(PowerScore.of(List.of(g("iron_sword", 1))).botNotes().stream().anyMatch(n -> n.contains("food")));
        assertFalse(PowerScore.of(List.of(g("bow", 1, "infinity", 1), g("cooked_beef", 8))).botNotes().stream()
                .anyMatch(n -> n.contains("arrow")));
    }

    @Test
    void theMaceNotesSayWhatTheWindChargesAreFor() {
        var opener = PowerScore.of(List.of(g("mace", 1), g("iron_axe", 1), g("wind_charge", 8)));
        assertTrue(opener.botNotes().stream().anyMatch(n -> n.contains("smash on a wind-charge launch")));
        assertEquals(PowerScore.of(List.of(g("mace", 1), g("iron_axe", 1))).score(), opener.score());
        assertTrue(PowerScore.of(List.of(g("mace", 1))).botNotes().stream().anyMatch(n -> n.contains("add wind charges")));
        assertTrue(PowerScore.of(List.of(g("iron_sword", 1), g("wind_charge", 4))).botNotes().stream()
                .anyMatch(n -> n.contains("only thrown by bots carrying a mace")));
    }

    @Test
    void aGiveListKeepsTheWindChargeCapAndARolePresetIsAuthored() {
        var many = List.of(g("wind_charge", 16), g("wind_charge", 1));
        assertFalse(KitRules.check(many, Limits.GIVE_LIST).isEmpty());
        assertTrue(KitRules.check(List.of(g("wind_charge", 16)), Limits.GIVE_LIST).isEmpty());
        assertTrue(KitRules.check(List.of(g("wind_charge", 64)), Limits.ROLE_PRESET).isEmpty());
    }

    @Test
    void compileSplitsEntriesByMaxStackAndKeepsEnchantsAndPotions() {
        var out = KitCompiler.compile(List.of(g("arrow", 128), g("cooked_beef", 16), p("splash_potion", 3, "healing"),
                g("iron_sword", 1, "sharpness", 2)));
        assertEquals(64, out.get(0).count());
        assertEquals(64, out.get(1).count());
        assertEquals("minecraft:cooked_beef", out.get(2).item());
        assertEquals(3, out.stream().filter(e -> e.item().equals("minecraft:splash_potion")).count());
        assertTrue(out.stream().filter(e -> e.item().equals("minecraft:splash_potion"))
                .allMatch(e -> e.count() == 1 && "minecraft:healing".equals(e.potion())));
        assertEquals(Map.of("minecraft:sharpness", 2), out.get(out.size() - 1).enchantments());
        assertEquals(2 + 1 + 3 + 1, out.size());
    }

    @Test
    void compiledBuiltinsPassTheGiveListProfile() {
        for (var kit : BuiltinKits.all()) {
            var out = KitCompiler.compile(kit.items());
            assertTrue(KitRules.check(out, Limits.GIVE_LIST).isEmpty(), kit.id() + " " + KitRules.check(out, Limits.GIVE_LIST));
        }
    }

    @Test
    void giveEntryNormalizesItsEnchantmentsSortedAndImmutable() {
        var entry = new GiveEntry("minecraft:bow", 1, Map.of("minecraft:punch", 1, "minecraft:power", 2), null);
        assertEquals(List.of("minecraft:power", "minecraft:punch"), List.copyOf(entry.enchantments().keySet()));
        assertEquals(Map.of(), new GiveEntry("minecraft:bow", 1, null, null).enchantments());
    }
}
