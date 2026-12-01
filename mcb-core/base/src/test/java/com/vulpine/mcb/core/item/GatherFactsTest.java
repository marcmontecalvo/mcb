package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Where things come from: what blocks and animals drop, what tools make of blocks, and where to look. */
class GatherFactsTest {
    private static final GamePack PACK = GamePack.vanilla();

    private static final String NO_ITEMS = "{\"items\":{}}";
    private static final String NO_BLOCKS = "{\"blocks\":{}}";
    private static final String NO_RECIPES = "{\"recipes\":[]}";

    @Test
    void aBlockDropsWhatItsTierGives() {
        DropTable drops = PACK.drops();
        assertEquals(List.of(Loot.one("minecraft:oak_log")), drops.of("minecraft:oak_log", "hand"));
        assertEquals(List.of(), drops.of("minecraft:iron_ore", "hand"));
        assertEquals(List.of(), drops.of("minecraft:iron_ore", "wood"));
        assertEquals(List.of(Loot.one("minecraft:raw_iron")), drops.of("minecraft:iron_ore", "stone"));
        assertEquals(drops.of("minecraft:iron_ore", "stone"), drops.of("minecraft:iron_ore", "diamond"), "a tier not listed gives what the next lower one gives");
        assertEquals(List.of(), drops.of("mod:unknown", "hand"));
        assertEquals(List.of(), drops.of("minecraft:oak_log", "paper"));
    }

    @Test
    void tiersAreRankedByWhatTheyHarvest() {
        DropTable drops = PACK.drops();
        assertEquals(List.of("hand", "wood", "stone", "iron", "diamond", "netherite"), drops.harvestTiers());
        assertEquals(0, drops.rank("hand"));
        assertEquals(2, drops.rank("stone"));
        assertEquals(-1, drops.rank("silk_touch"), "an enchantment, not a tier");
        assertEquals("iron", drops.tier(3));
        assertTrue(drops.blocks().contains("minecraft:iron_ore"));
    }

