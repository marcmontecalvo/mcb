package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitPlanTest {
    @TempDir Path dir;
    KitLibrary lib;

    static final List<String> PLAYERS = List.of("Alice", "Bob", "Cara");
    static final Map<String, List<String>> TEAMS = Map.of("red", List.of("Alice", "Bob"), "blue", List.of("Cara"));

    @BeforeEach
    void setUp() {
        lib = new KitLibrary(dir.resolve("kits.json"));
    }

    static JsonObject obj(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    static KitPlan plan(KitLibrary lib, String kits, String roles) {
        return KitPlan.build(lib, kits == null ? null : MatchKitsRequest.parse(JsonParser.parseString(kits)),
                roles == null ? null : RolesRequest.parse(JsonParser.parseString(roles)),
                RolesTest.SHIPPED, PLAYERS, TEAMS);
    }

    @Test
    void kitsConfigParsesEveryFieldAndRefusesUnknownOnes() {
        var r = MatchKitsRequest.parse(JsonParser.parseString("""
                {"mode":"per_team","kit":"tank","team_kits":{"red":"archer"},"player_choices":{"Alice":"tank"},
                 "pool":["tank","archer"],"reroll_on_respawn":true,"seed":77}"""));
        assertEquals("per_team", r.mode());
        assertEquals("tank", r.kit());
        assertEquals(Map.of("red", "archer"), r.teamKits());
        assertEquals(Map.of("Alice", "tank"), r.playerChoices());
        assertEquals(List.of("tank", "archer"), r.pool());
        assertTrue(r.rerollOnRespawn());
        assertEquals(77L, r.seed());
        var minimal = MatchKitsRequest.parse(JsonParser.parseString("{\"mode\":\"uniform\"}"));
        assertFalse(minimal.rerollOnRespawn());
        assertNull(minimal.seed());
        assertNull(minimal.pool());
        for (var bad : List.of("[]", "{\"mode\":5}", "{\"mode\":\"uniform\",\"bogus\":1}",
                "{\"mode\":\"uniform\",\"pool\":\"tank\"}", "{\"mode\":\"uniform\",\"pool\":[1]}",
                "{\"mode\":\"uniform\",\"team_kits\":[]}", "{\"mode\":\"uniform\",\"team_kits\":{\"red\":3}}",
                "{\"mode\":\"uniform\",\"reroll_on_respawn\":\"yes\"}", "{\"mode\":\"uniform\",\"seed\":1.5}",
                "{\"mode\":\"uniform\",\"seed\":\"7\"}", "{\"mode\":\"uniform\",\"seed\":true}",
                "{\"mode\":\"uniform\",\"kit\":3}", "{}")) {
            assertEquals("bad_request", assertThrows(KitError.class,
                    () -> MatchKitsRequest.parse(JsonParser.parseString(bad)), bad).code());
        }
    }

    @Test
    void aKitsPlanDressesEveryParticipantCaseInsensitively() {
        var p = plan(lib, "{\"mode\":\"uniform\",\"kit\":\"tank\",\"seed\":5}", null);
        assertEquals(List.of("Alice", "Bob", "Cara"), p.players());
        assertFalse(p.giveFor("alice").isEmpty());
        assertNotNull(p.giveFor("CARA"));
        assertNull(p.giveFor("Stranger"));
        assertEquals("tank", p.kitIdFor("bob"));
        assertFalse(p.rerolls());
    }

    @Test
    void rolesOverrideKitsForTheNamedPlayersAndShowTheRole() {
        var p = plan(lib, "{\"mode\":\"uniform\",\"kit\":\"tank\"}",
                "{\"players\":{\"alice\":\"medic\"}}");
        var role = RolePresets.load("raid", RolesTest.SHIPPED).get("medic");
        assertEquals(role, p.giveFor("Alice"));
        assertEquals("role:medic", p.kitIdFor("Alice"));
        assertEquals("tank", p.kitIdFor("Bob"));
        var json = p.toJson();
        assertEquals("medic", json.getAsJsonObject("roles").get("Alice").getAsString());
        assertEquals("raid", json.get("role_preset").getAsString());
    }

    @Test
    void aRolesOnlyPlanDressesOnlyTheNamedPlayers() {
        var p = plan(lib, null, "{\"preset\":\"raid-iron\",\"players\":{\"Bob\":\"striker\"}}");
        assertEquals(List.of("Bob"), p.players());
        assertNull(p.giveFor("Alice"));
        assertNotNull(p.giveFor("Bob"));
        assertFalse(p.rerolls());
        assertEquals("striker", p.toJson().getAsJsonObject("roles").get("Bob").getAsString());
    }

    @Test
    void anEmptyPlanIsNull() {
        assertNull(plan(lib, null, null));
        assertNull(plan(lib, null, "{}"));
    }

    @Test
    void aRoleForAPlayerWhoIsNotInTheMatchIsRefused() {
        var e = assertThrows(KitError.class, () -> plan(lib, null, "{\"players\":{\"Ghost\":\"medic\"}}"));
        assertEquals("unknown_player", e.code());
        assertTrue(e.getMessage().contains("Ghost"));
    }

    @Test
    void rerollSwapsTheKitAndRemembersItAsThePreviousOne() {
        var p = plan(lib, "{\"mode\":\"everyone_random\",\"reroll_on_respawn\":true,\"seed\":9,"
                + "\"pool\":[\"fighter\",\"archer\"]}", null);
        assertTrue(p.rerolls());
        var before = p.kitIdFor("Alice");
        var give = p.reroll(lib, "alice", 1);
        assertNotNull(give);
        var after = p.kitIdFor("Alice");
        assertNotEquals(before, after, "a two-kit pool always swaps");
        assertEquals(after, p.assignmentFor("Alice").kitId());
        var third = p.reroll(lib, "Alice", 2);
        assertNotEquals(after, p.kitIdFor("Alice"));
        assertNotNull(third);
        assertEquals(p.giveFor("Alice"), third);
        assertEquals(2, p.toJson().getAsJsonObject("assignments").getAsJsonObject("Alice").get("respawn_index").getAsInt());
    }

    @Test
    void rerollNeverTouchesRoleBoundPlayersOrAPlanWithoutIt() {
        var p = plan(lib, "{\"mode\":\"everyone_random\",\"reroll_on_respawn\":true,\"seed\":9}",
                "{\"players\":{\"Alice\":\"vanguard\"}}");
        assertNull(p.reroll(lib, "Alice", 1));
        assertEquals("role:vanguard", p.kitIdFor("Alice"));
        assertNull(p.reroll(lib, "Stranger", 1));
        var still = plan(lib, "{\"mode\":\"everyone_random\",\"seed\":9}", null);
        var kit = still.kitIdFor("Bob");
        assertNull(still.reroll(lib, "Bob", 1));
        assertEquals(kit, still.kitIdFor("Bob"));
    }

    @Test
    void theJsonCarriesSeedPoolModeAndOneAssignmentPerPlayer() {
        var p = plan(lib, "{\"mode\":\"class_picker\",\"player_choices\":{\"Alice\":\"archer\"},\"seed\":12}", null);
        var json = p.toJson();
        assertEquals("class_picker", json.get("mode").getAsString());
        assertEquals(12, json.get("seed").getAsLong());
        assertEquals(10, json.getAsJsonArray("pool").size());
        var assignments = json.getAsJsonObject("assignments");
        assertEquals(3, assignments.size());
        assertEquals("archer", assignments.getAsJsonObject("Alice").get("kit_id").getAsString());
        assertTrue(assignments.getAsJsonObject("Alice").has("power_tier"));
        assertFalse(assignments.getAsJsonObject("Alice").has("compiled"), "the status stays small: no give lists");
        assertTrue(json.has("recap_summary"));
    }

    @Test
    void resolutionErrorsSurfaceWithTheirCodes() {
        assertEquals("invalid_mode", assertThrows(KitError.class,
                () -> plan(lib, "{\"mode\":\"chaos\"}", null)).code());
        assertEquals("not_found", assertThrows(KitError.class,
                () -> plan(lib, "{\"mode\":\"uniform\",\"kit\":\"ghost\"}", null)).code());
    }
}
