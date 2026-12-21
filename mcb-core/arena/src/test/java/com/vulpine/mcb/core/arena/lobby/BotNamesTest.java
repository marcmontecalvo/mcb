package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashSet;
import java.util.Map;

import org.junit.jupiter.api.Test;

class BotNamesTest {
    private final BotNames names = new BotNames(Map.of("mcbot2", "Rex"));

    @Test void botsAreNumberedUntilRenamed() {
        assertEquals("MCBot", names.nameFor("default"));
        assertEquals("Rex", names.nameFor("mcbot2"));
        assertEquals("MCBot3", names.nameFor("mcbot3"));
        assertEquals("default", names.idFor("mcbot"));
        assertEquals("mcbot2", names.idFor("REX"));
        assertNull(names.idFor("MCBot2"), "that bot is called Rex now");
        assertNull(names.idFor("Ann"));
    }

    @Test void aRenameKeepsNamesApart() {
        assertEquals(Map.of(), names.rename("mcbot2", "MCBot2").renamed());
        assertEquals("Max", names.rename("default", "Max").nameFor("default"));
        assertThrows(LobbyRefusal.class, () -> names.rename("default", "rex"));
        assertThrows(LobbyRefusal.class, () -> names.rename("default", "no spaces"));
    }

    @Test void thereIsAnEndToTheBots() {
        var taken = new HashSet<String>();
        for (int n = 1; n <= 99; n++) taken.add(BotNames.nextId(taken));
        assertEquals(99, taken.size());
        assertThrows(LobbyRefusal.class, () -> BotNames.nextId(taken));
    }
}
