package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Teams, their claims, roles, strategy and messages, and the directive each bot holds. */
class TeamBookTest {
    private long now;
    private TeamBook book;

    @BeforeEach
    void fresh() {
        now = 1_000_000;
        book = new TeamBook(() -> now);
    }

    private static Map<String, List<String>> teams(Object... kv) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            @SuppressWarnings("unchecked")
            List<String> members = (List<String>) kv[i + 1];
            m.put((String) kv[i], members);
        }
        return m;
    }

    private void redBlue() {
        book.set(teams("red", List.of("Alex", "Bo"), "blue", List.of("Cy")), "arena1", "raid", "m1", List.of(), Map.of());
    }

    @Test
    void setRegistersTeamsAndReportsThem() {
        assertFalse(book.active());
        Map<String, Object> snap = book.set(
                teams("red", List.of("Alex", "Bo"), "blue", List.of("Cy")), "arena1", "raid", "m1", List.of(), Map.of());
        assertTrue(book.active());
        assertEquals(List.of("red", "blue"), book.names());
        assertEquals("arena1", snap.get("arena"));
        assertEquals("raid", snap.get("mode"));
        assertEquals("m1", snap.get("match_id"));
        assertEquals(Map.of("arena", "arena1", "mode", "raid", "match_id", "m1"), book.metadata());
        assertEquals(List.of("red", "blue"), List.copyOf(((Map<?, ?>) snap.get("teams")).keySet()));
    }

    @Test
    void setTrimsNamesAndRefusesBadShapes() {
        book.set(teams(" red ", List.of(" Alex ")), null, null, null, List.of(), Map.of());
        assertEquals(List.of("red"), book.names());
        assertEquals(List.of("Alex"), book.membersOf("red"));
        assertThrows(IllegalArgumentException.class, () -> book.set(Map.of(), null, null, null, List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> book.set(teams(" ", List.of("A")), null, null, null, List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> book.set(teams("red", List.of()), null, null, null, List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> book.set(teams("red", List.of(" ")), null, null, null, List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> book.set(
                teams("red", List.of("Alex"), "blue", List.of("alex")), null, null, null, List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> book.set(teams("red", List.of("A")), null, null, null, List.of("green"), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> book.set(teams("red", List.of("A")), null, null, null, List.of(), Map.of("Zed", "medic")));
        assertThrows(IllegalArgumentException.class,
                () -> book.set(teams("red", List.of("A")), null, null, null, List.of(), Map.of("A", "wizard")));
        assertEquals(List.of("red"), book.names(), "a refused set leaves the old teams in place");
    }

    @Test
    void clearWithAMatchIdOnlyClearsThatMatch() {
        redBlue();
        assertFalse(book.clear("other"));
        assertTrue(book.active());
        assertTrue(book.clear("m1"));
        assertFalse(book.active());
        redBlue();
        assertTrue(book.clear(null));
        assertFalse(book.active());
        assertNull(book.metadata().get("arena"));
    }

    @Test
    void membershipIsByNameInAnyCase() {
        redBlue();
        assertEquals("red", book.teamOf("ALEX"));
        assertNull(book.teamOf("nobody"));
        assertNull(book.teamOf(null));
        assertTrue(book.sameTeam("alex", "BO"));
        assertFalse(book.sameTeam("alex", "cy"));
        assertFalse(book.sameTeam("alex", "nobody"));
        assertFalse(book.sameTeam(null, "alex"));
        assertEquals(List.of("Bo"), book.teammatesOf("alex", false));
        assertEquals(List.of("Alex", "Bo"), book.teammatesOf("alex", true));
        assertEquals(List.of("Cy"), book.enemiesOf("Alex"));
        assertEquals(List.of(), book.enemiesOf("nobody"));
        assertEquals(List.of(), book.teammatesOf("nobody", false));
        assertEquals(List.of(), book.membersOf("green"));
    }

    @Test
    void claimsAreTheTeammatesLiveTargetsUntilTheyAgeOut() {
        redBlue();
        book.claim("Alex", "u-1", "zombie", "arena1", 100);
        book.claim("bo", "u-2", "witch", "arena1", 100);
        book.claim("Cy", "u-3", "skeleton", "arena1", 100);
        assertEquals(Map.of("Bo", "u-2"), book.claimsFor("alex", 100));
        assertEquals(Map.of("Bo", "u-2"), book.claimsFor("ALEX", 100 + TeamBook.CLAIM_TTL_TICKS));
        assertEquals(Map.of(), book.claimsFor("alex", 101 + TeamBook.CLAIM_TTL_TICKS));
        book.release("bo");
        assertEquals(Map.of(), book.claimsFor("alex", 100));
        assertEquals(Map.of(), book.claimsFor("nobody", 100));
    }

    @Test
    void aClaimWithoutATargetReleases() {
        redBlue();
        book.claim("Bo", "u-2", "witch", null, 5);
        book.claim("Bo", null, null, null, 6);
        assertEquals(Map.of(), book.claimsFor("Alex", 6));
        book.claim("Stranger", "u-9", "x", null, 6);
        assertEquals(Map.of(), book.claimsFor("Stranger", 6));
    }

    @Test
    void rolesAndSoloAreKeptPerTeam() {
        book.set(teams("red", List.of("Alex", "Bo"), "blue", List.of("Cy")), null, null, null, List.of("blue"),
                Map.of("alex", "Vanguard", "BO", "medic"));
        assertEquals(Map.of("alex", "vanguard", "bo", "medic"), book.roles("red"));
        assertEquals(Map.of(), book.roles("blue"));
        assertEquals(Map.of(), book.roles("green"));
        assertFalse(book.solo("red"));
        assertTrue(book.solo("blue"));
        Map<String, Object> red = book.snapshot("red", 0);
        assertEquals(Map.of("Alex", "vanguard", "Bo", "medic"), red.get("roles"));
        assertEquals(false, red.get("solo"));
        assertEquals(true, book.snapshot("blue", 0).get("solo"));
    }

    @Test
    void aSquadIsBriefedFromTheBookAndASoloTeamIsNot() {
        book.set(Map.of("red", List.of("Ann", "Bob"), "blue", List.of("Cat", "Dan")), "duel", "waves", "m1", List.of("blue"),
                Map.of("Ann", "vanguard"));
        assertNull(book.brief("Cat", 0), "a solo team");
        assertNull(book.brief("stranger", 0));
        assertEquals(new Squad.Brief(Map.of("ann", "vanguard"), null, null, null, Map.of()), book.brief("ann", 0));
        book.strategy("red", "stack", "evoker", "bob", "captain");
        book.claim("Bob", "u1", "zombie", "duel", 5);
        assertEquals(new Squad.Brief(Map.of("ann", "vanguard"), "stack", "minecraft:evoker", "Bob", Map.of("Bob", "u1")),
                book.brief("Ann", 6));
    }

    @Test
    void strategyIsValidatedAndRecorded() {
        redBlue();
        assertNull(book.strategy("red"));
        Map<String, Object> kept = book.strategy("red", "spread", " Zombie ", "bo", "coord");
        assertEquals("spread", kept.get("mode"));
        assertEquals("minecraft:zombie", kept.get("focus"));
        assertEquals("Bo", kept.get("leader"));
        assertEquals("coord", kept.get("by"));
        assertEquals(now, kept.get("at"));
        assertEquals(kept, book.strategy("red"));
        assertEquals("minecraft:witch", book.strategy("red", "stack", "minecraft:witch", null, null).get("focus"));
        assertNull(book.strategy("red", "kite", null, null, null).get("focus"));
        assertThrows(IllegalArgumentException.class, () -> book.strategy("red", "rush", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> book.strategy("red", "stack", null, "Cy", null));
        IllegalArgumentException missing =
                assertThrows(IllegalArgumentException.class, () -> book.strategy("green", "stack", null, null, null));
        assertTrue(missing.getMessage().startsWith("not_found"));
    }

    @Test
    void planAndMessagesCollapseWhitespaceAndKeepTheLatest() {
        redBlue();
        book.plan("red", "  hit   the\n witch ", "coordinator");
        Map<String, Object> snap = book.snapshot("red", 0);
        assertEquals("hit the witch", snap.get("plan"));
        assertEquals("coordinator", snap.get("plan_by"));
        book.plan("red", "   ", "coordinator");
        assertNull(book.snapshot("red", 0).get("plan"));
        book.plan("green", "x", "y");

        book.note("red", "Alex", "  go   now ", "team");
        book.note("red", "Alex", "   ", "team");
        book.note("green", "Alex", "lost", "team");
        List<?> messages = (List<?>) book.snapshot("red", 0).get("recent_messages");
        assertEquals(1, messages.size());
        Map<?, ?> first = (Map<?, ?>) messages.get(0);
        assertEquals("go now", first.get("text"));
        assertEquals("Alex", first.get("sender"));
        assertEquals("team", first.get("channel"));
        assertEquals(now, first.get("at"));
        for (int i = 0; i < TeamBook.MESSAGE_LIMIT + 5; i++) book.note("red", "Bo", "m" + i, "team");
        List<?> capped = (List<?>) book.snapshot("red", 0).get("recent_messages");
        assertEquals(TeamBook.MESSAGE_LIMIT, capped.size());
        assertEquals("m" + (TeamBook.MESSAGE_LIMIT + 4), ((Map<?, ?>) capped.get(capped.size() - 1)).get("text"));
    }

    @Test
    void snapshotsAreIsolatedPerTeamAndShowFreshClaimsOnly() {
        redBlue();
        book.claim("Alex", "u-1", "zombie", "arena1", 100);
        book.claim("Cy", "u-3", "witch", "arena1", 0);
        Map<String, Object> red = book.snapshot("red", 100);
        assertEquals(List.of("Alex", "Bo"), red.get("members"));
        assertEquals("red", red.get("team"));
        assertEquals("arena1", red.get("arena"));
        assertEquals("m1", red.get("match_id"));
        Map<?, ?> states = (Map<?, ?>) red.get("bot_states");
        assertEquals(List.of("Alex"), List.copyOf(states.keySet()));
        Map<?, ?> alex = (Map<?, ?>) states.get("Alex");
        assertEquals("u-1", alex.get("target_uuid"));
        assertEquals("zombie", alex.get("target_label"));
        assertEquals("arena1", alex.get("arena"));
        Map<?, ?> blue = (Map<?, ?>) book.snapshot("blue", 100).get("bot_states");
        assertTrue(blue.isEmpty() || !blue.containsKey("Alex"));
        assertEquals(List.of("Cy"), List.copyOf(((Map<?, ?>) book.snapshot("blue", 0).get("bot_states")).keySet()));
        assertTrue(((Map<?, ?>) book.snapshot("blue", 4L * TeamBook.CLAIM_TTL_TICKS + 1).get("bot_states")).isEmpty());
        assertNull(book.snapshot("green", 0));
    }

    @Test
    void snapshotForANonMemberIsTheEmptyShape() {
        redBlue();
        Map<String, Object> none = book.snapshotFor("nobody", 0);
        assertNull(none.get("team"));
        assertEquals(List.of(), none.get("members"));
        assertEquals(Map.of(), none.get("roles"));
        assertEquals(Map.of(), none.get("bot_states"));
        assertEquals(List.of(), none.get("recent_messages"));
        assertEquals("arena1", none.get("arena"));
        assertEquals("red", book.snapshotFor("bo", 0).get("team"));
        assertEquals(Map.of("arena", "arena1", "mode", "raid", "match_id", "m1"),
                Map.of("arena", book.snapshotAll(0).get("arena"), "mode", book.snapshotAll(0).get("mode"),
                        "match_id", book.snapshotAll(0).get("match_id")));
    }

    @Test
    void aBotWithNoDirectiveReadsAutoAndAnOrderExpiresBackToAuto() {
        assertEquals(Directive.Mode.AUTO, book.directive("Alex").mode());
        Directive d = Directive.parse(Map.of("mode", "hold", "ttl_s", 10), "coord", book.nowMs());
        book.direct("Alex", d);
        assertEquals(Directive.Mode.HOLD, book.directive("ALEX").mode());
        now += 9_999;
        assertEquals(Directive.Mode.HOLD, book.directive("alex").mode());
        now += 1;
        assertEquals(Directive.Mode.AUTO, book.directive("alex").mode());
        assertEquals(Directive.Mode.AUTO, book.directive("Bo").mode());
    }

    @Test
    void anOrderEndsWithAutoWithTheMatchAndWhenTheNextOneStarts() {
        Directive focus = Directive.parse(Map.of("mode", "focus", "ttl_s", 0), null, book.nowMs());
        redBlue();
        book.direct("Alex", focus);
        assertFalse(book.clear("another match"));
        assertEquals(Directive.Mode.FOCUS, book.directive("Alex").mode());
        book.clear(null);
        assertEquals(Directive.Mode.AUTO, book.directive("Alex").mode());
        book.direct("Alex", focus);
        redBlue();
        assertEquals(Directive.Mode.AUTO, book.directive("Alex").mode());
        book.direct("Alex", focus);
        book.direct("Alex", Directive.AUTO);
        assertEquals(Directive.Mode.AUTO, book.directive("Alex").mode());
        book.direct("Alex", null);
        assertEquals(Directive.Mode.AUTO, book.directive("Alex").mode());
    }
}
