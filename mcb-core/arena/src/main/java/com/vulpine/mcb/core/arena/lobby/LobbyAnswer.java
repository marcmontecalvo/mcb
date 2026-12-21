package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.lobby.LobbyData.Phase;

/**
 * What a player is shown after doing something in the lobby. A wall sign answers over the hotbar; a menu button or a chat
 * command answers in chat and opens a screen with the answer on it. Whatever is null is not shown.
 *
 * @param close the player's menu goes, so it does not hide the countdown
 * @param saved the player's settings were saved
 */
public record LobbyAnswer(Menu.Line bar, String chat, String screen, Menu.Line notice, boolean close, boolean saved) {
    private static final String HOME = "home", GOOD = "green", BAD = "red";

    /** Does what {@code player} asks and says how it went. */
    public static LobbyAnswer of(Lobby lobby, String player, JsonObject payload) {
        var ask = new Ask(payload);
        var action = ask.text("action").isEmpty() ? "status" : ask.id("action");
        String message;
        try {
            message = lobby.act(player, payload, false).get("message").getAsString();
        } catch (LobbyRefusal refusal) {
            return refused(ask, refusal.getMessage(), "Lobby: " + refusal.getMessage());
        }
        if (action.equals("menu")) return new LobbyAnswer(null, null, first(ask, "then", "menu_screen"), null, false, false);
        boolean saved = action.equals("settings");
        if (station(ask)) return new LobbyAnswer(line(message, GOOD), null, null, null, false, saved);
        if (action.equals("status")) return new LobbyAnswer(null, message, HOME, null, false, false);
        if (lobby.phase() == Phase.COUNTDOWN) return new LobbyAnswer(line(message, GOOD), message, null, null, true, saved);
        return new LobbyAnswer(null, message, first(ask, "then", "menu_screen"), line(message, GOOD), false, saved);
    }

    /** The answer when the lobby itself failed. */
    public static LobbyAnswer broken(JsonObject payload) {
        return refused(new Ask(payload), "Something went wrong. Try again.", "Lobby: something went wrong.");
    }

    private static LobbyAnswer refused(Ask ask, String why, String chat) {
        if (station(ask)) return new LobbyAnswer(line(why, BAD), null, null, null, false, false);
        return new LobbyAnswer(null, chat, first(ask, "menu_screen", "then"), line(why, BAD), false, false);
    }

    private static boolean station(Ask ask) { return !ask.text("station").isEmpty() && ask.text("menu_screen").isEmpty(); }

    private static String first(Ask ask, String field, String other) {
        if (!ask.text(field).isEmpty()) return ask.text(field);
        return ask.text(other).isEmpty() ? HOME : ask.text(other);
    }

    private static Menu.Line line(String text, String color) { return new Menu.Line(text, color, false); }
}
