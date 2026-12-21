package com.vulpine.mcb.core.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class WaveSpecTest {
    private static JsonArray json(String text) { return JsonParser.parseString(text.replace('\'', '"')).getAsJsonArray(); }

    @Test void aWaveIsReadWhole() {
        assertEquals(List.of(new WaveSpec(Map.of("minecraft:zombie", 3), 40, 12), new WaveSpec(Map.of("minecraft:husk", 1), 0, null)),
            WaveSpec.parseAll(json("[{'mobs':{'minecraft:zombie':3},'delay_ticks':40,'mob_cap':12},{'mobs':{'minecraft:husk':1.0}}]")));
    }

    @Test void whatIsWrongIsNamed() {
        for (var bad : Map.of(
            "[]", "a match needs at least one wave",
            "[1]", "waves[0] must be an object",
            "[{'mobs':{}}]", "waves[0].mobs must name mob types and counts",
            "[{'mobs':{'minecraft:husk':1},'boss':1}]", "waves[0] has unknown field boss",
            "[{'mobs':{'husk':1}}]", "waves[0].mobs husk is not a namespaced id",
            "[{'mobs':{'minecraft:husk':'two'}}]", "waves[0].mobs.minecraft:husk must be 1..64",
            "[{'mobs':{'minecraft:husk':1.5}}]", "waves[0].mobs.minecraft:husk must be 1..64",
            "[{'mobs':{'minecraft:husk':1},'delay_ticks':-1}]", "waves[0].delay_ticks must be 0..72000",
            "[{'mobs':{'a:a':64,'a:b':64,'a:c':64,'a:d':64,'a:e':1}}]", "waves[0] holds more than 256 mobs",
            "[{'mobs':{'minecraft:ender_dragon':1}}]", "minecraft:ender_dragon is not allowed").entrySet()) {
            var refusal = assertThrows(WaveSpec.Bad.class, () -> WaveSpec.parseAll(json(bad.getKey())), bad.getKey());
            assertEquals(bad.getValue(), refusal.getMessage());
            assertEquals(bad.getKey().contains("dragon"), refusal.forbidden);
        }
        var many = new JsonArray();
        for (int i = 0; i <= WaveSpec.MAX_WAVES; i++) many.add(1);
        assertEquals("at most 50 waves", assertThrows(WaveSpec.Bad.class, () -> WaveSpec.parseAll(many)).getMessage());
    }
}
