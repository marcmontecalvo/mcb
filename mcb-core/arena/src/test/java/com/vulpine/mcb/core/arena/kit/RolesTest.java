package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RolesTest {
    /** The shipped preset files: core tests read the one copy in arenas/kits (the body build copies it into the mod). */
    static final RolePresets.Source SHIPPED = ref -> {
        var file = Path.of("..", "..", "arenas", "kits", ref + ".json");
        return Files.isRegularFile(file) ? Files.readString(file) : null;
    };

    static RolePresets.Source inline(String ref, String json) {
        return r -> r.equals(ref) ? json : null;
    }

    static boolean has(List<GiveEntry> kit, String item) {
        return kit.stream().anyMatch(e -> e.item().equals(item));
    }

    @Test
    void theThreeRolesAndTheDefaultPreset() {
        assertEquals(List.of("vanguard", "striker", "medic"), Roles.ROLES);
        assertEquals("raid", Roles.DEFAULT_PRESET);
    }

    @Test
    void everyShippedPresetLoadsAndIsLegalForARolePreset() {
        for (var preset : List.of("raid", "raid-iron", "raid-diamond", "raid-mobility", "raid-stocked")) {
            var kits = RolePresets.load(preset, SHIPPED);
            // the iron and diamond presets have no medic kit: a preset holds the roles it holds
            assertTrue(kits.keySet().containsAll(List.of("vanguard", "striker")), preset);
            assertTrue(Roles.ROLES.containsAll(kits.keySet()), preset);
            for (var role : kits.keySet()) {
                assertTrue(KitRules.check(kits.get(role), Limits.ROLE_PRESET).isEmpty(), preset + " " + role);
            }
        }
    }

    @Test
    void theRaidMedicCarriesMoreThanAGiveListMayAndThatIsWhyRolePresetsHaveTheirOwnLimits() {
        var medic = RolePresets.load("raid", SHIPPED).get("medic");
        assertFalse(KitRules.check(medic, Limits.GIVE_LIST).isEmpty(), "192 arrows and 17 bottles exceed a give list");
        assertTrue(KitRules.check(medic, Limits.ROLE_PRESET).isEmpty());
    }

    @Test
    void aRolePresetStillRefusesAnIllegalEntryAnOversizedEntryOrASecondShield() {
        var tooBig = inline("x", "{\"roles\":{\"medic\":[{\"item\":\"minecraft:splash_potion\",\"count\":65,"
                + "\"potion\":\"minecraft:healing\"}]}}");
        assertTrue(assertThrows(KitError.class, () -> RolePresets.load("x", tooBig)).getMessage().contains("medic"));
        var shields = inline("x", "{\"roles\":{\"medic\":[{\"item\":\"minecraft:shield\",\"count\":1},"
                + "{\"item\":\"minecraft:shield\",\"count\":1}]}}");
        assertEquals("invalid_roles", assertThrows(KitError.class, () -> RolePresets.load("x", shields)).code());
        var badEnchant = inline("x", "{\"roles\":{\"medic\":[{\"item\":\"minecraft:bow\",\"count\":1,"
                + "\"enchantments\":{\"minecraft:sharpness\":3}}]}}");
        assertEquals("invalid_roles", assertThrows(KitError.class, () -> RolePresets.load("x", badEnchant)).code());
    }

    @Test
    void theRaidPresetGivesEveryRoleTheFullNetheriteKitAndTheMedicHealingSplashes() {
        var kits = RolePresets.load(Roles.DEFAULT_PRESET, SHIPPED);
        for (var role : Roles.ROLES) {
            for (var item : List.of("minecraft:netherite_sword", "minecraft:bow", "minecraft:trident",
                    "minecraft:shield", "minecraft:netherite_chestplate")) {
                assertTrue(has(kits.get(role), item), role + " lacks " + item);
            }
        }
        var healing = kits.get("medic").stream().filter(e -> e.item().equals("minecraft:splash_potion")
                && "minecraft:strong_healing".equals(e.potion())).count();
        assertTrue(healing >= 8, "medic healing splashes: " + healing);
        var firstArrow = kits.get("medic").stream().filter(e -> e.item().endsWith("arrow")).findFirst().orElseThrow();
        assertEquals("minecraft:tipped_arrow", firstArrow.item());
        assertEquals("minecraft:long_weakness", firstArrow.potion());
    }

    @Test
    void unknownPresetsAndBadNamesAreRefusedWithAReason() {
        var missing = assertThrows(KitError.class, () -> RolePresets.load("nope", SHIPPED));
        assertEquals("unknown_preset", missing.code());
        assertTrue(missing.getMessage().contains("no role kits"));
        assertEquals("unknown_preset", assertThrows(KitError.class, () -> RolePresets.load("../raid", SHIPPED)).code());
        assertEquals("unknown_preset", assertThrows(KitError.class, () -> RolePresets.load("", SHIPPED)).code());
        assertEquals("unknown_preset", assertThrows(KitError.class, () -> RolePresets.load(null, SHIPPED)).code());
    }

    @Test
    void aPresetFileWithAnUnknownRoleOrABadGiveEntryIsRefused() {
        var bard = assertThrows(KitError.class, () -> RolePresets.load("x", inline("x",
                "{\"roles\":{\"bard\":[{\"item\":\"minecraft:bow\",\"count\":1}]}}")));
        assertEquals("invalid_roles", bard.code());
        assertTrue(bard.getMessage().contains("bard"));
        var count = assertThrows(KitError.class, () -> RolePresets.load("x", inline("x",
                "{\"roles\":{\"medic\":[{\"item\":\"minecraft:arrow\",\"count\":0}]}}")));
        assertTrue(count.getMessage().contains("count"));
        var tooMany = assertThrows(KitError.class, () -> RolePresets.load("x", inline("x",
                "{\"roles\":{\"medic\":[{\"item\":\"minecraft:arrow\",\"count\":257}]}}")));
        assertTrue(tooMany.getMessage().contains("count"));
        assertEquals("invalid_roles", assertThrows(KitError.class, () -> RolePresets.load("x", inline("x", "[1]"))).code());
        assertEquals("invalid_roles", assertThrows(KitError.class, () -> RolePresets.load("x", inline("x", "{oops"))).code());
        assertEquals("invalid_roles", assertThrows(KitError.class, () -> RolePresets.load("x", inline("x",
                "{\"roles\":{}}"))).code());
        var illegal = assertThrows(KitError.class, () -> RolePresets.load("x", inline("x",
                "{\"roles\":{\"medic\":[{\"item\":\"minecraft:tnt\",\"count\":1}]}}")));
        assertTrue(illegal.getMessage().contains("medic"));
    }

    @Test
    void giveEntriesRefuseForeignFieldsAndWrongTypes() {
        for (var bad : List.of(
                "[{\"item\":\"minecraft:bow\",\"count\":1,\"nbt\":\"{}\"}]",
                "[{\"item\":\"\",\"count\":1}]",
                "[{\"item\":5,\"count\":1}]",
                "[{\"item\":\"minecraft:bow\",\"count\":true}]",
                "[{\"item\":\"minecraft:bow\",\"count\":1.5}]",
                "[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":[1]}]",
                "[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"a\":1,\"b\":1,\"c\":1,\"d\":1,\"e\":1}}]",
                "[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"minecraft:power\":\"5\"}}]",
                "[\"bow\"]", "{}")) {
            var e = assertThrows(KitError.class, () -> GiveJson.parseList(JsonParser.parseString(bad)), bad);
            assertEquals("bad_request", e.code());
        }
        var ok = GiveJson.parseList(JsonParser.parseString(
                "[{\"item\":\"minecraft:bow\",\"count\":1,\"enchantments\":{\"minecraft:power\":5},\"potion\":null}]"));
        assertEquals(Map.of("minecraft:power", 5), ok.get(0).enchantments());
        assertNull(ok.get(0).potion());
        var tooMany = JsonParser.parseString("[" + "{\"item\":\"minecraft:arrow\",\"count\":1},".repeat(37)
                + "{\"item\":\"minecraft:arrow\",\"count\":1}]");
        assertEquals("bad_request", assertThrows(KitError.class, () -> GiveJson.parseList(tooMany)).code());
    }

    @Test
    void roleAssignmentsAreCaseInsensitiveAndRefuseDuplicatesAndUnknownRoles() {
        var parsed = RolesRequest.parse(JsonParser.parseString(
                "{\"preset\":\"raid-iron\",\"players\":{\"Alice\":\"Vanguard\",\"Bob\":\"medic\"}}"));
        assertEquals("raid-iron", parsed.preset());
        assertEquals(Map.of("Alice", "vanguard", "Bob", "medic"), parsed.players());
        assertEquals("raid", RolesRequest.parse(JsonParser.parseString("{\"players\":{\"A\":\"striker\"}}")).preset());
        var twice = assertThrows(KitError.class, () -> RolesRequest.parse(JsonParser.parseString(
                "{\"players\":{\"Alice\":\"medic\",\"ALICE\":\"striker\"}}")));
        assertTrue(twice.getMessage().contains("twice"));
        var unknown = assertThrows(KitError.class, () -> RolesRequest.parse(JsonParser.parseString(
                "{\"players\":{\"Alice\":\"bard\"}}")));
        assertTrue(unknown.getMessage().contains("bard"));
        assertEquals("bad_request", assertThrows(KitError.class, () -> RolesRequest.parse(JsonParser.parseString(
                "{\"players\":{\"Alice\":5}}"))).code());
        assertEquals("bad_request", assertThrows(KitError.class, () -> RolesRequest.parse(JsonParser.parseString(
                "{\"players\":{\"Alice\":\"medic\"},\"extra\":1}"))).code());
        assertEquals("bad_request", assertThrows(KitError.class, () -> RolesRequest.parse(JsonParser.parseString("[]"))).code());
        assertEquals("bad_request", assertThrows(KitError.class, () -> RolesRequest.parse(JsonParser.parseString(
                "{\"players\":[]}"))).code());
        assertTrue(RolesRequest.parse(JsonParser.parseString("{}")).players().isEmpty());
    }

    @Test
    void defaultRolesLeadWithAVanguardAndMakeTheLastOfThreeTheMedic() {
        assertEquals(Map.of("MCBot", "vanguard", "MCBot2", "striker", "MCBot3", "medic"),
                Roles.defaultRoles(List.of("MCBot", "MCBot2", "MCBot3")));
        assertEquals(Map.of("MCBot", "vanguard", "MCBot2", "striker"), Roles.defaultRoles(List.of("MCBot", "MCBot2")));
        assertEquals(Map.of("MCBot", "vanguard"), Roles.defaultRoles(List.of("MCBot")));
        assertEquals(Map.of(), Roles.defaultRoles(List.of()));
        var four = Roles.defaultRoles(List.of("a", "b", "c", "d"));
        assertEquals("medic", four.get("d"));
        assertEquals("striker", four.get("b"));
        assertFalse(four.containsValue("bard"));
    }
}
