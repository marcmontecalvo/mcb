package com.vulpine.mcb.body;

import com.vulpine.mcb.arena.ArenaLobbyMenu;
import com.vulpine.mcb.arena.ArenaLobbyMenu.Click;
import com.vulpine.mcb.arena.ArenaLobbyStations;
import com.vulpine.mcb.arena.ArenaLogic;
import com.vulpine.mcb.core.arena.lobby.Menu;
import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Kind;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The lobby's game menu without Minecraft: click tokens, submit merging, sessions, stations. */
public final class ArenaLobbyMenuTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    /** A small menu with one of every button and input kind; {@code ready} is home's second button. */
    private static Menu menu(Button ready) {
        var screens = new LinkedHashMap<String, Screen>();
        screens.put("home", new Screen("MCB Arena", List.of(new Menu.Line("Map: Crossroads", "white", false)), List.of(),
                List.of(new Button("Join a Team", null, "white", 0, Kind.GO, "teams", Map.of()), ready,
                        new Button("Close", null, "white", 0, Kind.CLOSE, null, Map.of())), 1, Menu.DEFAULT_EXIT));
        screens.put("teams", new Screen("Teams", List.of(), List.of(),
                List.of(new Button("Red Team (2/4)", null, "red", 0, Kind.ACTION, null, Map.of("action", "join", "team", "red"))),
                Menu.DEFAULT_COLUMNS, new Button("Back", null, "white", 0, Kind.GO, "home", Map.of())));
        screens.put("settings", new Screen("Game Settings", List.of(),
                List.of(new Menu.Dropdown("mode", "Mode", List.of(new Menu.Option("teams", "Team Battle"), new Menu.Option("waves", "Waves")), "waves"),
                        new Menu.Toggle("uneven", "Uneven teams", true), new Menu.Text("name", "Name", "Bob", 16),
                        new Menu.Slider("lives", "Lives", 1, 9, 2, 3)),
                List.of(new Button("Save", null, "green", 0, Kind.SUBMIT, null, Map.of("action", "settings", "then", "home", "count", 2, "host", true))),
                Menu.DEFAULT_COLUMNS, Menu.DEFAULT_EXIT));
        return new Menu("home", screens);
    }

    private static Menu menu() {
        return menu(new Button("I'm Ready", "Ready up", "green", 200, Kind.ACTION, null, Map.of("action", "ready_toggle")));
    }

    public static void main(String[] args) {
        protocol();
        tokens();
        quick();
        submit();
        sessions();
        stations();
        System.out.println("ArenaLobbyMenuTest ok");
    }

    private static void protocol() {
        check(ArenaLogic.PROTOCOL >= 14, "protocol 14: the lobby itself is the mod's, asked through arena_lobby");
        check(ArenaLogic.isOperationName("arena_lobby") && !ArenaLogic.isOperationName("arena_lobby_view"), "arena_lobby is an arena op");
        check(!ArenaLogic.isOperationName("arena_board") && !ArenaLogic.isOperationName("arena_recap"), "arena_board and arena_recap are gone");
    }

    private static void tokens() {
        var menu = menu();
        Map<String, Screen> shown = Map.of();
        check(ArenaLobbyMenu.token("home", 1).equals("home#1") && ArenaLobbyMenu.exitToken("home").equals("home#x"), "token format");
        check(ArenaLobbyMenu.resolve(shown, menu, "home#0", Map.of()).equals(new ArenaLobbyMenu.Go("teams")), "go");
        var ready = ArenaLobbyMenu.resolve(shown, menu, "home#1", Map.of());
        check(ready.equals(new ArenaLobbyMenu.Dispatch("home", Map.of("action", "ready_toggle", "menu_screen", "home"))), "action: " + ready);
        check(ArenaLobbyMenu.resolve(shown, menu, "home#2", Map.of()) instanceof ArenaLobbyMenu.Close, "close");
        check(ArenaLobbyMenu.resolve(shown, menu, "home#x", Map.of()) instanceof ArenaLobbyMenu.Close, "default exit closes");
        check(ArenaLobbyMenu.resolve(shown, menu, "teams#x", Map.of()).equals(new ArenaLobbyMenu.Go("home")), "exit go");
        var join = ArenaLobbyMenu.resolve(shown, menu, "teams#0", Map.of());
        check(join.equals(new ArenaLobbyMenu.Dispatch("teams", Map.of("action", "join", "team", "red", "menu_screen", "teams"))), "join");
        check(ArenaLobbyMenu.resolve(shown, menu, ArenaLobbyMenu.CLOSE_TOKEN, Map.of()) instanceof ArenaLobbyMenu.Close, "close token");
        check(ArenaLobbyMenu.resolve(shown, menu, ArenaLobbyMenu.OPEN_TOKEN, Map.of()) instanceof ArenaLobbyMenu.Open, "open token");
        check(ArenaLobbyMenu.resolve(shown, null, ArenaLobbyMenu.OPEN_TOKEN, Map.of()) instanceof ArenaLobbyMenu.Open, "open without a menu");
        for (var bad : List.of("home#3", "home#-1", "home#abc", "home", "nope#0", "#0", "home#", "home#01x", "Home#0", ""))
            check(ArenaLobbyMenu.resolve(shown, menu, bad, Map.of()) instanceof ArenaLobbyMenu.Ignored, "bad token " + bad);
        check(ArenaLobbyMenu.resolve(shown, null, "home#0", Map.of()) instanceof ArenaLobbyMenu.Ignored, "no menu");
        check(ArenaLobbyMenu.resolve(shown, menu, null, Map.of()) instanceof ArenaLobbyMenu.Ignored, "no token");
        check(ArenaLobbyMenu.resolve(shown, menu, ArenaLobbyMenu.OPEN_TOKEN, Map.of()).equals(new ArenaLobbyMenu.Open(null)), "open token opens home");
    }

    /** The static Quick Actions dialog (G): no token, an open screen or a quick action. */
    private static void quick() {
        check(ArenaLobbyMenu.quick(Map.of("open", "teams")).equals(new ArenaLobbyMenu.Open("teams")), "open a screen");
        check(ArenaLobbyMenu.quick(Map.of("open", true)).equals(new ArenaLobbyMenu.Open(null)), "the older open:true opens home");
        check(ArenaLobbyMenu.quick(Map.of("open", (byte) 1)).equals(new ArenaLobbyMenu.Open(null)), "an NBT byte opens home");
        check(ArenaLobbyMenu.quick(Map.of("open", "Bad Screen!")).equals(new ArenaLobbyMenu.Open(null)), "a bad screen id opens home");
        var ready = ArenaLobbyMenu.quick(Map.of("do", "ready_toggle"));
        check(ready.equals(new ArenaLobbyMenu.Dispatch(null, Map.of("action", "ready_toggle", "station", ArenaLobbyMenu.QUICK_STATION))),
                "a quick action dispatches as a station: " + ready);
        check(ArenaLobbyMenu.quick(Map.of("do", "start")) instanceof ArenaLobbyMenu.Ignored, "only listed quick actions");
        check(ArenaLobbyMenu.quick(Map.of("do", 3)) instanceof ArenaLobbyMenu.Ignored, "a quick action is a name");
        check(ArenaLobbyMenu.quick(Map.of()) instanceof ArenaLobbyMenu.Ignored, "nothing asked");
    }

    private static Click save(Map<String, Object> values) {
        return ArenaLobbyMenu.resolve(Map.of(), menu(), "settings#0", values);
    }

    private static Map<String, Object> values(Object mode, Object uneven, Object name, Object lives) {
        var out = new HashMap<String, Object>();
        if (mode != null) out.put("mode", mode);
        if (uneven != null) out.put("uneven", uneven);
        if (name != null) out.put("name", name);
        if (lives != null) out.put("lives", lives);
        out.put(ArenaLobbyMenu.TOKEN_KEY, "settings#0");
        out.put("stray", "ignored");
        return out;
    }

    private static void submit() {
        var click = save(values("teams", (byte) 0, "Zed", 5.0f));
        var want = new HashMap<String, Object>(Map.of("action", "settings", "then", "home", "count", 2, "host", true,
                "mode", "teams", "uneven", false, "name", "Zed", "lives", 5));
        want.put("menu_screen", "settings");
        check(click instanceof ArenaLobbyMenu.Dispatch d && d.screen().equals("settings") && d.payload().equals(want),
                "submit merges every input by kind: " + click);
        check(save(values("waves", true, "", 1.0f)) instanceof ArenaLobbyMenu.Dispatch d
                && d.payload().get("uneven").equals(true) && d.payload().get("name").equals("") && d.payload().get("lives").equals(1),
                "toggle as a bool, empty text");
        check(save(values("waves", (byte) 1, "A", 4.4f)) instanceof ArenaLobbyMenu.Dispatch d && d.payload().get("lives").equals(5)
                && d.payload().get("uneven").equals(true), "slider snaps to its step");
        check(save(values("waves", (byte) 1, "A", 12.0f)) instanceof ArenaLobbyMenu.Dispatch d && d.payload().get("lives").equals(9),
                "slider clamps to its max");
        check(save(values("waves", (byte) 1, "A", -3.0f)) instanceof ArenaLobbyMenu.Dispatch d && d.payload().get("lives").equals(1),
                "slider clamps to its min");
        check(save(values("race", (byte) 1, "A", 3.0f)) instanceof ArenaLobbyMenu.Ignored, "dropdown value not an option");
        check(save(values(null, (byte) 1, "A", 3.0f)) instanceof ArenaLobbyMenu.Ignored, "missing input value");
        check(save(values("waves", (byte) 1, "x".repeat(17), 3.0f)) instanceof ArenaLobbyMenu.Ignored, "text over max_length");
        check(save(values("waves", "yes", "A", 3.0f)) instanceof ArenaLobbyMenu.Ignored, "toggle of the wrong type");
        check(save(values("waves", (byte) 1, 7, 3.0f)) instanceof ArenaLobbyMenu.Ignored, "text of the wrong type");
        check(save(values("waves", (byte) 1, "A", "3")) instanceof ArenaLobbyMenu.Ignored, "slider of the wrong type");
        check(save(values("waves", (byte) 1, "A", Float.NaN)) instanceof ArenaLobbyMenu.Ignored, "slider NaN");
        // an action button ignores whatever values come along
        check(ArenaLobbyMenu.resolve(Map.of(), menu(), "home#1", values("x", 1, 2, 3)).equals(
                new ArenaLobbyMenu.Dispatch("home", Map.of("action", "ready_toggle", "menu_screen", "home"))), "action ignores values");
    }

    private static void sessions() {
        var sessions = new ArenaLobbyMenu.Sessions();
        check(sessions.get("Ann") == null, "no session yet");
        sessions.of("Ann").menu(menu());
        var ann = sessions.get("ann");
        check(ann != null && sessions.get("ANN") == ann && ann.menu() != null, "sessions keyed by lower-case name");
        check(ann.target("teams").equals("teams") && ann.target("shop").equals("home") && ann.target(null).equals("home"),
                "unknown screens fall back to home");
        var shown = ann.showing("home");
        check(shown != null && shown.title().equals("MCB Arena"), "showing returns the cached screen");
        check(ann.click("home#1", Map.of()) instanceof ArenaLobbyMenu.Dispatch, "dispatch");
        check(ann.click("home#0", Map.of()) instanceof ArenaLobbyMenu.Go, "go");
        check(ann.click("home#x", Map.of()) instanceof ArenaLobbyMenu.Close, "close");

        // what the player sees wins over a newer menu
        ann.menu(menu(new Button("Leave Game", null, "red", 0, Kind.ACTION, null, Map.of("action", "leave"))));
        check(ann.click("home#1", Map.of()) instanceof ArenaLobbyMenu.Dispatch d && d.payload().get("action").equals("ready_toggle"),
                "a token resolves against the shown screen");
        ann.showing("home");
        check(ann.click("home#1", Map.of()) instanceof ArenaLobbyMenu.Dispatch d && d.payload().get("action").equals("leave"),
                "after re-showing, the new menu");
        check(ann.click("teams#0", Map.of()) instanceof ArenaLobbyMenu.Dispatch d && d.screen().equals("teams"),
                "a screen never shown resolves against the cache");

        var cy = sessions.of("Cy");
        check(cy.menu() == null && cy.target("home") == null, "no menu, no target");

        sessions.of("Dee");
        sessions.drop("dee");
        check(sessions.get("Dee") == null, "drop on disconnect");
    }

    private static void stations() {
        var ids = ArenaLobbyStations.STATIONS.stream().map(ArenaLobbyStations.Station::id).toList();
        check(ids.equals(List.of("join_red", "join_blue", "join_green", "join_yellow", "ready", "help")), "station ids: " + ids);
        int[] origin = {-12, 100, -12};
        check(ArenaLobbyStations.at(null, 0, 0, 0) == null, "null origin");
        check(ArenaLobbyStations.at(origin, -12, 100, -12) == null, "not a station");
        var red = ArenaLobbyStations.byId("join_red");
        check(red.signX() == 2 && red.signY() == 3 && red.signZ() == 7 && red.buttonX() == 2 && red.buttonY() == 2 && red.buttonZ() == 7,
                "join_red cells");
        check(ArenaLobbyStations.at(origin, -10, 103, -5) == red && ArenaLobbyStations.at(origin, -10, 102, -5) == red, "sign and button");
        check(red.click().equals(Map.of("action", "join", "team", "red", "station", "join_red")), "click payload names the station");
        var ready = ArenaLobbyStations.byId("ready");
        check(ready.payload().equals(Map.of("action", "ready_toggle")) && ready.signX() == 22 && ready.buttonY() == 2, "ready");
        var help = ArenaLobbyStations.byId("help");
        check(help.help() && help.payload().isEmpty() && !help.hasButton() && help.signX() == 12 && help.signZ() == 22, "help");
        check(ArenaLobbyStations.at(origin, origin[0] - 1, origin[1] - 1, origin[2] - 1) == null, "help has no button cell");
        check(ArenaLobbyStations.at(origin, origin[0] + 12, origin[1] + 3, origin[2] + 22) == help, "help sign");
        check(ArenaLobbyStations.byId("nope") == null, "unknown id");
        for (var s : ArenaLobbyStations.STATIONS) {
            if (s.help()) continue;
            check(ArenaLobbyStations.at(origin, origin[0] + s.buttonX(), origin[1] + s.buttonY(), origin[2] + s.buttonZ()) == s,
                    "button of " + s.id());
            check(!s.isSign(s.buttonX(), s.buttonY(), s.buttonZ()) && s.isSign(s.signX(), s.signY(), s.signZ()), "sign test " + s.id());
        }
    }
}
