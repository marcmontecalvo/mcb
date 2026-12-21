package com.vulpine.mcb.core.arena.lobby;

import com.vulpine.mcb.core.arena.lobby.LobbyState.Phase;
import com.vulpine.mcb.core.arena.lobby.Menu.Line;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The floating text above the lobby's spawn: the map, the rules, the host and what the game waits for. */
public final class FloatingBoard {
    private FloatingBoard() {}

    public static final int LINES = 8, CHARS = 64;

    public static List<Line> of(LobbyState state) {
        var out = new ArrayList<Line>();
        out.add(line(LobbyWords.mapLabel(state.map()).toUpperCase(Locale.ROOT), "gold", true));
        out.add(line(LobbyWords.modeLabel(state.mode()) + " · " + LobbyWords.rules(state), "white", false));
        if (state.hosted()) out.add(line("Host: " + state.host(), "gray", false));
        if (state.phase() == Phase.RECAP) out.add(line(LobbyWords.result(state), "aqua", true));
        else for (var status : LobbyWords.status(state)) out.add(line(status.text(), status.color(), state.phase() == Phase.COUNTDOWN));
        out.add(line("Right-click the compass or press G for the game menu", "gray", false));
        return List.copyOf(Widgets.first(out, LINES));
    }

    private static Line line(String text, String color, boolean bold) { return Widgets.line(text, color, bold, CHARS); }
}
