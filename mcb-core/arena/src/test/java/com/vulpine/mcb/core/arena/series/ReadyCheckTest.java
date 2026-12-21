package com.vulpine.mcb.core.arena.series;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReadyCheckTest {
    private final FakeField field = new FakeField();
    private final List<String> notes = new ArrayList<>();

    private ReadyCheck check(String... names) { return new ReadyCheck(field, List.of(names), "Arena duel", notes::add); }

    @Test
    void eachPersonIsToldOnceAndTheMatchWaitsForAll() {
        field.join("Ann");
        field.join("Ben");
        field.bot("MCBot");
        var check = check("Ann", "Ben", "MCBot");
        assertFalse(check.look());
        assertFalse(check.look());
        assertEquals(List.of("Ann < Arena duel is waiting for you: type /mcb ready (or ready in chat) when you are set.",
                "Ben < Arena duel is waiting for you: type /mcb ready (or ready in chat) when you are set."), field.said);
        assertEquals(List.of("Waiting for Ann, Ben to type /mcb ready."), notes);
        field.said.clear();
        check.heard("ann");
        assertFalse(check.look());
        assertEquals(List.of("Ann < Ready. Waiting for Ben."), field.said);
        field.said.clear();
        check.heard("Ben");
        assertTrue(check.look());
        assertEquals(List.of("Ann < Everyone is ready: the match starts.", "Ben < Everyone is ready: the match starts."), field.said);
    }

    @Test
    void whoLeavesMustBeReadyAgainAndIsGreetedAgain() {
        field.join("Ann");
        field.join("Ben");
        var check = check("Ann", "Ben");
        check.look();
        check.heard("Ann");
        check.look();
        field.people.remove("ann");
        check.look();
        assertEquals("Waiting for Ann to join the server.", notes.getLast());
        field.join("Ann");
        field.said.clear();
        check.heard("Ben");
        assertFalse(check.look());
        assertEquals("Waiting for Ann to type /mcb ready.", notes.getLast());
        assertTrue(field.said.stream().anyMatch(l -> l.startsWith("Ann < Arena duel is waiting")), field.said.toString());
        assertTrue(field.said.contains("Ben < Ready. Waiting for Ann."), field.said.toString());
    }

    @Test
    void theDeadAreWaitedForUntilTheyRespawn() {
        field.join("Ann");
        field.dead("Ann");
        var check = check("Ann");
        check.look();
        check.heard("Ann");
        assertFalse(check.look());
        assertEquals(List.of("Waiting for Ann to respawn."), notes);
        assertEquals("Ann has not respawned", check.missing());
        field.join("Ann");
        assertTrue(check.look());
    }

    @Test
    void whatIsMissingNamesEveryReason() {
        field.join("Ben");
        field.join("Cat");
        field.dead("Cat");
        var check = check("Ann", "Ben", "Cat");
        check.look();
        assertEquals("Ann has not joined; Cat has not respawned; Ben has not typed /mcb ready", check.missing());
    }

    @Test
    void someoneElseSayingReadyCountsForNobodyAndBotsAloneStartAtOnce() {
        field.bot("MCBot");
        var check = check("MCBot");
        check.heard("Zed");
        assertTrue(check.look());
        assertTrue(field.said.isEmpty());
        assertNull(notes.isEmpty() ? null : notes.getFirst());
    }
}
