package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.standings.Line;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The menu, the signs, the floating board and the sidebar say what the Python lobby recorded, over 160 lobby states. */
class LobbyGoldenTest {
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
                for (var id : want.keySet()) assertEquals(want.get(id), got.get(id), "case " + menus + " " + entry.getKey() + " " + id);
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
