package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The lobby as the mod keeps it: the last state it was sent and the host's unsaved settings. */
class LobbyDeskTest {
    private final LobbyDesk desk = new LobbyDesk();

    private static JsonObject open(int revision, String... ready) { return LobbyEventsTest.snapshot(revision, "open", "", ready); }

    private static LobbyState hostedBy(String host, int revision) {
        var o = open(revision);
        if (host == null) o.add("host", JsonNull.INSTANCE);
        else o.addProperty("host", host);
        return LobbyState.parse(o);
    }

    private LobbyEvents update(JsonObject snapshot) { return desk.update(LobbyState.parse(snapshot)); }

    private Menu menu(String player) { return desk.menu(player, List.of()); }

    /** The settings screen offers to forget changes only when there are some. */
    private boolean unsaved(String player) {
        return menu(player).screens().get("settings").exit().label().equals("Cancel");
    }

    @Test
    void thereIsNoMenuBeforeTheFirstState() {
        assertNull(desk.state());
        assertNull(menu("Ann"));
        assertEquals("settings", desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "uneven", true)), "and a click does no harm");
        desk.saved("Ann");
        update(open(1));
        assertFalse(unsaved("Ann"));
    }

    @Test
    void aNewStateSaysWhatItChangesOnceAndTheFirstIsNoNews() {
        assertSame(LobbyEvents.NONE, update(LobbyEventsTest.snapshot(1, "running", "")));
        var end = update(LobbyEventsTest.snapshot(2, "recap", ""));
        assertEquals(List.of("Ann", "Bob", "Cy"), end.results());
        assertTrue(end.stripGear());
        assertEquals(LobbyEvents.NONE, update(LobbyEventsTest.snapshot(2, "recap", "")));
        assertEquals(LobbyState.Phase.RECAP, desk.state().phase());
    }

    @Test
    void theHostsClicksAddUpInTheirOwnMenuOnly() {
        update(open(1));
        assertFalse(unsaved("Ann"));
        assertEquals("settings", desk.draft("ann", Map.of("action", SettingsDraft.CHANGE, "uneven", true, "then", "settings")));
        assertEquals("team_kits", desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "reroll", true, "then", "team_kits")));
        assertTrue(unsaved("ANN"));
        assertEquals(MenuScreens.menuFor(desk.state(), "Ann", List.of(), new SettingsDraft(Map.of("uneven", true, "reroll", true))), menu("Ann"));
        assertEquals(MenuScreens.menuFor(desk.state(), "Bob", List.of(), SettingsDraft.NONE), menu("Bob"));
    }

    @Test
    void someoneElsesClickChangesNothingButStillShowsAScreen() {
        update(open(1));
        assertEquals("settings", desk.draft("Bob", Map.of("action", SettingsDraft.CHANGE, "uneven", true)));
        assertFalse(unsaved("Ann"));
        desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "uneven", true));
        assertEquals("home", desk.draft("Bob", Map.of("action", SettingsDraft.CANCEL)));
        assertTrue(unsaved("Ann"), "only the host cancels their changes");
    }

    @Test
    void theScreenAfterAClickIsTheNamedOneElseTheOneItCameFrom() {
        update(open(1));
        assertEquals("respawns", desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "menu_screen", "respawns")));
        assertEquals("settings", desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "then", " ", "menu_screen", 3)));
        assertEquals("settings", desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "then", "settings", "menu_screen", "respawns")));
        assertEquals("home", desk.draft("Ann", Map.of("action", SettingsDraft.CANCEL, "menu_screen", "settings")));
    }

    @Test
    void anyOtherActionIsTheLobbysToAnswer() {
        update(open(1));
        assertNull(desk.draft("Ann", Map.of("action", "settings", "uneven", true)));
        assertNull(desk.draft("Ann", Map.of("uneven", true)));
        assertFalse(unsaved("Ann"));
    }

    @Test
    void cancelAndASaveForgetTheChanges() {
        update(open(1));
        desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "uneven", true));
        assertEquals("home", desk.draft("Ann", Map.of("action", SettingsDraft.CANCEL, "then", "home")));
        assertFalse(unsaved("Ann"));
        desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "uneven", true));
        desk.saved("Bob");
        assertTrue(unsaved("Ann"), "someone else's save is not the host's");
        desk.saved("ann");
        assertFalse(unsaved("Ann"));
    }

    @Test
    void theChangesStayWhileTheHostDoesAndGoWithTheRole() {
        update(open(1));
        desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "uneven", true));
        update(open(2, "Bob"));
        assertTrue(unsaved("Ann"));
        desk.update(hostedBy("Bob", 3));
        assertFalse(unsaved("Bob"), "the next host does not take them over");
        desk.update(hostedBy("Ann", 4));
        assertFalse(unsaved("Ann"));
        desk.draft("Ann", Map.of("action", SettingsDraft.CHANGE, "uneven", true));
        desk.update(hostedBy(null, 5));
        desk.update(hostedBy("Ann", 6));
        assertFalse(unsaved("Ann"));
    }
}
