package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class KitValidatorTest {
    static String kitJson(String items) {
        return "{\"name\":\"Custom Duelist\",\"description\":\"Minimal valid test kit\",\"items\":" + items + "}";
    }

    static String withItem(String item) {
        return kitJson("[" + item + "]");
    }

    static KitValidator.Result validate(String json) {
        return KitValidator.validate(JsonParser.parseString(json));
    }

    static void assertLegal(String json) {
        var result = validate(json);
        assertTrue(result.ok(), () -> "expected legal but: " + result.issues());
    }

    static void assertIllegal(String json) {
        var result = validate(json);
        assertFalse(result.ok(), "expected the kit to be refused: " + json);
        assertNull(result.kit());
        assertThrows(KitValidationError.class, () -> KitValidator.validateOrThrow(JsonParser.parseString(json)));
    }

    static String sword(String extra) {
        return "{\"item\":\"minecraft:iron_sword\",\"count\":1" + extra + "}";
    }

    @Test
    void aSlotOrganizedSpecIsFlattenedAndNormalized() {
        var result = validate("""
                {"name":"  Slot Kit ","description":"Built via slots","slots":{
                  "primary":{"item":"minecraft:diamond_sword","count":1,"enchantments":{"minecraft:sharpness":3}},
                  "secondary":{"item":"minecraft:bow","count":1},
                  "helmet":{"item":"minecraft:turtle_helmet","count":1},
                  "chestplate":{"item":"minecraft:iron_chestplate","count":1},
                  "leggings":{"item":"minecraft:iron_leggings","count":1},
                  "boots":{"item":"minecraft:iron_boots","count":1,"enchantments":{"minecraft:depth_strider":2}},
                  "offhand":{"item":"minecraft:shield","count":1},
                  "ammo":[{"item":"minecraft:spectral_arrow","count":32}],
                  "food":[{"item":"minecraft:golden_carrot","count":16},{"item":"minecraft:golden_apple","count":2}],
                  "potions":[{"item":"minecraft:lingering_potion","count":1,"potion":"minecraft:strong_healing"}],
                  "utility":[{"item":"minecraft:wind_charge","count":8}]}}
                """);
        assertTrue(result.ok(), () -> result.issues().toString());
        assertEquals("Slot Kit", result.kit().name());
        assertEquals(12, result.kit().items().size());
        assertEquals("minecraft:diamond_sword", result.kit().items().get(0).item());
        assertNull(result.kit().id());
    }

    @Test
    void anExplicitIdIsKeptWhenItIsASlug() {
        var result = validate("{\"id\":\"my-kit_2\",\"name\":\"X\",\"items\":[" + sword("") + "]}");
        assertEquals("my-kit_2", result.kit().id());
        assertEquals("", result.kit().description());
    }

    @Test
    void itemsXorSlotsAndNeverEmpty() {
        assertIllegal("{\"name\":\"Both\",\"items\":[" + sword("") + "],\"slots\":{\"primary\":" + sword("") + "}}");
        assertIllegal("{\"name\":\"Neither\"}");
        assertIllegal("{\"name\":\"Empty\",\"items\":[]}");
        assertIllegal("{\"name\":\"Bad Items Type\",\"items\":\"nope\"}");
        assertIllegal("{\"name\":\"Bad Entry\",\"items\":[\"not-a-dict\"]}");
        assertIllegal("{\"name\":\"Bad Slots\",\"slots\":\"nope\"}");
        assertIllegal("{\"name\":\"Bad Slot Entry\",\"slots\":{\"primary\":123}}");
        assertIllegal("{\"name\":\"Bad Slot\",\"slots\":{\"creative_tab\":" + sword("") + "}}");
        assertThrows(KitValidationError.class, () -> KitValidator.validateOrThrow(JsonParser.parseString("\"not-a-dict\"")));
        assertIllegal("[1]");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"nbt\":\"{Damage:0}\"",
            "\"components\":{\"minecraft:damage\":5000000}",
            "\"attribute_modifiers\":[{\"id\":\"attack_damage\",\"amount\":9999}]",
            "\"command\":\"/give @p diamond_sword 1\"",
            "\"unknown_top_level\":true"})
    void rawNbtComponentsAndCommandsAtTheTopAreRefused(String extra) {
        assertIllegal("{\"name\":\"X\",\"items\":[" + sword("") + "]," + extra + "}");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            ",\"nbt\":\"{Enchantments:[{id:'sharpness',lvl:255}]}\"",
            ",\"components\":{\"minecraft:attribute_modifiers\":[]}",
            ",\"attribute_modifiers\":[{\"amount\":999}]",
            ",\"tag\":\"{}\"",
            ",\"command\":\"/effect give @s strength 999 255\""})
    void rawNbtOnAnItemIsRefused(String extra) {
        assertIllegal(withItem(sword(extra)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "minecraft:enchanted_golden_apple", "minecraft:lava_bucket", "minecraft:water_bucket",
            "minecraft:flint_and_steel", "minecraft:fire_charge", "minecraft:tnt", "minecraft:end_crystal",
            "minecraft:ender_pearl", "minecraft:chorus_fruit", "minecraft:command_block", "minecraft:bedrock",
            "minecraft:barrier", "minecraft:diamond_pickaxe", "iron_sword", "/give @s diamond_sword"})
    void griefEscapeAndCreativeItemsAreNotInTheCatalog(String item) {
        assertIllegal(withItem("{\"item\":\"" + item + "\",\"count\":1}"));
    }

    @Test
    void namesIdsDescriptionsAndCounts() {
        assertIllegal("{\"name\":\"\",\"items\":[" + sword("") + "]}");
        assertIllegal("{\"items\":[" + sword("") + "]}");
        assertIllegal("{\"name\":7,\"items\":[" + sword("") + "]}");
        assertIllegal("{\"name\":\"" + "A".repeat(80) + "\",\"items\":[" + sword("") + "]}");
        assertIllegal("{\"name\":\"/give @p sword\",\"items\":[" + sword("") + "]}");
        assertIllegal("{\"name\":\"Tab\\tName\",\"items\":[" + sword("") + "]}");
        assertIllegal("{\"id\":\"BAD ID!\",\"name\":\"X\",\"items\":[" + sword("") + "]}");
        assertIllegal("{\"id\":5,\"name\":\"X\",\"items\":[" + sword("") + "]}");
        assertIllegal("{\"name\":\"X\",\"description\":\"" + "x".repeat(300) + "\",\"items\":[" + sword("") + "]}");
        assertIllegal("{\"name\":\"X\",\"description\":5,\"items\":[" + sword("") + "]}");
        assertIllegal("{\"name\":\"X\",\"description\":\"a\\u0001b\",\"items\":[" + sword("") + "]}");
        for (var bad : new String[] {"0", "-1", "true", "1.5", "\"1\"", "null"}) {
            assertIllegal(withItem("{\"item\":\"minecraft:iron_sword\",\"count\":" + bad + "}"));
        }
        assertIllegal(withItem("{\"count\":1}"));
        assertLegal("{\"name\":\"X\",\"description\":null,\"items\":[" + sword("") + "]}");
    }

    static Stream<Arguments> libraryCaps() {
        var four = "{\"item\":\"minecraft:iron_sword\",\"count\":1},{\"item\":\"minecraft:iron_axe\",\"count\":1},"
                + "{\"item\":\"minecraft:bow\",\"count\":1},{\"item\":\"minecraft:trident\",\"count\":1}";
        String splash4 = "{\"item\":\"minecraft:splash_potion\",\"count\":4,\"potion\":\"minecraft:strong_healing\"}";
        return Stream.of(
                Arguments.of("four weapons", "[" + four + "]", true),
                Arguments.of("five weapons", "[" + four + ",{\"item\":\"minecraft:mace\",\"count\":1}]", false),
                Arguments.of("a sword twice over", "[{\"item\":\"minecraft:iron_sword\",\"count\":2}]", false),
                Arguments.of("two helmets", "[{\"item\":\"minecraft:iron_helmet\",\"count\":1},"
                        + "{\"item\":\"minecraft:turtle_helmet\",\"count\":1}]", false),
                Arguments.of("a shield and a totem", "[{\"item\":\"minecraft:shield\",\"count\":1},"
                        + "{\"item\":\"minecraft:totem_of_undying\",\"count\":1}]", true),
                Arguments.of("two shields in one entry", "[{\"item\":\"minecraft:shield\",\"count\":2}]", false),
                Arguments.of("two totem entries", "[{\"item\":\"minecraft:totem_of_undying\",\"count\":1},"
                        + "{\"item\":\"minecraft:totem_of_undying\",\"count\":1}]", false),
                Arguments.of("128 arrows over two entries", "[{\"item\":\"minecraft:arrow\",\"count\":64},"
                        + "{\"item\":\"minecraft:spectral_arrow\",\"count\":64}]", true),
                Arguments.of("129 arrows", "[{\"item\":\"minecraft:arrow\",\"count\":64},"
                        + "{\"item\":\"minecraft:spectral_arrow\",\"count\":65}]", false),
                Arguments.of("128 arrows in one entry", "[{\"item\":\"minecraft:arrow\",\"count\":128}]", true),
                Arguments.of("129 arrows in one entry", "[{\"item\":\"minecraft:arrow\",\"count\":129}]", false),
                Arguments.of("64 food", "[{\"item\":\"minecraft:cooked_beef\",\"count\":32},"
                        + "{\"item\":\"minecraft:golden_carrot\",\"count\":32}]", true),
                Arguments.of("65 food", "[{\"item\":\"minecraft:cooked_beef\",\"count\":40},"
                        + "{\"item\":\"minecraft:bread\",\"count\":25}]", false),
                Arguments.of("65 food in one entry", "[{\"item\":\"minecraft:bread\",\"count\":65}]", false),
                Arguments.of("8 golden apples", "[{\"item\":\"minecraft:golden_apple\",\"count\":8}]", true),
                Arguments.of("9 golden apples", "[{\"item\":\"minecraft:golden_apple\",\"count\":9}]", false),
                Arguments.of("6 potions", "[" + splash4 + ",{\"item\":\"minecraft:potion\",\"count\":2,"
                        + "\"potion\":\"minecraft:swiftness\"}]", true),
                Arguments.of("7 potions", "[" + splash4 + ",{\"item\":\"minecraft:potion\",\"count\":3,"
                        + "\"potion\":\"minecraft:swiftness\"}]", false),
                Arguments.of("7 potions in one entry", "[{\"item\":\"minecraft:potion\",\"count\":7,"
                        + "\"potion\":\"minecraft:swiftness\"}]", false),
                Arguments.of("mace, axe and 8 wind charges", "[{\"item\":\"minecraft:mace\",\"count\":1},"
                        + "{\"item\":\"minecraft:iron_axe\",\"count\":1},"
                        + "{\"item\":\"minecraft:wind_charge\",\"count\":8}]", true),
                Arguments.of("16 wind charges", "[{\"item\":\"minecraft:wind_charge\",\"count\":16}]", true),
                Arguments.of("17 wind charges in one entry", "[{\"item\":\"minecraft:wind_charge\",\"count\":17}]", false),
                Arguments.of("17 wind charges over two entries", "[{\"item\":\"minecraft:wind_charge\",\"count\":16},"
                        + "{\"item\":\"minecraft:wind_charge\",\"count\":1}]", false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("libraryCaps")
    void aLibraryKitKeepsTheLibraryCaps(String name, String items, boolean legal) {
        if (legal) assertLegal(kitJson(items)); else assertIllegal(kitJson(items));
    }

    @Test
    void aLibraryKitHoldsAtMostThirtySixEntriesAndInventorySlots() {
        var entries = String.join(",", java.util.Collections.nCopies(37, "{\"item\":\"minecraft:cooked_beef\",\"count\":1}"));
        assertIllegal(kitJson("[" + entries + "]"));
        // 6 potions (one slot each) + 1 helmet... = within 36; 36 entries of beef would be 36 slots but 36 food
        var thirtySix = String.join(",", java.util.Collections.nCopies(36, "{\"item\":\"minecraft:cooked_beef\",\"count\":1}"));
        assertLegal(kitJson("[" + thirtySix + "]"));
        // the compiled kit would take 37 slots: 36 entries of food plus a potion needing its own slot is over
        var slots = String.join(",", java.util.Collections.nCopies(35, "{\"item\":\"minecraft:cooked_beef\",\"count\":1}"));
        assertIllegal(kitJson("[" + slots + ",{\"item\":\"minecraft:potion\",\"count\":2,\"potion\":\"minecraft:healing\"}]"));
    }

    @Test
    void potionRulesAndTheAllowlist() {
        for (var pid : new String[] {"minecraft:strong_healing", "minecraft:turtle_master", "minecraft:slow_falling"}) {
            assertLegal(withItem("{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":\"" + pid + "\"}"));
            assertLegal(withItem("{\"item\":\"minecraft:tipped_arrow\",\"count\":16,\"potion\":\"" + pid + "\"}"));
        }
        assertIllegal(withItem("{\"item\":\"minecraft:splash_potion\",\"count\":1}"));
        assertIllegal(withItem("{\"item\":\"minecraft:tipped_arrow\",\"count\":16}"));
        for (var bad : new String[] {"minecraft:invisibility", "minecraft:water", "minecraft:luck", "strong_healing"}) {
            assertIllegal(withItem("{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":\"" + bad + "\"}"));
        }
        assertIllegal(withItem("{\"item\":\"minecraft:potion\",\"count\":1,\"potion\":5}"));
        assertIllegal(withItem(sword(",\"potion\":\"minecraft:healing\"")));
    }

    static Stream<Arguments> legalEnchantments() {
        return Stream.of(
                Arguments.of("minecraft:netherite_sword", "{\"minecraft:sharpness\":5,\"minecraft:knockback\":2,"
                        + "\"minecraft:fire_aspect\":2,\"minecraft:sweeping_edge\":3}"),
                Arguments.of("minecraft:diamond_axe", "{\"minecraft:sharpness\":5,\"minecraft:unbreaking\":3}"),
                Arguments.of("minecraft:iron_spear", "{\"minecraft:unbreaking\":3,\"minecraft:mending\":1}"),
                // vanilla 1.21.11: a spear takes the sharp-weapon enchantments (the shipped raid presets rely on it)
                Arguments.of("minecraft:netherite_spear", "{\"minecraft:sharpness\":5,\"minecraft:knockback\":2,"
                        + "\"minecraft:fire_aspect\":2,\"minecraft:unbreaking\":3}"),
                Arguments.of("minecraft:iron_spear", "{\"minecraft:smite\":5}"),
                Arguments.of("minecraft:iron_spear", "{\"minecraft:bane_of_arthropods\":5}"),
                Arguments.of("minecraft:bow", "{\"minecraft:power\":5,\"minecraft:punch\":2,\"minecraft:flame\":1,"
                        + "\"minecraft:infinity\":1}"),
                Arguments.of("minecraft:crossbow", "{\"minecraft:quick_charge\":3,\"minecraft:multishot\":1,"
                        + "\"minecraft:unbreaking\":3}"),
                Arguments.of("minecraft:crossbow", "{\"minecraft:piercing\":4,\"minecraft:mending\":1}"),
                Arguments.of("minecraft:trident", "{\"minecraft:loyalty\":3,\"minecraft:impaling\":5,"
                        + "\"minecraft:channeling\":1}"),
                Arguments.of("minecraft:trident", "{\"minecraft:riptide\":3,\"minecraft:unbreaking\":3}"),
                Arguments.of("minecraft:mace", "{\"minecraft:density\":5,\"minecraft:wind_burst\":3,"
                        + "\"minecraft:unbreaking\":3}"),
                Arguments.of("minecraft:mace", "{\"minecraft:breach\":4,\"minecraft:mending\":1}"),
                Arguments.of("minecraft:diamond_helmet", "{\"minecraft:protection\":4,\"minecraft:thorns\":3,"
                        + "\"minecraft:unbreaking\":3}"),
                Arguments.of("minecraft:diamond_boots", "{\"minecraft:feather_falling\":4,"
                        + "\"minecraft:depth_strider\":3,\"minecraft:soul_speed\":3,\"minecraft:protection\":4}"),
                Arguments.of("minecraft:shield", "{\"minecraft:unbreaking\":3,\"minecraft:mending\":1}"));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("legalEnchantments")
    void enchantmentsThatBelongOnTheItemAreLegal(String item, String enchantments) {
        assertLegal(withItem("{\"item\":\"" + item + "\",\"count\":1,\"enchantments\":" + enchantments + "}"));
    }

    static Stream<Arguments> wrongEnchantments() {
        return Stream.of(
                Arguments.of("minecraft:bow", "minecraft:sharpness"),
                Arguments.of("minecraft:iron_axe", "minecraft:knockback"),
                Arguments.of("minecraft:iron_axe", "minecraft:fire_aspect"),
                Arguments.of("minecraft:iron_axe", "minecraft:sweeping_edge"),
                Arguments.of("minecraft:iron_sword", "minecraft:power"),
                Arguments.of("minecraft:crossbow", "minecraft:infinity"),
                Arguments.of("minecraft:bow", "minecraft:quick_charge"),
                Arguments.of("minecraft:iron_sword", "minecraft:loyalty"),
                Arguments.of("minecraft:iron_sword", "minecraft:density"),
                Arguments.of("minecraft:diamond_helmet", "minecraft:feather_falling"),
                Arguments.of("minecraft:diamond_chestplate", "minecraft:depth_strider"),
                Arguments.of("minecraft:diamond_leggings", "minecraft:soul_speed"),
                Arguments.of("minecraft:iron_sword", "minecraft:protection"),
                Arguments.of("minecraft:cooked_beef", "minecraft:unbreaking"),
                Arguments.of("minecraft:totem_of_undying", "minecraft:mending"),
                Arguments.of("minecraft:iron_spear", "minecraft:sweeping_edge"),
                Arguments.of("minecraft:iron_spear", "minecraft:power"),
                Arguments.of("minecraft:diamond_sword", "minecraft:super_crit"));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("wrongEnchantments")
    void enchantmentsThatDoNotBelongAreRefused(String item, String enchantment) {
        assertIllegal(withItem("{\"item\":\"" + item + "\",\"count\":1,\"enchantments\":{\"" + enchantment + "\":1}}"));
    }

    static Stream<Arguments> badLevels() {
        return Stream.of(
                Arguments.of("minecraft:diamond_sword", "minecraft:sharpness", "6"),
                Arguments.of("minecraft:diamond_sword", "minecraft:sharpness", "100"),
                Arguments.of("minecraft:diamond_sword", "minecraft:sharpness", "0"),
                Arguments.of("minecraft:diamond_sword", "minecraft:sharpness", "-1"),
                Arguments.of("minecraft:diamond_sword", "minecraft:sharpness", "true"),
                Arguments.of("minecraft:diamond_sword", "minecraft:sharpness", "2.5"),
                Arguments.of("minecraft:bow", "minecraft:flame", "2"),
                Arguments.of("minecraft:bow", "minecraft:punch", "3"),
                Arguments.of("minecraft:crossbow", "minecraft:multishot", "2"),
                Arguments.of("minecraft:diamond_chestplate", "minecraft:protection", "5"),
                Arguments.of("minecraft:shield", "minecraft:unbreaking", "4"),
                Arguments.of("minecraft:mace", "minecraft:breach", "5"),
                Arguments.of("minecraft:trident", "minecraft:loyalty", "4"));
    }

    @ParameterizedTest(name = "{1} {2}")
    @MethodSource("badLevels")
    void enchantmentLevelsStayInsideVanillaRange(String item, String enchantment, String level) {
        assertIllegal(withItem("{\"item\":\"" + item + "\",\"count\":1,\"enchantments\":{\"" + enchantment + "\":"
                + level + "}}"));
    }

    static Stream<Arguments> conflicts() {
        return Stream.of(
                Arguments.of("minecraft:diamond_sword", "{\"minecraft:sharpness\":3,\"minecraft:smite\":3}"),
                Arguments.of("minecraft:diamond_sword", "{\"minecraft:sharpness\":2,\"minecraft:bane_of_arthropods\":2}"),
                Arguments.of("minecraft:mace", "{\"minecraft:density\":3,\"minecraft:breach\":2}"),
                Arguments.of("minecraft:mace", "{\"minecraft:density\":3,\"minecraft:smite\":2}"),
                Arguments.of("minecraft:diamond_chestplate", "{\"minecraft:protection\":2,\"minecraft:fire_protection\":2}"),
                Arguments.of("minecraft:diamond_chestplate",
                        "{\"minecraft:blast_protection\":2,\"minecraft:projectile_protection\":2}"),
                Arguments.of("minecraft:crossbow", "{\"minecraft:multishot\":1,\"minecraft:piercing\":2}"),
                Arguments.of("minecraft:bow", "{\"minecraft:infinity\":1,\"minecraft:mending\":1}"),
                Arguments.of("minecraft:trident", "{\"minecraft:loyalty\":2,\"minecraft:riptide\":1}"),
                Arguments.of("minecraft:trident", "{\"minecraft:channeling\":1,\"minecraft:riptide\":2}"),
                Arguments.of("minecraft:diamond_boots", "{\"minecraft:depth_strider\":2,\"minecraft:frost_walker\":1}"));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("conflicts")
    void conflictingEnchantmentsAreRefused(String item, String enchantments) {
        assertIllegal(withItem("{\"item\":\"" + item + "\",\"count\":1,\"enchantments\":" + enchantments + "}"));
    }

    @Test
    void anItemTakesAtMostFourEnchantmentsAndTheyMustBeAnObject() {
        assertIllegal(withItem("{\"item\":\"minecraft:netherite_sword\",\"count\":1,\"enchantments\":{"
                + "\"minecraft:sharpness\":5,\"minecraft:knockback\":2,\"minecraft:fire_aspect\":2,"
                + "\"minecraft:sweeping_edge\":3,\"minecraft:unbreaking\":3}}"));
        assertIllegal(withItem(sword(",\"enchantments\":\"sharpness\"")));
    }

    @Test
    void enchantmentsAreSortedInTheNormalizedKit() {
        var kit = validate(withItem("{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":"
                + "{\"minecraft:punch\":1,\"minecraft:power\":2}}")).kit();
        assertEquals(List.of("minecraft:power", "minecraft:punch"),
                List.copyOf(kit.items().get(0).enchantments().keySet()));
    }

    @Test
    void everyErrorIsCollectedNotJustTheFirst() {
        var result = validate("{\"name\":\"\",\"nbt\":1,\"items\":[{\"item\":\"minecraft:tnt\",\"count\":1},"
                + "{\"item\":\"minecraft:iron_sword\",\"count\":0}]}");
        assertTrue(result.issues().size() >= 4, result.issues().toString());
        assertTrue(result.issues().stream().allMatch(i -> i.code().equals("invalid_kit")));
        var thrown = assertThrows(KitValidationError.class,
                () -> KitValidator.validateOrThrow(JsonParser.parseString("{\"name\":\"\"}")));
        assertEquals("invalid_kit", thrown.code());
        assertFalse(thrown.issues().isEmpty());
        assertTrue(thrown.getMessage().contains("name"));
    }
}
