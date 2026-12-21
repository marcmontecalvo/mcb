package com.vulpine.mcb.arena;

import com.vulpine.mcb.core.arena.lobby.LobbyDesk;
import com.vulpine.mcb.core.arena.lobby.Menu;
import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The lobby's game menu without Minecraft (checked by ArenaLobbyMenuTest): the click tokens a dialog sends back, the submit
 * merge, and each player's menu as last shown (docs/LOBBY_MENU.md). The words and the rules are {@code core.arena.lobby}'s:
 * a click that changes anything is passed on to the lobby.
 */
public final class ArenaLobbyMenu {
    private ArenaLobbyMenu() {}

    /** The custom click id every menu button sends. */
    public static final String CLICK_ID = "mcb:menu";
    /**
     * The click payload key holding the token. Input keys match {@code [a-z_]}, so a dynamic (submit) click's input
     * values can never overwrite it.
     */
    public static final String TOKEN_KEY = "@t";
    /**
     * The payload keys of the static datapack dialog (Quick Actions on G, the pause screen), which carries no token:
     * {@code {"open": "<screen>"}} opens that screen of the menu ({@code true}: its home), {@code {"do": "<action>"}}
     * asks one of {@link #QUICK_ACTIONS} the way a station sign does (the lobby answers on the action bar).
     */
    public static final String OPEN_KEY = "open", DO_KEY = "do";
    public static final Set<String> QUICK_ACTIONS = Set.of("ready_toggle");
    /** The {@code station} a quick action dispatches with (there is no sign to name). */
    public static final String QUICK_STATION = "quick_actions";
    /** Tokens of the mod's own notices: close the dialog, or open the menu again. */
    public static final String CLOSE_TOKEN = "!close", OPEN_TOKEN = "!open";
    public static final String NOT_HERE = "The game menu is only on the arena server.";

    static final Pattern SCREEN = Pattern.compile("[a-z0-9_]{1,32}");
    private static final Pattern INDEX = Pattern.compile("[0-9]{1,2}");

    // ---- clicks

    public static String token(String screen, int index) { return screen + "#" + index; }

    public static String exitToken(String screen) { return screen + "#x"; }

    /** What a click asks for: show a screen, dispatch a payload to the lobby, close the dialog, open the menu, or nothing. */
    public sealed interface Click permits Go, Dispatch, Close, Open, Ignored {}

    public record Go(String screen) implements Click {}

    /** {@code payload} already carries {@link LobbyDesk#MENU_SCREEN} (and a submit's input values). */
    public record Dispatch(String screen, Map<String, Object> payload) implements Click {}

    public record Close() implements Click {}

    /** Open the menu at {@code screen} (null: its home). */
    public record Open(String screen) implements Click {}

    public record Ignored(String why) implements Click {}

    /**
     * A click from the static datapack dialog (no token): {@code {"open": "<screen>"}} opens that screen (any other open
     * value, the older {@code true}, opens home); {@code {"do": "<action>"}} dispatches a {@link #QUICK_ACTIONS} action as
     * {@code {"action": ..., "station": QUICK_STATION}}, so the answer comes on the action bar and no menu opens.
     */
    public static Click quick(Map<String, Object> values) {
        if (values.containsKey(OPEN_KEY)) {
            return values.get(OPEN_KEY) instanceof String s && SCREEN.matcher(s).matches() ? new Open(s) : new Open(null);
        }
        if (values.get(DO_KEY) instanceof String action) {
            if (!QUICK_ACTIONS.contains(action)) return new Ignored("not a quick action: " + action);
            var payload = new LinkedHashMap<String, Object>();
            payload.put("action", action);
            payload.put("station", QUICK_STATION);
            return new Dispatch(null, Collections.unmodifiableMap(payload));
        }
        return new Ignored("not a menu click");
    }

