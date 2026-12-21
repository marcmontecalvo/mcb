package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.LobbyState.Phase;
import com.vulpine.mcb.core.arena.lobby.LobbyState.Team;
import com.vulpine.mcb.core.arena.standings.Line;
import com.vulpine.mcb.core.arena.standings.Section;
import java.util.ArrayList;
import java.util.List;

/** The lobby's sidebar: its title, and a section for the rules, each team and the watchers. */
public record LobbySidebar(String title, List<Section> sections) {
    private static final int TITLE = 64, TEXT = 40, VALUE = 16;

    public static LobbySidebar of(LobbyState state) {
        var sections = new ArrayList<Section>();
        sections.add(new Section(row("Host: " + state.hostName(), "", "gold", false), List.of(
                row(LobbyWords.rules(state), "", "gray", false),
                row(state.allowUneven() ? "Uneven teams are OK" : "Teams must be even", "", "gray", false))));
        // a team nobody is on is left out, unless there are only the two
        state.teams().forEach((name, team) -> {
            if (team.active() || state.teams().size() <= 2) sections.add(team(state, name, team));
        });
        if (!state.spectators().isEmpty()) {
            var next = state.queuedNext().isEmpty() ? "" : " (" + state.queuedNext().size() + " next)";
            sections.add(new Section(row("Watching", state.spectators().size() + next, "aqua", false), List.of()));
        }
        return new LobbySidebar(title(state), List.copyOf(sections));
    }

    private static String title(LobbyState state) {
        var map = LobbyWords.mapLabel(state.map());
        var game = map + " · " + LobbyWords.modeLabel(state.mode());
        var left = state.countdown();
        var text = left != null ? "Starting in " + left + "s · " + map : switch (state.phase()) {
            case RECAP -> "Recap · " + map;
            case RUNNING -> "Live · " + game;
            default -> "Lobby · " + game;
        };
        return LobbyWords.head(text, TITLE);
    }

    private static Section team(LobbyState state, String name, Team team) {
        var color = state.teamColor(name);
        boolean showReady = state.phase() == Phase.OPEN || state.phase() == Phase.COUNTDOWN;
        var members = new ArrayList<Line>();
        for (var human : team.humans())
            members.add(row(" " + human, !showReady ? "" : state.isReady(human) ? "✔ Ready" : "Not ready", color, false));
        for (var bot : team.bots())
            members.add(row(" " + bot.name(), bot.connected() ? "(bot)" : bot.failed() ? "Failed" : "Connecting", bot.failed() ? "red" : color, false));
        for (var mobs : team.mobGroups()) members.add(row(" " + LobbyWords.itemLabel(mobs.mob()), "x" + mobs.count(), color, false));
        return new Section(row(LobbyWords.teamLabel(name), team.playerCount() + "/" + team.capacity(), color, true), List.copyOf(members));
    }

    private static Line row(String text, String value, String color, boolean bold) {
        return new Line(LobbyWords.head(text, TEXT), LobbyWords.head(value, VALUE), color, bold, false);
    }
}
