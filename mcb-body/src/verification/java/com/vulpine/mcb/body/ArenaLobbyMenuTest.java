package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.arena.ArenaFail;
import com.vulpine.mcb.arena.ArenaLobbyMenu;
import com.vulpine.mcb.arena.ArenaLobbyMenu.Click;
import com.vulpine.mcb.arena.ArenaLobbyStations;
import com.vulpine.mcb.arena.ArenaLogic;
import com.vulpine.mcb.core.arena.lobby.LobbyDesk;
import com.vulpine.mcb.core.arena.lobby.Menu;
import com.vulpine.mcb.core.arena.lobby.Menu.Button;
import com.vulpine.mcb.core.arena.lobby.Menu.Kind;
import com.vulpine.mcb.core.arena.lobby.Menu.Screen;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** The lobby's game menu without Minecraft: arena_lobby_view parsing, click tokens, submit merging, sessions, stations. */
public final class ArenaLobbyMenuTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }

    private static void rejects(Runnable run, String label) {
        try { run.run(); }
        catch (ArenaFail fail) { check(fail.reason.equals("bad_request"), label + " -> " + fail.getMessage()); return; }
        throw new AssertionError("accepted: " + label);
    }

    static final String STATE = "{\"revision\":4,\"phase\":\"open\",\"last_change_reason\":\"\",\"ready_revisions\":{\"Ann\":4},"
            + "\"host\":\"Ann\",\"map\":\"crossroads\",\"mode\":\"teams\",\"compatible_modes\":[\"teams\"],\"maps\":{},"
            + "\"hazards_enabled\":false,\"kit\":\"default\",\"kit_mode\":\"uniform\",\"kit_pool\":[],\"team_kits\":{},"
            + "\"player_kits\":{},\"kit_overrides\":{},\"reroll_on_respawn\":false,\"respawn_mode\":\"elimination\","
            + "\"respawn_count\":0,\"allow_uneven\":false,\"bots\":{},\"mob_groups\":[],\"spectators\":[],\"queued_next\":[],"
            + "\"blocking_reasons\":[],\"field_the_menu_does_not_draw\":[1,2],\"teams\":{\"red\":{\"humans\":[\"Ann\"],\"bots\":[],"
            + "\"mob_groups\":[],\"active\":true,\"player_count\":1,\"capacity\":4}}}";
    static final String VIEW = "{\"name\":\"lobby\",\"request_id\":\"r1\",\"state\":" + STATE + ","
            + "\"show\":{\"Ann\":{\"screen\":\"home\",\"notice\":{\"text\":\"You joined Red\",\"color\":\"green\"}},\"Cy\":{\"screen\":\"recap\"}},"
            + "\"close\":[\"Bob\"],\"saved\":[\"Ann\"],"
            + "\"actionbar\":{\"Ann\":{\"text\":\"You are ready\",\"color\":\"green\"},\"Bob\":{\"text\":\"Not yet\"}}}";

    private static JsonObject view() { return json(VIEW); }

    private static void refuses(String label, Consumer<JsonObject> change) {
        var request = view();
        change.accept(request);
        rejects(() -> ArenaLobbyMenu.parseView(request), label);
    }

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
        parsing();
        refusals();
        tokens();
        quick();
        submit();
        sessions();
        stations();
        System.out.println("ArenaLobbyMenuTest ok");
    }

    private static void protocol() {
        check(ArenaLogic.PROTOCOL >= 13, "protocol 13: arena_lobby_view carries the lobby's state, the mod draws it");
        check(ArenaLogic.isOperationName("arena_lobby_view"), "arena_lobby_view is an arena op");
        check(ArenaLogic.OPS.size() == 12, "twelve ops (arena_board and arena_recap are gone)");
    }

    private static void parsing() {
        var view = ArenaLobbyMenu.parseView(view());
        var desk = new LobbyDesk();
        desk.update(view.state());
        check(desk.menu("Ann", List.of()).screens().containsKey("home"), "the state draws Ann's menu, fields it doesn't draw and all");
        var show = view.show().get("Ann");
        check(show.screen().equals("home") && show.notice().text().equals("You joined Red") && show.notice().color().equals("green")
                && !show.notice().bold(), "show");
        check(view.show().get("Cy").screen().equals("recap") && view.show().get("Cy").notice() == null, "a show needs no notice");
        check(view.close().equals(List.of("Bob")), "close");
        check(view.saved().equals(List.of("Ann")), "whose settings were saved");
        var ann = view.actionbar().get("Ann");
        check(ann.text().equals("You are ready") && ann.color().equals("green") && !ann.bold(), "actionbar line");
        check(view.actionbar().get("Bob").color().equals("white"), "actionbar colour defaults");

        var bare = ArenaLobbyMenu.parseView(json("{\"name\":\"lobby\",\"state\":" + STATE + "}"));
        check(bare.show().isEmpty() && bare.close().isEmpty() && bare.saved().isEmpty() && bare.actionbar().isEmpty(),
                "only the name and the state are needed");
    }

    private static void refusals() {
        refuses("unknown top-level field", v -> v.addProperty("bogus", 1));
        for (var gone : List.of("signs", "display", "menus", "announce", "strip"))
            refuses(gone + " is the mod's own since protocol 13", v -> v.add(gone, new JsonArray()));
        refuses("name missing", v -> v.remove("name"));
        refuses("bad arena name", v -> v.addProperty("name", "Lobby!"));
        refuses("an arena that is not the lobby", v -> v.addProperty("name", "duel"));
        refuses("no state", v -> v.remove("state"));
        refuses("a null state", v -> v.add("state", JsonNull.INSTANCE));
        refuses("state not an object", v -> v.addProperty("state", "open"));
        refuses("an unknown phase", v -> v.getAsJsonObject("state").addProperty("phase", "LUNCH"));
        refuses("a state without teams", v -> v.getAsJsonObject("state").remove("teams"));
        refuses("show not an object", v -> v.add("show", new JsonArray()));
        refuses("show bad player name", v -> v.getAsJsonObject("show").add("A n", json("{\"screen\":\"home\"}")));
        refuses("show no screen", v -> v.getAsJsonObject("show").add("Cy", new JsonObject()));
        refuses("show bad screen id", v -> v.getAsJsonObject("show").add("Cy", json("{\"screen\":\"Home!\"}")));
        refuses("show unknown field", v -> v.getAsJsonObject("show").getAsJsonObject("Ann").addProperty("menu", "x"));
        refuses("long notice", v -> v.getAsJsonObject("show").getAsJsonObject("Ann").getAsJsonObject("notice").addProperty("text", "x".repeat(201)));
        refuses("notice bold", v -> v.getAsJsonObject("show").getAsJsonObject("Ann").getAsJsonObject("notice").addProperty("bold", true));
        refuses("notice bad colour", v -> v.getAsJsonObject("show").getAsJsonObject("Ann").getAsJsonObject("notice").addProperty("color", "pink"));
        for (var list : List.of("close", "saved")) {
            refuses(list + " not a list", v -> v.addProperty(list, "Bob"));
            refuses(list + " bad name", v -> v.getAsJsonArray(list).add("B b"));
            refuses(list + " holds a number", v -> v.getAsJsonArray(list).add(3));
            refuses(list + " of 65 players", v -> { for (int i = 0; i < 64; i++) v.getAsJsonArray(list).add("P" + i); });
        }
        for (var players : List.of("show", "actionbar")) refuses(players + " for 65 players", v -> {
            for (int i = 0; i < 65; i++) v.getAsJsonObject(players).add("P" + i, json(players.equals("show") ? "{\"screen\":\"home\"}" : "{\"text\":\"x\"}"));
        });
        refuses("actionbar not an object", v -> v.add("actionbar", new JsonArray()));
        refuses("actionbar bad name", v -> v.add("actionbar", json("{\"A n\":{\"text\":\"x\"}}")));
        refuses("actionbar bold", v -> v.add("actionbar", json("{\"Ann\":{\"text\":\"x\",\"bold\":true}}")));
        refuses("actionbar long", v -> v.add("actionbar", json("{\"Ann\":{\"text\":\"" + "x".repeat(201) + "\"}}")));
        refuses("actionbar no text", v -> v.add("actionbar", json("{\"Ann\":{\"color\":\"red\"}}")));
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
        var click = ann.click("home#1", Map.of(), 100);
        check(click instanceof ArenaLobbyMenu.Dispatch, "dispatch");
        check(ann.click("home#1", Map.of(), 110) instanceof ArenaLobbyMenu.Ignored, "a second action while waiting is ignored");
        check(ann.click("home#0", Map.of(), 110) instanceof ArenaLobbyMenu.Go, "go still works while waiting");
        check(ann.due(159) == null, "not due before 60 ticks");
        check("home".equals(ann.due(160)), "due after 60 ticks, for the clicked screen");
        check(ann.due(161) == null, "due once");
        ann.click("home#1", Map.of(), 200);
        ann.showing("home");
        check(ann.due(400) == null, "a show answers the click");
        ann.click("home#1", Map.of(), 500);
        check(ann.click("home#x", Map.of(), 501) instanceof ArenaLobbyMenu.Close && ann.due(600) == null, "closing cancels the wait");
        ann.click("home#1", Map.of(), 700);
        ann.answered();
        check(ann.due(800) == null, "a close op answers the click");

        // what the player sees wins over a newer menu
        ann.menu(menu(new Button("Leave Game", null, "red", 0, Kind.ACTION, null, Map.of("action", "leave"))));
        var stale = ann.click("home#1", Map.of(), 1000);
        check(stale instanceof ArenaLobbyMenu.Dispatch d && d.payload().get("action").equals("ready_toggle"), "token resolves against the shown screen");
        ann.answered();
        ann.showing("home");
        var fresh = ann.click("home#1", Map.of(), 1100);
        check(fresh instanceof ArenaLobbyMenu.Dispatch d && d.payload().get("action").equals("leave"), "after re-showing, the new menu");
        ann.answered();
        check(ann.click("teams#0", Map.of(), 1200) instanceof ArenaLobbyMenu.Dispatch d2 && d2.screen().equals("teams"),
                "a screen never shown resolves against the cache");
        ann.answered();

        // loading: no menu yet
        var cy = sessions.of("Cy");
        check(cy.menu() == null && cy.target("home") == null, "no menu, no target");
        cy.loading(50);
        check(cy.due(109) == null && "".equals(cy.due(110)), "a menu that never came is due with no screen");
        cy.loading(200);
        cy.menu(menu());
        cy.showing("home");
        check(cy.due(300) == null, "the menu arriving answers the load");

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
