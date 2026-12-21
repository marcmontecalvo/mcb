package com.vulpine.mcb.arena;

import static com.vulpine.mcb.arena.ArenaRequests.bad;
import static com.vulpine.mcb.arena.ArenaRequests.bounded;
import static com.vulpine.mcb.arena.ArenaRequests.color;
import static com.vulpine.mcb.arena.ArenaRequests.name;
import static com.vulpine.mcb.arena.ArenaRequests.only;
import static com.vulpine.mcb.arena.ArenaRequests.text;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.lobby.LobbyDesk;
import com.vulpine.mcb.core.arena.lobby.LobbyState;
import com.vulpine.mcb.core.arena.lobby.LobbyStateException;
import com.vulpine.mcb.core.arena.lobby.Menu;
import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * The lobby's game menu without Minecraft (checked by ArenaLobbyMenuTest): the {@code arena_lobby_view} request
 * (docs/LOBBY_MENU.md), the click tokens a dialog sends back, the submit merge, and each player's menu as last shown.
 * The words are {@code core.arena.lobby}'s, drawn from the lobby state the request carries; the rules are the lobby's,
 * which a click that changes anything is passed on to.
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
     * dispatches one of {@link #QUICK_ACTIONS} the way a station sign does (the lobby answers on the action bar).
     */
    public static final String OPEN_KEY = "open", DO_KEY = "do";
    public static final Set<String> QUICK_ACTIONS = Set.of("ready_toggle");
    /** The {@code station} a quick action dispatches with (there is no sign to name). */
    public static final String QUICK_STATION = "quick_actions";
    /** Tokens of the mod's own notices: close the dialog, or open the menu again. */
    public static final String CLOSE_TOKEN = "!close", OPEN_TOKEN = "!open";
    /** How long a click waits for the lobby's show before the screen comes back with {@link #NO_ANSWER}. */
    public static final int ANSWER_TICKS = 60;
    public static final String NO_ANSWER = "The game didn't answer. Try again.";
    public static final String LOADING = "Loading the game menu…";
    public static final String NOT_HERE = "The game menu is only on the arena server.";

    public static final int MAX_NOTICE = 200, MAX_PLAYERS = 64;
    static final Pattern SCREEN = Pattern.compile("[a-z0-9_]{1,32}");
    private static final Pattern INDEX = Pattern.compile("[0-9]{1,2}");

    // ---- the request

    /** A screen to open for a player (their home when their menu lacks it), with a notice over it (null for none). */
    public record Show(String screen, Menu.Line notice) {}

    /**
     * One {@code arena_lobby_view}: the lobby's {@code state}, and the answers to what players did. {@code show} opens
     * screens, {@code close} shuts menus, {@code actionbar} is a line over a player's hotbar (notices are never bold),
     * and {@code saved} names the players whose settings were saved, so nothing of theirs is unsaved any more.
     */
    public record View(String name, LobbyState state, Map<String, Show> show, List<String> close, Map<String, Menu.Line> actionbar,
                       List<String> saved) {}

    /**
     * Strict about the request (an unknown field is a bad_request), and about what the menus need of the state. A state
     * field nothing draws is let through: the state is the lobby's whole snapshot.
     */
    public static View parseView(JsonObject request) {
        only(request, Set.of("name", "state", "show", "close", "actionbar", "saved"));
        String name = name(request);
        if (!name.equals(ArenaLobbyStations.LOBBY_ARENA)) throw bad("name must be " + ArenaLobbyStations.LOBBY_ARENA + ": only the lobby has a game menu");
        var state = state(object(request.get("state"), "state"));
        var show = players(request, "show", ArenaLobbyMenu::show);
        var close = request.has("close") ? names(request.get("close"), "close") : List.<String>of();
        var actionbar = players(request, "actionbar", ArenaLobbyMenu::notice);
        var saved = request.has("saved") ? names(request.get("saved"), "saved") : List.<String>of();
        return new View(name, state, show, close, actionbar, saved);
    }

    private static LobbyState state(JsonObject o) {
        try { return LobbyState.parse(o); }
        catch (LobbyStateException e) { throw bad("state." + e.getMessage()); }
    }

    /** The optional field {@code field}: an object of at most {@link #MAX_PLAYERS} player names, in its order. */
    private static <T> Map<String, T> players(JsonObject request, String field, BiFunction<JsonElement, String, T> parse) {
        if (!request.has(field)) return Map.of();
        var o = object(request.get(field), field);
        if (o.size() > MAX_PLAYERS) throw bad(field + " holds at most " + MAX_PLAYERS + " players");
        var out = new LinkedHashMap<String, T>();
        for (var entry : o.entrySet()) {
            String player = player(entry.getKey(), field);
            out.put(player, parse.apply(entry.getValue(), field + "." + player));
        }
        return Collections.unmodifiableMap(out);
    }

    private static Show show(JsonElement e, String where) {
        var o = object(e, where);
        fields(o, Set.of("screen", "notice"), where);
        String screen = screenId(o.get("screen"), where + ".screen");
        return new Show(screen, o.has("notice") ? notice(o.get("notice"), where + ".notice") : null);
    }

    /** A notice: {@code {"text", "color"}}, never bold. */
    private static Menu.Line notice(JsonElement e, String where) {
        var n = object(e, where);
        fields(n, Set.of("text", "color"), where);
        return new Menu.Line(bounded(text(n, "text"), where + ".text", MAX_NOTICE), color(n, where), false);
    }

    private static List<String> names(JsonElement e, String where) {
        var list = array(e, where);
        if (list.size() > MAX_PLAYERS) throw bad(where + " holds at most " + MAX_PLAYERS + " player names");
        var out = new ArrayList<String>();
        for (var n : list) {
            if (!n.isJsonPrimitive() || !n.getAsJsonPrimitive().isString()) throw bad(where + " holds a bad player name");
            out.add(player(n.getAsString(), where));
        }
        return List.copyOf(out);
    }

    private static String player(String name, String where) {
        if (!ArenaRequests.PLAYER.matcher(name).matches()) throw bad(where + " holds a bad player name " + name);
        return name;
    }

    private static String screenId(JsonElement e, String where) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString() || !SCREEN.matcher(e.getAsString()).matches())
            throw bad(where + " must be a screen id matching " + SCREEN.pattern());
        return e.getAsString();
    }

    private static JsonObject object(JsonElement e, String where) {
        if (e == null || !e.isJsonObject()) throw bad(where + " must be an object");
        return e.getAsJsonObject();
    }

    private static JsonArray array(JsonElement e, String where) {
        if (e == null || !e.isJsonArray()) throw bad(where + " must be a list");
        return e.getAsJsonArray();
    }

    private static void fields(JsonObject o, Set<String> allowed, String where) {
        for (var key : o.keySet()) if (!allowed.contains(key)) throw bad(where + " has unknown field " + key);
    }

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

    /** One player's menu as last drawn, the screens as last shown to them, and the click waiting for the lobby's answer. */
    public static final class Session {
        private Menu menu;
        private final Map<String, Screen> shown = new HashMap<>();
        /** The screen whose click waits for an answer ("" for a menu asked for and not yet come), else null. */
        private String pending;
        private int deadline;

        public Menu menu() { return menu; }

        /** The menu as drawn now. A click on a screen already shown still means what that screen said. */
        public void menu(Menu menu) { this.menu = menu; }

        /** The screen to show for {@code id}: itself when the menu has it, else the menu's home; null without a menu. */
        public String target(String id) {
            if (menu == null) return null;
            return id != null && menu.screens().containsKey(id) ? id : menu.home();
        }

        /** The screen {@code id}, remembered as what the player now sees; a showing answers any waiting click. */
        public Screen showing(String id) {
            pending = null;
            if (menu == null) return null;
            var screen = menu.screens().get(id);
            if (screen != null) shown.put(id, screen);
            return screen;
        }

        /** A click at tick {@code now}: a dispatch starts the wait for an answer (a second one while waiting is ignored). */
        public Click click(String token, Map<String, Object> values, int now) {
            var click = resolve(shown, menu, token, values);
            if (click instanceof Dispatch d) {
                if (pending != null && now < deadline) return new Ignored("waiting for an answer");
                pending = d.screen();
                deadline = now + ANSWER_TICKS;
            } else if (click instanceof Close) {
                pending = null;
            }
            return click;
        }

        /** The menu was asked for at tick {@code now}. */
        public void loading(int now) {
            pending = "";
            deadline = now + ANSWER_TICKS;
        }

        /** The lobby answered some other way (a close): nothing waits any more. */
        public void answered() { pending = null; }

        /** The screen to show again with {@link #NO_ANSWER} ("" for none) once the wait has run out, once; else null. */
        public String due(int now) {
            if (pending == null || now < deadline) return null;
            var out = pending;
            pending = null;
            return out;
        }
    }

    /** Sessions by lower-case player name. */
    public static final class Sessions {
        private final Map<String, Session> byName = new HashMap<>();

        static String key(String name) { return name.toLowerCase(Locale.ROOT); }

        public Session get(String name) { return byName.get(key(name)); }

        public Session of(String name) { return byName.computeIfAbsent(key(name), k -> new Session()); }

        public void drop(String name) { byName.remove(key(name)); }

        /** Every session by lower-case name (the tick looks for clicks that went unanswered). */
        public Map<String, Session> all() { return Collections.unmodifiableMap(byName); }

        public void clear() { byName.clear(); }
    }
}
