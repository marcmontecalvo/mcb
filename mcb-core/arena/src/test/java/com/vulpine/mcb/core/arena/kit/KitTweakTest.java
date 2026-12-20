package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The duplicate action's optional edits, read from JSON as strictly as every other request. */
class KitTweakTest {
    private static KitTweak parse(String json) {
        return KitTweak.parse(JsonParser.parseString(json));
    }

    @Test
    void nothingGivenIsNoTweak() {
        assertTrue(KitTweak.parse(null).isEmpty());
        assertTrue(parse("null").isEmpty());
        assertTrue(parse("{}").isEmpty());
    }

    @Test
    void readsAllFourEdits() {
        var tweak = parse("""
                {"remove_items":["minecraft:bow"],
                 "replace_items":{"minecraft:iron_sword":{"item":"minecraft:diamond_sword","count":1}},
                 "add_items":[{"item":"minecraft:golden_apple","count":2}],
                 "enchant_tweaks":{"minecraft:iron_axe":{"minecraft:sharpness":3,"minecraft:unbreaking":null}}}
                """);
        assertEquals(List.of("minecraft:bow"), tweak.removeItems());
        assertEquals("minecraft:diamond_sword", tweak.replaceItems().get("minecraft:iron_sword").item());
        assertEquals(new GiveEntry("minecraft:golden_apple", 2, Map.of(), null), tweak.addItems().get(0));
        var changes = tweak.enchantTweaks().get("minecraft:iron_axe");
        assertEquals(3, changes.get("minecraft:sharpness"));
        assertTrue(changes.containsKey("minecraft:unbreaking"));
        assertNull(changes.get("minecraft:unbreaking"));
    }

    @Test
    void refusesWhatItDoesNotUnderstand() {
        for (var bad : List.of(
                "[]",
                "{\"surprise\":1}",
                "{\"remove_items\":\"minecraft:bow\"}",
                "{\"remove_items\":[1]}",
                "{\"replace_items\":[]}",
                "{\"replace_items\":{\"minecraft:bow\":5}}",
                "{\"replace_items\":{\"minecraft:bow\":{\"item\":\"minecraft:bow\",\"count\":1,\"nbt\":{}}}}",
                "{\"add_items\":{}}",
                "{\"enchant_tweaks\":[]}",
                "{\"enchant_tweaks\":{\"minecraft:bow\":[]}}",
                "{\"enchant_tweaks\":{\"minecraft:bow\":{\"minecraft:power\":\"high\"}}}")) {
            var error = assertThrows(KitError.class, () -> parse(bad), bad);
            assertEquals("bad_request", error.code(), bad);
        }
    }
}