    /**
     * Resolves a click token ({@code <screen>#<button index>}, {@code <screen>#x} for the exit button, or one of the mod's
     * own tokens) against the screen the player was shown ({@code shown}) or, for one never shown, their menu. The
     * payload always comes from the mod's copy, never from the client; a submit takes the input values the client sent.
     */
    public static Click resolve(Map<String, Screen> shown, Menu menu, String token, Map<String, Object> values) {
        if (token == null) return new Ignored("no token");
        if (token.equals(OPEN_TOKEN)) return new Open(null);
        if (token.equals(CLOSE_TOKEN)) return new Close();
        int hash = token.lastIndexOf('#');
        if (hash <= 0) return new Ignored("bad token " + token);
        String id = token.substring(0, hash), index = token.substring(hash + 1);
        if (!SCREEN.matcher(id).matches()) return new Ignored("bad token " + token);
        var screen = shown.get(id);
        if (screen == null && menu != null) screen = menu.screens().get(id);
        if (screen == null) return new Ignored("unknown screen " + id);
        Button button;
        if (index.equals("x")) button = screen.exit();
        else {
            if (!INDEX.matcher(index).matches()) return new Ignored("bad token " + token);
            int i = Integer.parseInt(index);
            if (i >= screen.buttons().size()) return new Ignored("no button " + token);
            button = screen.buttons().get(i);
        }
        return switch (button.kind()) {
            case GO -> new Go(button.target());
            case CLOSE -> new Close();
            case ACTION -> new Dispatch(id, withScreen(new LinkedHashMap<>(button.payload()), id));
            case SUBMIT -> {
                var merged = merge(screen, button.payload(), values);
                yield merged == null ? new Ignored("bad input values for " + token) : new Dispatch(id, withScreen(merged, id));
            }
        };
    }

    private static Map<String, Object> withScreen(LinkedHashMap<String, Object> payload, String screen) {
        payload.put(LobbyDesk.MENU_SCREEN, screen);
        return Collections.unmodifiableMap(payload);
    }

    /**
     * The submit payload with each input's value under its key: a dropdown's option id, a toggle's bool, a text's string,
     * a slider's int (snapped to its steps). Null when a value is missing or not what the input allows.
     */
    static LinkedHashMap<String, Object> merge(Screen screen, Map<String, Object> payload, Map<String, Object> values) {
        var out = new LinkedHashMap<String, Object>(payload);
        for (var input : screen.inputs()) {
            Object raw = values == null ? null : values.get(input.key());
            Object value = switch (input) {
                case Menu.Dropdown d -> raw instanceof String s && d.has(s) ? s : null;
                case Menu.Toggle t -> raw instanceof Boolean b ? b
                        : raw instanceof Number n && (n instanceof Byte || n instanceof Short || n instanceof Integer || n instanceof Long)
                        ? n.longValue() != 0 : null;
                case Menu.Text t -> raw instanceof String s && s.length() <= t.maxLength() ? s : null;
                case Menu.Slider s -> raw instanceof Number n && Double.isFinite(n.doubleValue()) ? s.snap(n.doubleValue()) : null;
            };
            if (value == null) return null;
            out.put(input.key(), value);
        }
        return out;
    }

    // ---- each player's menu

    /** One player's menu as last drawn, and the screens as last shown to them. */
    public static final class Session {
        private Menu menu;
        private final Map<String, Screen> shown = new HashMap<>();

        public Menu menu() { return menu; }

        /** The menu as drawn now. A click on a screen already shown still means what that screen said. */
        public void menu(Menu menu) { this.menu = menu; }

        /** The screen to show for {@code id}: itself when the menu has it, else the menu's home; null without a menu. */
        public String target(String id) {
            if (menu == null) return null;
            return id != null && menu.screens().containsKey(id) ? id : menu.home();
        }

        /** The screen {@code id}, remembered as what the player now sees. */
        public Screen showing(String id) {
            if (menu == null) return null;
            var screen = menu.screens().get(id);
            if (screen != null) shown.put(id, screen);
            return screen;
        }

        public Click click(String token, Map<String, Object> values) { return resolve(shown, menu, token, values); }
    }

    /** Sessions by lower-case player name. */
    public static final class Sessions {
        private final Map<String, Session> byName = new HashMap<>();

        static String key(String name) { return name.toLowerCase(Locale.ROOT); }

        public Session get(String name) { return byName.get(key(name)); }

        public Session of(String name) { return byName.computeIfAbsent(key(name), k -> new Session()); }

        public void drop(String name) { byName.remove(key(name)); }

        public void clear() { byName.clear(); }
    }
}
