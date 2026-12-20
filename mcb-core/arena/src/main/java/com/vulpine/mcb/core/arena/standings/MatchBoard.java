package com.vulpine.mcb.core.arena.standings;

import static com.vulpine.mcb.core.arena.standings.Palette.sided;
import static com.vulpine.mcb.core.arena.standings.Palette.teamColor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The live match's sidebar and its titles (pure; the mod draws the lines). */
public final class MatchBoard {
    private MatchBoard() {}

    /** A participant as the match board shows them (alive, returning with countdown, or eliminated). */
    public record Player(String name, String team, int kills, boolean alive, boolean returning, int respawnsLeft, int returnSeconds) {
        public Player(String name, String team, int kills, boolean alive) { this(name, team, kills, alive, false, 0, 0); }
    }

    /** The wave the match is on (1-based), of how many, and the wave mobs still alive. */
    public record WaveInfo(int wave, int waves, int left) {}

    /** One team's respawn counts: who is up, who is on the way back, and the respawns the team still has. */
    public record TeamCount(int alive, int returning, int respawnsLeft) {}

    /** The PvP respawn rules as the board shows them: on or off, per player (else per team), and each team's counts. */
    public record Respawns(boolean enabled, boolean perPlayer, Map<String, TeamCount> teams) {}

    /**
     * The match's sidebar: the wave and the mobs left (when it has waves), then each team (its colour, how many are up,
     * its kills) with its players by kills, or in co-op everyone by kills. A downed player is greyed out.
     */
    public static List<Section> sections(String mode, List<String> teams, List<Player> players, WaveInfo waves) {
        return sections(mode, teams, players, waves, null);
    }

    /** The sidebar with optional PvP respawn counts (alive, returning and remaining respawns per team). */
    public static List<Section> sections(String mode, List<String> teams, List<Player> players, WaveInfo waves, Respawns respawns) {
        return sections(mode, teams, players, waves, respawns, null, null);
    }

    /**
     * The sidebar with optional PvP respawn counts and optional allied mob counts and kills per team (mixed teams and
     * mob-only teams within 15 lines).
     */
    public static List<Section> sections(String mode, List<String> teams, List<Player> players, WaveInfo waves, Respawns respawns,
                                         Map<String, Integer> alliedAlive, Map<String, Integer> alliedKills) {
        var out = new ArrayList<Section>();
        if (waves != null) {
            out.add(new Section(new Line("Wave", waves.wave() + "/" + waves.waves(), "yellow", false, false), List.of()));
            out.add(new Section(new Line("Mobs left", Integer.toString(waves.left()), "yellow", false, false), List.of()));
        }
        if (!sided(mode)) {
            out.add(new Section(null, playerLines(players, "white", "", null)));
            return out;
        }
        boolean showRespawns = respawns != null && respawns.enabled();
        boolean hasAllied = (alliedAlive != null && !alliedAlive.isEmpty()) || (alliedKills != null && !alliedKills.isEmpty());
        for (int i = 0; i < teams.size(); i++) {
            String team = teams.get(i), color = teamColor(team, i);
            var members = players.stream().filter(p -> p.team().equals(team)).toList();
            int allied = alliedAlive == null ? 0 : Math.max(0, alliedAlive.getOrDefault(team, 0));
            int kills = members.stream().mapToInt(Player::kills).sum()
                    + (alliedKills == null ? 0 : Math.max(0, alliedKills.getOrDefault(team, 0)));
            String heading;
            if (showRespawns) {
                var tb = respawns.teams().get(team);
                int alive = (tb != null ? tb.alive() : (int) members.stream().filter(Player::alive).count()) + allied;
                int returning = tb != null ? tb.returning() : (int) members.stream().filter(Player::returning).count();
                int left = tb != null ? tb.respawnsLeft() : 0;
                var sb = new StringBuilder(Palette.title(team)).append(" · ").append(alive).append(" alive");
                if (allied > 0) sb.append(" (").append(allied).append(allied == 1 ? " mob)" : " mobs)");
                if (returning > 0) sb.append(" · ").append(returning).append(" returning");
                if (!members.isEmpty() || left > 0)
                    sb.append(" · ").append(left).append(left == 1 ? " respawn left" : " respawns left");
                heading = sb.toString();
            } else {
                int playerAlive = (int) members.stream().filter(Player::alive).count();
                int totalAlive = playerAlive + allied;
                if (hasAllied && members.isEmpty()) {
                    heading = Palette.title(team) + " · " + allied + (allied == 1 ? " mob" : " mobs") + " alive";
                } else if (hasAllied && allied > 0) {
                    heading = Palette.title(team) + " · " + totalAlive + " alive (" + allied + (allied == 1 ? " mob)" : " mobs)");
                } else {
                    heading = Palette.title(team) + " · " + totalAlive + " alive";
                }
            }
            var head = new Line(heading, Integer.toString(kills), color, true, false);
            out.add(new Section(head, playerLines(members, color, " ", respawns)));
        }
        return out;
    }

    private static List<Line> playerLines(List<Player> players, String color, String indent, Respawns respawns) {
        var sorted = new ArrayList<>(players);
        sorted.sort((a, b) -> Integer.compare(b.kills(), a.kills()));
        boolean perPlayer = respawns != null && respawns.enabled() && respawns.perPlayer();
        var out = new ArrayList<Line>();
        for (var p : sorted) {
            if (p.returning()) {
                String suffix = p.returnSeconds() > 0 ? " (" + p.returnSeconds() + "s)" : " (returning)";
                out.add(new Line(indent + p.name() + suffix, Integer.toString(p.kills()), "yellow", false, false));
            } else if (p.alive()) {
                String suffix = perPlayer ? " · " + p.respawnsLeft() + " left" : "";
                out.add(new Line(indent + p.name() + suffix, Integer.toString(p.kills()), color, false, false));
            } else {
                out.add(new Line(indent + p.name(), Integer.toString(p.kills()), "dark_gray", false, true));
            }
        }
        return out;
    }

    /** The live board's title: the match of its series, else the arena. */
    public static String title(String arena, int[] series) {
        return "Kills · " + (series == null ? arena : "Match " + series[0] + "/" + series[1]);
    }

    /** How a match ended, in a few words ({@code state}: won, lost or stopped). */
    public static String endTitle(String mode, String state, String winner, String reason) {
        if (state.equals("stopped")) return "Stopped";
        if (winner != null && !winner.isEmpty()) return Palette.title(winner) + " wins!";
        if ("draw".equals(reason)) return "Draw";
        return state.equals("won") ? "Victory!" : "Defeated";
    }
}
