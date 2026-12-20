package com.vulpine.mcb.core.arena.standings;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The sidebar between matches: each team's wins with its players' series kills (draws counted), or in co-op the matches
 * won and everyone's kills. Titled with the arena and how far the series has gone.
 */
public final class SeriesBoard {
    private SeriesBoard() {}

    /** The board's title and its lines (already fitted to the sidebar). */
    public record Board(String title, List<Line> lines) {}

    public static Board draw(SeriesRecord record) {
        String title = record.arena() + " · " + (record.finished() ? "final" : record.played() + " of " + record.of() + " played");
        var totals = record.totals();
        var sections = new ArrayList<Section>();
        if (record.sided()) {
            var teams = record.teams();
            var roster = record.roster();
            for (int i = 0; i < teams.size(); i++) {
                String team = teams.get(i), color = Palette.teamColor(team, i);
                var head = new Line(Palette.title(team), count(record.wins(team), "win"), color, true, false);
                var names = roster.stream().filter(n -> team.equals(totals.get(n).team())).toList();
                sections.add(new Section(head, killRows(names, totals, color, " ")));
            }
            int draws = record.draws();
            if (draws > 0) sections.add(new Section(new Line("Draws", Integer.toString(draws), "gray", false, false), List.of()));
        } else {
            sections.add(new Section(new Line("Won", record.won() + " of " + record.played(), "gold", true, false), List.of()));
            sections.add(new Section(null, killRows(record.roster(), totals, "white", "")));
        }
        return new Board(title, Fit.fit(sections, Fit.BOARD_LINES));
    }

    private static List<Line> killRows(List<String> names, Map<String, Totals> totals, String color, String indent) {
        var ranked = new ArrayList<>(names);
        ranked.sort(Comparator.comparingInt((String n) -> -totals.get(n).kills()));
        var out = new ArrayList<Line>();
        for (var n : ranked) out.add(new Line(indent + n, count(totals.get(n).kills(), "kill"), color, false, false));
        return out;
    }

    static String count(int n, String what) { return n + " " + what + (n == 1 ? "" : "s"); }
}
