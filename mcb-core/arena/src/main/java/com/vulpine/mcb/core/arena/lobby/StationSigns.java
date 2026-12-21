package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.LobbyState.Phase;
import com.vulpine.mcb.core.arena.lobby.LobbyState.Team;
import com.vulpine.mcb.core.arena.lobby.Menu.Line;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** What the signs of the lobby room say, by station id: a join sign for each team colour, ready and help. */
public final class StationSigns {
    private StationSigns() {}

    /** A sign shows four lines of about fifteen characters. */
    public static final int LINES = 4, CHARS = 15;
    private static final List<String> TEAMS = List.of("red", "blue", "green", "yellow");

    public static Map<String, List<Line>> of(LobbyState state) {
        var out = new LinkedHashMap<String, List<Line>>();
        for (var team : TEAMS) out.put("join_" + team, join(state, team));
        out.put("ready", ready(state));
        out.put("help", List.of(head("GAME MENU", "gold"), text("Right-click the", "white"), text("compass or", "white"), text("press G", "white")));
        return out;
    }

    private static List<Line> join(LobbyState state, String team) {
        var title = head(team.toUpperCase(Locale.ROOT) + " TEAM", team);
        var map = state.mapInfo();
        if (!map.teams().contains(team)) return List.of(title, text("Not on", "gray"), text("this map", "gray"));
        int players = state.teams().getOrDefault(team, Team.EMPTY).playerCount();
        var count = text(players + "/" + map.perTeam() + " players", "white");
        if (state.phase() == Phase.COUNTDOWN || state.phase() == Phase.RUNNING) return List.of(title, count, text("Locked", "gray"));
        if (map.perTeam() > 0 && players >= map.perTeam()) return List.of(title, head("FULL", "red"), count);
        return List.of(title, count, text("Click to join", "green"));
    }

    private static List<Line> ready(LobbyState state) {
        var title = head("READY", "green");
        return switch (state.phase()) {
            case COUNTDOWN -> List.of(head("STARTING", "green"),
                    text("in " + LobbyWords.plural(LobbyWords.secondsLeft(state), "second"), "white"), text("Click to cancel", "gray"));
            case RUNNING -> List.of(head("MATCH", "gold"), text("in progress", "white"));
            case RECAP -> List.of(title, text("Match over", "white"), text("Play again?", "gray"));
            case OPEN -> {
                var humans = state.humans();
                if (humans.isEmpty()) yield List.of(title, text("Nobody has", "white"), text("joined yet", "white"));
                long ready = humans.stream().filter(state::isReady).count();
                yield List.of(title, text(ready + "/" + humans.size() + " ready", "white"), text("Click to toggle", "gray"));
            }
        };
    }

    private static Line head(String text, String color) { return Widgets.line(text, color, true, CHARS); }

    private static Line text(String text, String color) { return Widgets.line(text, color, false, CHARS); }
}
