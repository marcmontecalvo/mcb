package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.standings.Line;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The menu, the signs, the floating board and the sidebar say what the Python lobby recorded, over 160 lobby states.
 * Two things are better than the recording: the lists of picks are laid out so no label is cut
 * (MenuContractTest.everyButtonShowsItsWholeLabel judges that), and mobs go by their names, not their ids.
 */
class LobbyGoldenTest {
    private static final Pattern MOB_BY_ID = Pattern.compile("\\b(\\d+) ([a-z_]+)(?= \\()");

    /** The screens whose button widths and columns changed since the recording. */
    private static boolean laidOutAnew(String id) {
        return Set.of("teams", "bots", "mobs", "kits", "maps", "host").contains(id) || id.startsWith("team_kit_");
    }

    /** A recorded or drawn screen without its layout, a recorded one's mobs by name. */
    private static JsonElement content(JsonElement screen) {
        var o = screen.deepCopy().getAsJsonObject();
        o.remove("columns");
        for (var button : o.getAsJsonArray("buttons")) {
            button.getAsJsonObject().remove("width");
            named(button.getAsJsonObject(), "label");
        }
        for (var line : o.getAsJsonArray("body")) named(line.getAsJsonObject(), "text");
        return o;
    }

    /** "3 wither_skeleton (Red Team)", as recorded, by the mob's name. */
    private static void named(JsonObject o, String key) {
        var text = MOB_BY_ID.matcher(o.get(key).getAsString())
                .replaceAll(m -> LobbyWords.mobText(new LobbyState.MobGroup("", "", m.group(2), Integer.parseInt(m.group(1)))));
        o.addProperty(key, key.equals("label") ? LobbyWords.cut(text, Menu.MAX_LABEL) : text);
    }

    @Test
    void everyPlayersMenuIsTheSame() {
        int menus = 0;
        for (var c : LobbyJson.cases()) {
            var state = LobbyState.parse(c.getAsJsonObject("state"));
            var kits = LobbyJson.kits(c);
            var draft = new SettingsDraft(LobbyJson.values(c.get("draft")));
            for (var entry : c.getAsJsonObject("menus").entrySet()) {
                var want = LobbyJson.recorded(entry.getValue().getAsJsonObject()).getAsJsonObject("screens");
                var menu = MenuScreens.menuFor(state, entry.getKey(), kits, draft);
                assertEquals("home", menu.home());
                assertEquals(List.copyOf(want.keySet()), List.copyOf(menu.screens().keySet()), "the screens, in order");
                var got = LobbyJson.menu(menu).getAsJsonObject("screens");
                for (var id : want.keySet()) {
                    boolean anew = laidOutAnew(id);
                    assertEquals(anew ? content(want.get(id)) : want.get(id), anew ? content(got.get(id)) : got.get(id),
                            "case " + menus + " " + entry.getKey() + " " + id);
                }
                menus++;
            }
        }
        assertEquals(true, menus > 300, "menus compared: " + menus);
    }

    @Test
    void theStationSignsAreTheSame() {
        for (var c : LobbyJson.cases()) {
            var signs = StationSigns.of(LobbyState.parse(c.getAsJsonObject("state")));
            var want = c.getAsJsonObject("signs");
            assertEquals(want.keySet(), signs.keySet());
            signs.forEach((id, lines) ->
                    assertEquals(LobbyJson.recordedLines(want.getAsJsonObject(id).getAsJsonArray("lines")), LobbyJson.lines(lines), id));
        }
    }

    @Test
    void theFloatingBoardIsTheSame() {
        for (var c : LobbyJson.cases())
            assertEquals(LobbyJson.recordedLines(c.getAsJsonArray("display")),
                    LobbyJson.lines(FloatingBoard.of(LobbyState.parse(c.getAsJsonObject("state")))));
    }

    @Test
    void theSidebarIsTheSame() {
        for (var c : LobbyJson.cases()) {
            var board = LobbySidebar.of(LobbyState.parse(c.getAsJsonObject("state")));
            var want = c.getAsJsonObject("board");
            assertEquals(want.get("title").getAsString(), board.title());
            var sections = new JsonArray();
            for (var section : board.sections()) {
                var o = new JsonObject();
                o.add("head", row(section.head()));
                var members = new JsonArray();
                for (var member : section.members()) members.add(row(member));
                o.add("members", members);
                sections.add(o);
            }
            assertEquals(want.getAsJsonArray("sections"), sections);
        }
    }

    private static JsonObject row(Line line) {
        var o = new JsonObject();
        o.addProperty("text", line.text());
        if (!line.value().isEmpty()) o.addProperty("value", line.value());
        o.addProperty("color", line.color());
        if (line.bold()) o.addProperty("bold", true);
        return o;
    }

    @Test
    void aSettingsClickChangesTheSameSettings() {
        for (var e : LobbyJson.FILE.getAsJsonArray("drafts")) {
            var want = e.getAsJsonObject();
            var changes = SettingsDraft.NONE.with(LobbyJson.values(want.get("payload")));
            assertEquals(want.get("changes"), LobbyJson.payload(changes.values()), want.get("payload").toString());
        }
    }
}
