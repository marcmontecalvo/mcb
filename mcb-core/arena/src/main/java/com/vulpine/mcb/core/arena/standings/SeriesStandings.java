package com.vulpine.mcb.core.arena.standings;

import java.util.ArrayList;
import java.util.List;

/**
 * The after-action table when a series ends (or is stopped early): how far it went, the score under it (team wins and
 * draws, or the co-op matches won), the teams in order and every player's series totals, drawn by the same
 * {@link Recap#table} a match's own is.
 */
public final class SeriesStandings {
    private SeriesStandings() {}

    /** The table's parts: its title, the score lines under it, the teams in order (none in co-op) and every player's totals. */
    public record Standings(String title, List<List<Seg>> lines, List<String> teams, List<Stat> players) {}

    public static Standings of(SeriesRecord record) {
        String head = record.finished() ? "final standings" : "stopped after " + record.played() + " of " + record.of();
        var score = new ArrayList<Seg>();
        List<String> teams = record.sided() ? record.teams() : List.of();
        if (!teams.isEmpty()) {
            for (int i = 0; i < teams.size(); i++) {
                String team = teams.get(i);
                if (!score.isEmpty()) score.add(new Seg(" · ", "gray", false));
                score.add(new Seg(Palette.title(team) + " " + record.wins(team), Palette.teamColor(team, i), true));
            }
            int draws = record.draws();
            if (draws > 0) score.add(new Seg(" · " + SeriesBoard.count(draws, "draw"), "gray", false));
        } else {
            score.add(new Seg("Won " + record.won() + " of " + record.played(), "gold", false));
        }
        var players = record.totals().values().stream().map(Totals::toStat).toList();
        return new Standings(record.arena() + " · " + head, List.of(List.copyOf(score)), teams, players);
    }

    /** The table's chat lines (title, score, then the columns). */
    public static List<List<Seg>> table(SeriesRecord record) {
        var s = of(record);
        return Recap.table(s.title(), s.lines(), s.teams(), s.players());
    }
}