    @Test
    void lootHasAnExpectedCount() {
        Loot gravel = PACK.drops().of("minecraft:gravel", "hand").stream().filter(l -> l.item().equals("minecraft:flint")).findFirst().orElseThrow();
        assertTrue(gravel.chance() < 1);
        assertEquals(gravel.chance(), gravel.expected(), 1e-12);
        assertEquals(1.5, new Loot("a:x", 1, 2, 1.0).expected());
        assertTrue(new Loot("a:x", 2, 2, 1.0).certain());
        assertFalse(new Loot("a:x", 1, 2, 1.0).certain());
        assertFalse(new Loot("a:x", 1, 1, 0.5).certain());
        assertThrows(IllegalArgumentException.class, () -> new Loot("a:x", 2, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new Loot("a:x", 1, 1, 1.5));
    }

    @Test
    void animalsDropAndGive() {
        MobFacts cow = PACK.mobs().get("minecraft:cow");
        assertEquals("creature", cow.category());
        assertTrue(cow.passive());
        assertEquals(10.0, cow.health());
        assertTrue(cow.drops().stream().anyMatch(l -> l.item().equals("minecraft:beef")));
        assertEquals(List.of(new MobFacts.Interaction("minecraft:bucket", Loot.one("minecraft:milk_bucket"))), cow.interactions());
        assertFalse(PACK.mobs().get("minecraft:zombie").passive());
        assertNull(PACK.mobs().get("mod:unknown"));
    }

    @Test
    void sourcesSayWhereToLook() {
        assertEquals(new SourceFacts("tree", null), PACK.sources().get("minecraft:oak_log"));
        assertEquals(new SourceFacts("tree", "shears"), PACK.sources().get("minecraft:vine"));
        assertEquals("mob", PACK.sources().get("minecraft:cow").where());
        assertNull(PACK.sources().get("minecraft:torch"));
    }

    @Test
    void toolsMakeBlocksOfBlocks() {
        Transform strip = PACK.transforms().stream().filter(t -> t.output().equals("minecraft:stripped_oak_log")).findFirst().orElseThrow();
        assertEquals(new Transform("strip_oak_log", "minecraft:oak_log", "axe", "minecraft:stripped_oak_log", 1, false), strip);
        assertTrue(PACK.transforms().stream().anyMatch(Transform::inPlace));
    }

    @Test
    void itemTagsAndKnownItems() {
        assertTrue(PACK.tag("#minecraft:planks").contains("minecraft:oak_planks"));
        assertEquals(List.of(), PACK.tag("#mod:nothing"));
        assertTrue(PACK.knows("minecraft:oak_planks"));
        assertFalse(PACK.knows("minecraft:nonsense"));
        assertTrue(PACK.itemIds().contains("minecraft:diamond"));
    }

    @Test
    void everythingNamedIsAnItemOfThePack() {
        for (String block : PACK.drops().blocks()) {
            for (String tier : PACK.drops().harvestTiers()) {
                for (Loot l : PACK.drops().of(block, tier)) assertTrue(PACK.knows(l.item()), block + " drops " + l.item());
            }
        }
        for (Transform t : PACK.transforms()) if (!t.inPlace()) assertTrue(PACK.knows(t.output()), t.id());
    }

    @Test
    void aPackWithoutThoseFilesHasNone() {
        GamePack small = GamePack.of(NO_ITEMS, "{\"items\":{}}", NO_RECIPES, NO_BLOCKS);
        assertEquals(Set.of(), small.drops().blocks());
        assertEquals(List.of(), small.drops().harvestTiers());
        assertEquals(Map.of(), small.mobs());
        assertEquals(Map.of(), small.sources());
        assertEquals(List.of(), small.transforms());
    }

    @Test
    void aPackFolderMayCarryThem(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("items.json"), NO_ITEMS);
        Files.writeString(dir.resolve("tags.json"), "{\"items\":{\"#a:t\":[\"a:x\"]}}");
        Files.writeString(dir.resolve("recipes.json"), NO_RECIPES);
        Files.writeString(dir.resolve("blocks.json"), NO_BLOCKS);
        Files.writeString(dir.resolve("drops.json"), "{\"tools\":[\"hand\",\"silk_touch\"],\"drops\":{\"a:b\":{\"hand\":[{\"item\":\"a:x\",\"min\":1,\"max\":3}]}}}");
        Files.writeString(dir.resolve("mobs.json"),
            "{\"mobs\":{\"a:m\":{\"category\":\"creature\",\"passive\":true,\"killed_by_player\":[{\"item\":\"a:x\",\"chance\":0.25}],"
                + "\"interactions\":[{\"item\":\"a:shears\"}]}}}");
        Files.writeString(dir.resolve("sources.json"), "{\"sources\":{\"a:b\":{\"where\":\"surface\"}}}");
        Files.writeString(dir.resolve("transforms.json"),
            "{\"transforms\":[{\"id\":\"t\",\"input\":\"a:x\",\"tool\":\"axe\",\"output\":\"a:y\",\"count\":2,\"in_place\":true}]}");
        GamePack pack = GamePack.fromDir(dir);
        assertEquals(List.of(new Loot("a:x", 1, 3, 1.0)), pack.drops().of("a:b", "hand"));
        assertEquals(List.of(new Loot("a:x", 1, 1, 0.25)), pack.mobs().get("a:m").drops());
        assertEquals(List.of(), pack.mobs().get("a:m").interactions(), "an interaction that gives nothing is no source");
        assertEquals(MobFacts.DEFAULT_HEALTH, pack.mobs().get("a:m").health());
        assertEquals(new SourceFacts("surface", null), pack.sources().get("a:b"));
        assertEquals(List.of(new Transform("t", "a:x", "axe", "a:y", 2, true)), pack.transforms());
        assertEquals(List.of("a:x"), pack.tag("#a:t"));
    }
}
