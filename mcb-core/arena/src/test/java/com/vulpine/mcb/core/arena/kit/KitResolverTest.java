package com.vulpine.mcb.core.arena.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitResolverTest {
    @TempDir Path dir;
    KitLibrary lib;

    static final List<String> BOTS = List.of("Alice", "Bob", "Cara", "Dev");
    static final Map<String, List<String>> TEAMS = Map.of("red", List.of("Alice", "Bob"), "blue", List.of("Cara", "Dev"));

    @BeforeEach
    void setUp() {
        lib = new KitLibrary(dir.resolve("kits.json"));
    }

    static MatchKitsRequest req(String mode) {
        return MatchKitsRequest.of(mode).withSeed(1234L);
    }

    String code(Runnable r) {
        return assertThrows(KitError.class, r::run).code();
    }

    @Test
    void uniformGivesEveryoneTheNamedKitAndDefaultsToFighter() {
        var r = KitResolver.resolve(lib, req("uniform").withKit("Tank"), BOTS, TEAMS);
        assertEquals("uniform", r.mode());
        assertEquals("tank", r.sharedKit());
        assertEquals(4, r.assignments().size());
        assertTrue(r.assignments().values().stream().allMatch(a -> a.kitId().equals("tank") && !a.randomRolled()));
        assertEquals("Tank", r.assignments().get("Alice").kitName());
        assertEquals("tank", r.assignments().get("Alice").requested());
        assertEquals("fighter", KitResolver.resolve(lib, req("uniform"), BOTS, TEAMS).sharedKit());
        assertEquals(1234L, r.seed());
        assertEquals(List.of("aeronaut", "archer", "blinker", "breacher", "diver", "fighter", "lancer", "paladin", "skirmisher", "tank"), r.pool());
        assertFalse(r.assignments().get("Bob").compiled().isEmpty());
        assertFalse(r.assignments().get("Bob").powerTier().isEmpty());
    }

    @Test
    void uniformRandomRollsOneKitForEveryoneFromThePool() {
        var r = KitResolver.resolve(lib, req("uniform").withKit("random").withPool(List.of("archer", "tank")),
                BOTS, TEAMS);
        assertTrue(Set.of("archer", "tank").contains(r.sharedKit()));
        assertEquals(1, r.assignments().values().stream().map(Assignment::kitId).distinct().count());
        assertTrue(r.assignments().values().stream().allMatch(a -> a.randomRolled() && a.requested().equals("random")));
    }

    @Test
    void perTeamNeedsTeamsAndEveryTeamNeedsAKit() {
        var ok = KitResolver.resolve(lib, req("per_team").withTeamKit("red", "archer").withTeamKit("blue", "tank"),
                BOTS, TEAMS);
        assertEquals("archer", ok.assignments().get("Alice").kitId());
        assertEquals("archer", ok.assignments().get("Bob").kitId());
        assertEquals("tank", ok.assignments().get("Dev").kitId());
        assertEquals("missing_team", code(() -> KitResolver.resolve(lib, req("per_team"), BOTS, Map.of())));
        assertEquals("missing_team_kit", code(() -> KitResolver.resolve(lib,
                req("per_team").withTeamKit("red", "archer"), BOTS, TEAMS)));
        assertEquals("missing_team", code(() -> KitResolver.resolve(lib,
                req("per_team").withTeamKit("red", "archer"), List.of("Alice", "Stranger"),
                Map.of("red", List.of("Alice")))));
        var rolled = KitResolver.resolve(lib, req("per_team").withTeamKit("red", "random").withTeamKit("blue", "tank"),
                BOTS, TEAMS);
        assertTrue(rolled.assignments().get("Alice").randomRolled());
        assertEquals(rolled.assignments().get("Alice").kitId(), rolled.assignments().get("Bob").kitId());
        assertFalse(rolled.assignments().get("Cara").randomRolled());
    }

    @Test
    void classPickerHonoursChoicesCaseInsensitivelyAndRollsTheRest() {
        var r = KitResolver.resolve(lib, req("class_picker").withChoice("alice", "archer").withChoice("BOB", "random"),
                BOTS, TEAMS);
        assertEquals("archer", r.assignments().get("Alice").kitId());
        assertFalse(r.assignments().get("Alice").randomRolled());
        assertTrue(r.assignments().get("Bob").randomRolled());
        assertTrue(r.assignments().get("Cara").randomRolled(), "no choice falls back to random");
        assertEquals("invalid_choice", code(() -> KitResolver.resolve(lib,
                req("class_picker").withPool(List.of("tank")).withChoice("Alice", "archer"), BOTS, TEAMS)));
        assertEquals("missing_choice", code(() -> KitResolver.resolve(lib, req("class_picker"), BOTS, TEAMS, false)));
    }

    @Test
    void everyoneRandomIgnoresChoicesAndRollsPerPlayer() {
        var r = KitResolver.resolve(lib, req("everyone_random").withChoice("Alice", "tank"), BOTS, TEAMS);
        assertTrue(r.assignments().values().stream().allMatch(a -> a.randomRolled() && a.requested().equals("random")));
        assertEquals(4, r.assignments().size());
        assertEquals(null, r.sharedKit());
        var seen = new HashSet<String>();
        for (long seed = 0; seed < 40; seed++) {
            var rr = KitResolver.resolve(lib, req("everyone_random").withSeed(seed), BOTS, TEAMS);
            rr.assignments().values().forEach(a -> seen.add(a.kitId()));
        }
        assertEquals(10, seen.size(), "every kit in the pool turns up across seeds");
    }

    @Test
    void randomSharedRollsOnceForAll() {
        var r = KitResolver.resolve(lib, req("random_shared"), BOTS, TEAMS);
        assertEquals(1, r.assignments().values().stream().map(Assignment::kitId).distinct().count());
        assertEquals(r.sharedKit(), r.assignments().get("Dev").kitId());
        assertTrue(r.assignments().values().stream().allMatch(Assignment::randomRolled));
    }

    @Test
    void theSameSeedGivesTheSameResultAndADifferentSeedCanDiffer() {
        var a = KitResolver.resolve(lib, req("everyone_random"), BOTS, TEAMS);
        var b = KitResolver.resolve(lib, req("everyone_random"), BOTS, TEAMS);
        assertEquals(a.toJson(), b.toJson());
        boolean differed = false;
        for (long s = 1; s < 30 && !differed; s++) {
            differed = !KitResolver.resolve(lib, req("everyone_random").withSeed(s), BOTS, TEAMS).toJson().equals(a.toJson());
        }
        assertTrue(differed);
    }

    @Test
    void anAbsentSeedIsPickedAndReported() {
        var r = KitResolver.resolve(lib, MatchKitsRequest.of("everyone_random"), BOTS, TEAMS);
        assertTrue(r.seed() >= 0);
        assertEquals(r.seed(), KitResolver.resolve(lib, MatchKitsRequest.of("everyone_random").withSeed(r.seed()), BOTS,
                TEAMS).seed());
    }

    @Test
    void errors() {
        assertEquals("invalid_mode", code(() -> KitResolver.resolve(lib, req("chaos"), BOTS, TEAMS)));
        assertEquals("invalid_mode", code(() -> KitResolver.resolve(lib, req(null), BOTS, TEAMS)));
        assertEquals("no_participants", code(() -> KitResolver.resolve(lib, req("uniform"), List.of(), Map.of())));
        assertEquals("empty_pool", code(() -> KitResolver.resolve(lib, req("everyone_random").withPool(List.of()),
                BOTS, TEAMS)));
        assertEquals("not_found", code(() -> KitResolver.resolve(lib, req("uniform").withKit("ghost"), BOTS, TEAMS)));
        assertEquals("not_found", code(() -> KitResolver.resolve(lib,
                req("everyone_random").withPool(List.of("ghost")), BOTS, TEAMS)));
        assertEquals("invalid_seed", code(() -> KitResolver.resolve(lib, req("uniform").withSeed(-5L), BOTS, TEAMS)));
    }

    @Test
    void participantsAreDedupedCaseInsensitivelyAndFallBackToTeamMembers() {
        var r = KitResolver.resolve(lib, req("uniform"), List.of("Alice", "alice", "Bob"), TEAMS);
        assertEquals(List.of("Alice", "Bob"), List.copyOf(r.assignments().keySet()));
        var fromTeams = KitResolver.resolve(lib, req("uniform"), List.of(), TEAMS);
        assertEquals(Set.of("Alice", "Bob", "Cara", "Dev"), fromTeams.assignments().keySet());
    }

    @Test
    void poolIsTrimmedLowercasedDedupedSortedAndAcceptsCustomKits() {
        lib.create(JsonParser.parseString(
                "{\"id\":\"mine\",\"name\":\"Mine\",\"items\":[{\"item\":\"minecraft:iron_sword\",\"count\":1}]}"));
        var r = KitResolver.resolve(lib, req("everyone_random").withPool(List.of(" TANK", "mine", "tank", "Archer")),
                BOTS, TEAMS);
        assertEquals(List.of("archer", "mine", "tank"), r.pool());
        assertTrue(KitResolver.resolve(lib, req("everyone_random"), BOTS, TEAMS).pool().contains("mine"));
    }

    @Test
    void theRecapSummaryTextNamesTheKits() {
        var shared = KitResolver.resolve(lib, req("uniform").withKit("tank"), BOTS, TEAMS);
        assertEquals("Shared kit: Tank (uniform, seed 1234)", shared.recapText());
        var each = KitResolver.resolve(lib, req("class_picker").withChoice("Alice", "archer").withChoice("Bob", "tank")
                .withChoice("Cara", "tank").withChoice("Dev", "random"), BOTS, TEAMS);
        assertTrue(each.recapText().startsWith("Kits (class_picker, seed 1234): Alice: Archer, Bob: Tank"));
        assertTrue(each.recapText().contains("Dev: ") && each.recapText().contains("[Random]"));
        var json = shared.toJson();
        assertEquals("tank", json.get("shared_kit").getAsString());
        assertEquals(1234, json.get("seed").getAsLong());
        assertTrue(json.getAsJsonObject("assignments").getAsJsonObject("Alice").has("compiled"));
        assertTrue(json.getAsJsonObject("recap_summary").getAsJsonObject("players").has("Alice"));
        assertEquals(false, json.get("reroll_on_respawn").getAsBoolean());
    }

    @Test
    void aRespawnRerollAvoidsThePreviousKitWhenThePoolHasChoices() {
        var pool = List.of("fighter", "archer");
        for (int index = 1; index <= 8; index++) {
            var roll = KitResolver.rollRespawn(lib, pool, 99L, "Alice", index, "fighter");
            assertEquals("archer", roll.kitId());
            assertTrue(roll.randomRolled());
            assertFalse(roll.compiled().isEmpty());
        }
        assertEquals("fighter", KitResolver.rollRespawn(lib, pool, 99L, "Alice", 1, "archer").kitId());
        assertEquals("fighter", KitResolver.rollRespawn(lib, List.of("fighter"), 99L, "Alice", 1, "fighter").kitId());
    }

    @Test
    void aRespawnRollIsDeterministicPerPlayerAndIndexAndCaseInsensitive() {
        var pool = List.of("fighter", "archer", "tank", "skirmisher");
        var first = KitResolver.rollRespawn(lib, pool, 5L, "Alice", 2, null);
        assertEquals(first.kitId(), KitResolver.rollRespawn(lib, pool, 5L, "  ALICE ", 2, null).kitId());
        var kits = new HashSet<String>();
        for (int i = 1; i <= 30; i++) kits.add(KitResolver.rollRespawn(lib, pool, 5L, "Alice", i, null).kitId());
        assertTrue(kits.size() > 1);
        assertNotEquals(null, first.powerTier());
    }

    @Test
    void respawnRollErrors() {
        var pool = List.of("fighter", "archer");
        assertEquals("invalid_respawn_index", code(() -> KitResolver.rollRespawn(lib, pool, 1L, "Alice", 0, null)));
        assertEquals("invalid_player", code(() -> KitResolver.rollRespawn(lib, pool, 1L, "  ", 1, null)));
        assertEquals("invalid_seed", code(() -> KitResolver.rollRespawn(lib, pool, -1L, "Alice", 1, null)));
        assertEquals("empty_pool", code(() -> KitResolver.rollRespawn(lib, List.of(), 1L, "Alice", 1, null)));
    }
}
