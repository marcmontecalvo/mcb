package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What a player is shown after doing something, by where they did it: a wall sign, the menu or a chat command. */
class LobbyAnswerTest {
    private double now = 1000;
    private final LobbyHost host = new LobbyHost("L1", List.of(new LobbyMap("crossroads", List.of("red", "blue"), 4, 16)),
        FakeStage.presets(), new FakeShelf(new LinkedHashMap<>()), new FakeStage(), () -> "g1", () -> now);

    private LobbyAnswer ask(String player, String payload) {
        JsonObject asked = JsonParser.parseString(payload.replace('\'', '"')).getAsJsonObject();
        return LobbyAnswer.of(host.lobby(), player, asked);
    }

    @Test void aSignAnswersOverTheHotbarAndOpensNoMenu() {
        var answer = ask("Ann", "{'action':'join','team':'red','station':'team_red'}");
        assertEquals(new Menu.Line("Ann joined the Red Team.", "green", false), answer.bar());
        assertNull(answer.chat());
        assertNull(answer.screen());
        assertFalse(answer.close());
    }

    @Test void aSignThatRefusesSaysSoInRed() {
        var answer = ask("Ann", "{'action':'ready','station':'ready'}");
        assertEquals("red", answer.bar().color());
        assertNull(answer.chat());
        assertNull(answer.screen());
    }

    @Test void theMenuGoesWhereTheButtonSaysAndNamesWhatHappened() {
        var answer = ask("Ann", "{'action':'join','team':'red','menu_screen':'teams','then':'team_red'}");
        assertEquals("team_red", answer.screen());
        assertEquals(new Menu.Line("Ann joined the Red Team.", "green", false), answer.notice());
        assertEquals("Ann joined the Red Team.", answer.chat());
        assertNull(answer.bar());
    }

    @Test void aRefusedButtonStaysOnItsScreen() {
        var answer = ask("Ann", "{'action':'join','team':'pink','menu_screen':'teams','then':'team_pink'}");
        assertEquals("teams", answer.screen());
        assertEquals("red", answer.notice().color());
        assertEquals("Lobby: " + answer.notice().text(), answer.chat());
    }

    @Test void aChatCommandShowsTheHome() {
        assertEquals("home", ask("Ann", "{'action':'join','team':'red'}").screen());
        assertEquals("home", ask("Ann", "{'action':'join','team':'pink'}").screen());
    }

    @Test void theStatusIsReadInChatNotOverTheMenu() {
        var answer = ask("Ann", "{'action':'status'}");
        assertEquals(host.lobby().statusText(), answer.chat());
        assertEquals("home", answer.screen());
        assertNull(answer.notice());
    }

    @Test void openingTheMenuSaysNothing() {
        var answer = ask("Ann", "{'action':'menu','then':'settings'}");
        assertEquals("settings", answer.screen());
        assertNull(answer.notice());
        assertNull(answer.chat());
        assertEquals("home", ask("Ann", "{'action':'menu'}").screen());
    }

    @Test void theCountdownIsNotHiddenBehindTheMenu() {
        host.report(JsonParser.parseString("{\"bots\":[]}").getAsJsonObject());
        ask("Ann", "{'action':'join','team':'red'}");
        ask("Ben", "{'action':'join','team':'blue'}");
        ask("Ann", "{'action':'ready'}");
        var answer = ask("Ben", "{'action':'ready','menu_screen':'home'}");
        assertEquals(LobbyState.Phase.COUNTDOWN, LobbyState.parse(host.lobby().snapshot()).phase());
        assertTrue(answer.close());
        assertNull(answer.screen());
        assertEquals("green", answer.bar().color());
        assertEquals(answer.bar().text(), answer.chat());
    }

    @Test void onlySavedSettingsAreSaved() {
        ask("Ann", "{'action':'join','team':'red'}");
        assertFalse(ask("Ann", "{'action':'unready'}").saved());
        assertTrue(ask("Ann", "{'action':'settings','menu_screen':'settings'}").saved());
        ask("Ben", "{'action':'join','team':'blue'}");
        assertFalse(ask("Ben", "{'action':'settings','mode':'waves','menu_screen':'settings'}").saved());
    }

    @Test void aFaultIsToldWithoutItsDetails() {
        var asked = JsonParser.parseString("{\"action\":\"join\",\"menu_screen\":\"teams\"}").getAsJsonObject();
        var answer = LobbyAnswer.broken(asked);
        assertEquals("teams", answer.screen());
        assertEquals("Something went wrong. Try again.", answer.notice().text());
        assertEquals("Lobby: something went wrong.", answer.chat());
    }
}
