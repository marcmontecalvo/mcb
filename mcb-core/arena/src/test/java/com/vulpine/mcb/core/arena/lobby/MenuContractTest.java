package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Kind;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** What the mod's dialogs, signs and boards can draw, and words a child can read: held to in every recorded state and with long names. */
class MenuContractTest {
    private static final Set<String> COLORS = Set.of("black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold",
            "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white");
    /** Shorthand, ids and ellipses that must not reach a player. */
    private static final List<Pattern> BANNED = List.of("#\\d", "\\brev\\b", "Elim", "\\bP:\\d", "NoMob", "\\.\\.\\.", "…", "\\bid\\b")
            .stream().map(Pattern::compile).toList();

    @Test
    void everyMenuObeysTheLimitsAndReadsPlainly() {
        for (var c : LobbyJson.cases()) {
            var state = LobbyState.parse(c.getAsJsonObject("state"));
            for (var player : c.getAsJsonObject("menus").keySet()) {
                var menu = MenuScreens.menuFor(state, player, LobbyJson.kits(c), new SettingsDraft(LobbyJson.values(c.get("draft"))));
                limits(menu);
                for (var text : texts(menu)) for (var banned : BANNED) assertFalse(banned.matcher(text).find(), banned + " in " + text);
            }
        }
    }

    @Test
    void everyButtonShowsItsWholeLabel() {
        var cut = new TreeSet<String>();
        for (var c : LobbyJson.cases()) {
            var state = LobbyState.parse(c.getAsJsonObject("state"));
            for (var player : c.getAsJsonObject("menus").keySet()) {
                var menu = MenuScreens.menuFor(state, player, LobbyJson.kits(c), new SettingsDraft(LobbyJson.values(c.get("draft"))));
                menu.screens().forEach((id, screen) -> {
                    for (var button : screen.buttons()) {
                        int room = (button.width() > 0 ? button.width() : DIALOG_BUTTON_WIDTH) - 2 * BUTTON_MARGIN;
                        if (Widgets.pixels(button.label()) > room) cut.add(id + ": " + button.label() + " (" + Widgets.pixels(button.label()) + " of " + room + ")");
                    }
                });
            }
        }
        assertEquals(Set.of(), cut);
    }

    /** The dialog's own button width, and the space a client keeps free on each side of a button's text. */
    private static final int DIALOG_BUTTON_WIDTH = 150, BUTTON_MARGIN = 2;

    @Test
    void namesAndReasonsOfAnyLengthAreCutToTheLimits() {
        var o = LobbyJson.cases().getFirst().getAsJsonObject("state").deepCopy();
        var name = "👑".repeat(300);
        o.addProperty("phase", "open");
        o.addProperty("host", name);
        o.addProperty("last_start_error", name);
        o.addProperty("last_change_reason", name);
        var reasons = new JsonArray();
        for (int i = 0; i < 40; i++) reasons.add(name + i);
        o.add("blocking_reasons", reasons);
        var watchers = new JsonArray();
        for (int i = 0; i < 40; i++) watchers.add(name + i);
        o.add("spectators", watchers);
        var bots = new JsonObject();
        for (int i = 0; i < 60; i++) {
            var bot = new JsonObject();
            bot.addProperty("bot_id", "b".repeat(100) + i);
            bot.addProperty("name", name);
            bot.addProperty("team", name);
            bot.addProperty("status", "failed");
            bot.addProperty("error", name);
            bots.add("b" + i, bot);
        }
        o.add("bots", bots);
        var state = LobbyState.parse(o);
        limits(MenuScreens.menuFor(state, name, List.of(), SettingsDraft.NONE));
        var board = FloatingBoard.of(state);
        assertTrue(board.size() <= FloatingBoard.LINES);
        for (var line : board) assertTrue(length(line.text()) <= FloatingBoard.CHARS);
        assertTrue(length(LobbySidebar.of(state).title()) <= 64);
    }

    @Test
    void signsFitASignInEveryState() {
        for (var c : LobbyJson.cases())
            StationSigns.of(LobbyState.parse(c.getAsJsonObject("state"))).forEach((id, lines) -> {
                assertTrue(lines.size() <= StationSigns.LINES, id);
                for (var line : lines) {
                    assertTrue(length(line.text()) <= StationSigns.CHARS, line.text());
                    assertTrue(COLORS.contains(line.color()), line.color());
                }
            });
    }

