package com.vulpine.mcb.core.arena.standings;

import java.util.List;

/**
 * One finished match of a series: its number, how it ended ({@code state}: won, lost or stopped), the winning team when
 * teams play, the reason when it is not plain ("draw", "participants_down"), the teams in plan order ({@code teams} is
 * empty in co-op) and every participant's {@link Stat}.
 */
public record MatchResult(int match, String state, String winner, String reason, List<String> teams, List<Stat> players) {
    public MatchResult {
        teams = List.copyOf(teams);
        players = List.copyOf(players);
    }

    public boolean won() { return state.equals("won"); }

    public boolean draw() { return "draw".equals(reason); }
}
