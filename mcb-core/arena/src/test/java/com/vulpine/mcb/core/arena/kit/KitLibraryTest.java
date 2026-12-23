package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitLibraryTest {
    @TempDir Path dir;
    Path store;
    KitLibrary lib;

    @BeforeEach
    void setUp() {
        store = dir.resolve("arena-kits.json");
        lib = new KitLibrary(store, Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC));
    }

    static com.google.gson.JsonElement spec(String name, String items) {
        return JsonParser.parseString("{\"name\":\"" + name + "\",\"description\":\"d\",\"items\":" + items + "}");
    }

    static final String SWORD = "[{\"item\":\"minecraft:iron_sword\",\"count\":1}]";

    @Test
    void anEmptyLibraryListsTheFourBuiltinsReadOnly() {
        var kits = lib.listKits();
        assertEquals(List.of("fighter", "archer", "tank", "skirmisher", "aeronaut", "breacher", "diver", "blinker", "lancer", "paladin"), kits.stream().map(StoredKit::id).toList());
        assertTrue(kits.stream().allMatch(StoredKit::builtin));
        assertTrue(kits.stream().allMatch(k -> k.updatedAt() == null && k.createdAt() == null));
        assertTrue(lib.hasKit("fighter"));
        assertFalse(lib.hasKit("nope"));
        assertFalse(Files.exists(store), "reading never creates the file");
    }

    /** A spear alone lost every duel: its jab is weaker than a sword up close. */
    @Test
    void theLancerCarriesASwordForCloseWork() {
        String lancer = lib.listKits().stream().filter(k -> k.id().equals("lancer")).findFirst().orElseThrow().toString();
        assertTrue(lancer.contains("diamond_spear") && lancer.contains("iron_sword"), lancer);
    }

    @Test
    void createSlugsTheNameStampsAndPersistsSortedJson() throws IOException {
        var kit = lib.create(spec("My Cool Kit!", SWORD));
        assertEquals("my-cool-kit", kit.id());
        assertFalse(kit.builtin());
        assertEquals("2026-12-20T10:00:00Z", kit.createdAt());
        assertEquals(kit.createdAt(), kit.updatedAt());
        var text = Files.readString(store, StandardCharsets.UTF_8);
        assertTrue(text.endsWith("\n"));
        var root = JsonParser.parseString(text).getAsJsonObject();
        assertEquals(1, root.get("schema").getAsInt());
        assertTrue(root.getAsJsonObject("kits").has("my-cool-kit"));
        assertTrue(text.indexOf("\"kits\"") < text.indexOf("\"schema\""), "keys are sorted");
        try (var files = Files.list(dir)) {
            assertEquals(1, files.count(), "no temp file is left behind");
        }
        // a second library over the same file sees it
        var other = new KitLibrary(store);
        assertEquals("My Cool Kit!", other.getKit("my-cool-kit").name());
    }

    @Test
    void slugCollisionsGetNumbersAndBuiltinIdsCollideToo() {
        assertEquals("fighter-2", lib.create(spec("Fighter", SWORD)).id());
        assertEquals("kit", lib.create(spec("!!!", SWORD)).id());
        assertEquals("kit-2", lib.create(spec("???", SWORD)).id());
        assertEquals("same", lib.create(spec("Same", SWORD)).id());
        assertEquals("same-2", lib.create(spec("Same", SWORD)).id());
        assertEquals("same-3", lib.create(spec("Same", SWORD)).id());
        assertEquals(40, lib.create(spec("x".repeat(40), SWORD)).id().length());
    }

    @Test
    void explicitIdsAreHonouredReservedOrDuplicate() {
        var ok = lib.create(JsonParser.parseString(
                "{\"id\":\"mine\",\"name\":\"Mine\",\"items\":" + SWORD + "}"));
        assertEquals("mine", ok.id());
        var dup = assertThrows(KitError.class, () -> lib.create(JsonParser.parseString(
                "{\"id\":\"mine\",\"name\":\"Again\",\"items\":" + SWORD + "}")));
        assertEquals("duplicate_id", dup.code());
        var reserved = assertThrows(KitError.class, () -> lib.create(JsonParser.parseString(
                "{\"id\":\"tank\",\"name\":\"Mine\",\"items\":" + SWORD + "}")));
        assertEquals("readonly_builtin", reserved.code());
        assertTrue(reserved.getMessage().contains("built-in"));
    }

    @Test
    void anInvalidKitIsRefusedAndNothingIsWritten() {
        var error = assertThrows(KitValidationError.class,
                () -> lib.create(spec("Bad", "[{\"item\":\"minecraft:tnt\",\"count\":1}]")));
        assertEquals("invalid_kit", error.code());
        assertFalse(Files.exists(store));
    }

    @Test
    void listPutsBuiltinsFirstThenCustomsByNameThenId() {
        lib.create(spec("zeta", SWORD));
        lib.create(spec("Alpha", SWORD));
        lib.create(spec("alpha", SWORD));
        var ids = lib.listKits().stream().map(StoredKit::id).toList();
        assertEquals(List.of("fighter", "archer", "tank", "skirmisher", "aeronaut", "breacher", "diver", "blinker", "lancer", "paladin", "alpha", "alpha-2", "zeta"), ids);
        var custom = lib.getKit("alpha");
        assertNotNull(custom.createdAt());
    }

    @Test
    void getTrimsAndLowercasesAndReportsMissing() {
        assertEquals("fighter", lib.getKit("  FIGHTER ").id());
        assertEquals("not_found", assertThrows(KitError.class, () -> lib.getKit("ghost")).code());
        var blank = assertThrows(KitError.class, () -> lib.getKit("  "));
        assertEquals("not_found", blank.code());
        assertTrue(blank.getMessage().contains("required"));
        assertEquals("not_found", assertThrows(KitError.class, () -> lib.getKit(null)).code());
    }

    @Test
    void updateKeepsCreatedAtAndRefusesBuiltinsAndIdChanges() {
        var clockLater = new KitLibrary(store, Clock.fixed(Instant.parse("2026-12-21T09:30:00Z"), ZoneOffset.UTC));
        lib.create(spec("Mine", SWORD));
        var updated = clockLater.update("mine", spec("Mine Renamed", "[{\"item\":\"minecraft:iron_axe\",\"count\":1}]"));
        assertEquals("2026-12-20T10:00:00Z", updated.createdAt());
        assertEquals("2026-12-21T09:30:00Z", updated.updatedAt());
        assertEquals("Mine Renamed", updated.name());
        assertEquals("minecraft:iron_axe", updated.items().get(0).item());
        assertEquals("mine", updated.id());
        assertEquals("readonly_builtin", assertThrows(KitError.class, () -> lib.update("fighter", spec("X", SWORD))).code());
        assertEquals("not_found", assertThrows(KitError.class, () -> lib.update("ghost", spec("X", SWORD))).code());
        var rename = assertThrows(KitValidationError.class, () -> lib.update("mine", JsonParser.parseString(
                "{\"id\":\"other\",\"name\":\"X\",\"items\":" + SWORD + "}")));
        assertTrue(rename.getMessage().contains("Cannot change kit id"));
    }

    @Test
    void deleteReturnsTheIdAndRefusesBuiltinsAndMissing() {
        lib.create(spec("Mine", SWORD));
        assertEquals("mine", lib.delete("MINE"));
        assertFalse(lib.hasKit("mine"));
        assertEquals("readonly_builtin", assertThrows(KitError.class, () -> lib.delete("archer")).code());
        assertEquals("not_found", assertThrows(KitError.class, () -> lib.delete("mine")).code());
    }

    @Test
    void duplicateCopiesWithACopyNameCutToFortyCharacters() {
        var copy = lib.duplicate("fighter", null, null, null);
        assertEquals("Fighter Copy", copy.name());
        assertEquals("fighter-copy", copy.id());
        assertFalse(copy.builtin());
        assertEquals(lib.getKit("fighter").items(), copy.items());
        lib.create(spec("L".repeat(40), SWORD));
        var longCopy = lib.duplicate("l".repeat(40), null, null, null);
        assertEquals(40, longCopy.name().length());
        var named = lib.duplicate("tank", "Wall", "wall-id", "A wall");
        assertEquals("wall-id", named.id());
        assertEquals("A wall", named.description());
        assertEquals("not_found", assertThrows(KitError.class, () -> lib.duplicate("ghost", null, null, null)).code());
    }

    @Test
    void cloneAndTweakRemovesReplacesAddsThenTweaksEnchantments() {
        var tweak = new KitTweak(
                List.of("minecraft:cooked_beef"),
                Map.of("minecraft:shield", new GiveEntry("minecraft:totem_of_undying", 1, Map.of(), null)),
                List.of(new GiveEntry("minecraft:bread", 8, Map.of(), null)),
                Map.of("minecraft:iron_sword", Map.of("minecraft:sharpness", 4, "minecraft:unbreaking", 3)));
        var clone = lib.cloneAndTweak("fighter", "Fighter Plus", null, "plus", tweak);
        var items = clone.items().stream().map(GiveEntry::item).toList();
        assertFalse(items.contains("minecraft:cooked_beef"));
        assertFalse(items.contains("minecraft:shield"));
        assertTrue(items.contains("minecraft:totem_of_undying"));
        assertEquals("minecraft:bread", items.get(items.size() - 1));
        var sword = clone.items().stream().filter(i -> i.item().equals("minecraft:iron_sword")).findFirst().orElseThrow();
        assertEquals(Map.of("minecraft:sharpness", 4, "minecraft:unbreaking", 3), sword.enchantments());
        // a null level removes an enchantment, an emptied map drops the key
        var removing = new KitTweak(List.of(), Map.of(), List.of(), Map.of(
                "minecraft:iron_sword", java.util.Collections.singletonMap("minecraft:sharpness", null)));
        var plain = lib.cloneAndTweak("fighter", "Plain", null, null, removing);
        var plainSword = plain.items().stream().filter(i -> i.item().equals("minecraft:iron_sword")).findFirst().orElseThrow();
        assertTrue(plainSword.enchantments().isEmpty());
    }

    @Test
    void cloneAndTweakIsStrictAndSavesNothingOnFailure() {
        var bad = new KitTweak(List.of(), Map.of(), List.of(new GiveEntry("minecraft:tnt", 1, Map.of(), null)), Map.of());
        assertThrows(KitValidationError.class, () -> lib.cloneAndTweak("fighter", "Bad", null, null, bad));
        assertEquals(10, lib.listKits().size());
        assertFalse(Files.exists(store));
    }

    @Test
    void aBuiltinIdInTheFileIsSkippedOnLoad() throws IOException {
        Files.writeString(store, """
                {"schema":1,"kits":{"fighter":{"id":"fighter","name":"Hacked","description":"",
                "items":[{"item":"minecraft:iron_sword","count":1}]}}}
                """);
        assertEquals("Fighter", lib.getKit("fighter").name());
    }

    @Test
    void aCorruptStoreIsReportedNotSilentlyReplaced() throws IOException {
        Files.writeString(store, "{not json");
        assertEquals("corrupt_store", assertThrows(KitError.class, () -> lib.listKits()).code());
        Files.writeString(store, "{\"schema\":1,\"kits\":[1,2]}");
        assertEquals("corrupt_store", assertThrows(KitError.class, () -> new KitLibrary(store).listKits()).code());
        Files.writeString(store, "{\"schema\":1,\"kits\":{\"x\":{\"id\":\"x\",\"name\":\"X\","
                + "\"items\":[{\"item\":\"minecraft:tnt\",\"count\":1}]}}}");
        assertEquals("corrupt_store", assertThrows(KitError.class, () -> new KitLibrary(store).listKits()).code());
    }

    @Test
    void anExternalEditIsPickedUpOnTheNextRead() throws IOException {
        lib.create(spec("One", SWORD));
        var text = Files.readString(store).replace("\"One\"", "\"Edited\"");
        Files.writeString(store, text);
        Files.setLastModifiedTime(store, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
        assertEquals("Edited", lib.getKit("one").name());
    }

    @Test
    void jsonViewsMatchTheShapesTheUiReads() {
        lib.create(spec("Mine", SWORD));
        var view = KitJson.kit(lib.getKit("mine"), true);
        assertEquals("mine", view.get("id").getAsString());
        assertFalse(view.get("builtin").getAsBoolean());
        assertEquals("2026-12-20T10:00:00Z", view.get("created_at").getAsString());
        assertTrue(view.getAsJsonObject("power").has("tier"));
        assertTrue(view.getAsJsonObject("power").getAsJsonObject("breakdown").has("melee"));
        assertTrue(view.has("compiled"));
        assertTrue(view.getAsJsonObject("compiled").get("clear_inventory").getAsBoolean());
        assertEquals(1, view.getAsJsonObject("compiled").getAsJsonArray("give").size());
        var builtin = KitJson.kit(lib.getKit("fighter"), false);
        assertTrue(builtin.get("updated_at").isJsonNull());
        assertFalse(builtin.has("compiled"));
        assertTrue(builtin.get("created_at").isJsonNull());
        var list = KitJson.list(lib.listKits(), false);
        assertEquals(11, list.size());
    }
}