    @Test
    void aMenuOpensOnAScreenItHasAndElseOnItsHome() {
        var c = LobbyJson.cases().getFirst();
        var menu = MenuScreens.menuFor(LobbyState.parse(c.getAsJsonObject("state")), "Nobody Special", List.of(), SettingsDraft.NONE);
        assertEquals("teams", menu.target("teams"));
        assertEquals("home", menu.target("settings"), "a host screen, for a player who is not the host");
        assertEquals("home", menu.target(null));
    }

    // ---- the limits

    private static void limits(Menu menu) {
        assertTrue(menu.screens().containsKey(menu.home()));
        assertTrue(menu.screens().size() <= Menu.MAX_SCREENS, "screens: " + menu.screens().size());
        menu.screens().forEach((id, screen) -> {
            assertTrue(id.matches("[a-z0-9_]{1,32}"), id);
            screen(menu, screen);
        });
    }

    private static void screen(Menu menu, Screen screen) {
        assertTrue(length(screen.title()) >= 1 && length(screen.title()) <= Menu.MAX_TITLE, screen.title());
        assertTrue(screen.body().size() <= Menu.MAX_BODY && screen.inputs().size() <= Menu.MAX_INPUTS
                && screen.buttons().size() <= Menu.MAX_BUTTONS, screen.title());
        assertTrue(screen.columns() >= 1 && screen.columns() <= 3);
        for (var line : screen.body()) {
            assertTrue(length(line.text()) <= Menu.MAX_LINE, line.text());
            assertTrue(COLORS.contains(line.color()), line.color());
        }
        var keys = new HashSet<String>();
        for (var input : screen.inputs()) {
            assertTrue(input.key().matches("[a-z_]{1,32}") && keys.add(input.key()), input.key());
            assertTrue(length(input.label()) <= Menu.MAX_INPUT_LABEL);
            switch (input) {
                case Menu.Dropdown d -> {
                    assertTrue(!d.options().isEmpty() && d.options().size() <= Menu.MAX_OPTIONS);
                    assertTrue(d.has(d.initial()), d.initial());
                    for (var option : d.options())
                        assertTrue(length(option.id()) <= Menu.MAX_OPTION_ID && length(option.label()) <= Menu.MAX_INPUT_LABEL);
                }
                case Menu.Text t -> assertTrue(t.maxLength() >= 1 && t.maxLength() <= 32 && length(t.initial()) <= t.maxLength());
                case Menu.Slider s -> assertTrue(s.min() < s.max() && s.step() >= 1 && s.initial() >= s.min() && s.initial() <= s.max());
                case Menu.Toggle t -> { }
            }
        }
        for (var button : screen.buttons()) button(menu, button);
        button(menu, screen.exit());
    }

    private static void button(Menu menu, Button button) {
        assertTrue(length(button.label()) >= 1 && length(button.label()) <= Menu.MAX_LABEL, button.label());
        assertTrue(button.tooltip() == null || length(button.tooltip()) <= Menu.MAX_TIP);
        assertTrue(COLORS.contains(button.color()), button.color());
        assertTrue(button.width() == 0 || button.width() >= 40 && button.width() <= 300);
        boolean dispatches = button.kind() == Kind.ACTION || button.kind() == Kind.SUBMIT;
        if (button.kind() == Kind.GO) assertTrue(menu.screens().containsKey(button.target()), button.label() + " to " + button.target());
        else assertNull(button.target());
        assertEquals(dispatches, !button.payload().isEmpty(), button.label());
        if (dispatches) assertNotNull(button.payload().get("action"));
        button.payload().forEach((key, value) -> {
            assertTrue(key.matches("[a-z_]{1,32}"), key);
            assertTrue(value instanceof Integer || value instanceof Boolean
                    || value instanceof String s && length(s) <= Menu.MAX_PAYLOAD_TEXT, key + "=" + value);
        });
        if (dispatches && button.payload().get("then") instanceof String then) assertTrue(menu.screens().containsKey(then), then);
    }

    private static List<String> texts(Menu menu) {
        var out = new ArrayList<String>();
        for (var screen : menu.screens().values()) {
            out.add(screen.title());
            for (var line : screen.body()) out.add(line.text());
            for (var input : screen.inputs()) {
                out.add(input.label());
                if (input instanceof Menu.Dropdown d) for (var option : d.options()) out.add(option.label());
            }
            for (var button : screen.buttons()) {
                out.add(button.label());
                if (button.tooltip() != null) out.add(button.tooltip());
            }
            out.add(screen.exit().label());
        }
        return out;
    }

    private static int length(String text) { return text.codePointCount(0, text.length()); }
}
