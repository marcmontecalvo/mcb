package com.vulpine.mcb.core.arena.standings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A series of matches in one arena, as the matches finished so far: the record the series board and the final standings
 * are drawn from, and the report {@code arena_status} and the match-end events carry (pure).
 */
public final class SeriesRecord {
    private final String id, arena, mode;
    private final int of;
    private final TreeMap<Integer, MatchResult> runs = new TreeMap<>();

    public SeriesRecord(String id, String arena, String mode, int of) {
        if (of < 1) throw new IllegalArgumentException("a series has at least one match: " + of);
        this.id = id;
        this.arena = arena;
        this.mode = mode;
        this.of = of;
    }

    public String id() { return id; }

    public String arena() { return arena; }

    public String mode() { return mode; }

    /** How many matches the series is. */
    public int of() { return of; }

    /** A finished match joins the record; one with the same number as an earlier one replaces it. */
    public void add(MatchResult result) {
        if (result.match() < 1 || result.match() > of) throw new IllegalArgumentException("match " + result.match() + " is not in 1.." + of);
        runs.put(result.match(), result);
    }

    public int played() { return runs.size(); }

    public boolean finished() { return played() >= of; }

    /** The finished matches, in match order. */
    public List<MatchResult> runs() { return List.copyOf(runs.values()); }

    /** The teams in plan order (none in co-op): every match's teams, first seen first. */
    public List<String> teams() {
        var out = new LinkedHashSet<String>();
        for (var run : runs.values()) out.addAll(run.teams());
        return List.copyOf(out);
    }

    /** Whether teams play against each other: a sided game that has teams. */
    public boolean sided() { return Palette.sided(mode) && !teams().isEmpty(); }

    /**
     * Everyone who played, in the table's order: each team's players in the order they first appeared, the teams in plan
     * order; in co-op everyone in the order they first appeared.
     */
    public List<String> roster() {
        var teamOf = new LinkedHashMap<String, String>();
        for (var run : runs.values()) for (var p : run.players()) teamOf.putIfAbsent(p.name(), p.team());
        if (!sided()) return List.copyOf(teamOf.keySet());
        var out = new ArrayList<String>();
        for (var team : teams()) teamOf.forEach((name, t) -> { if (t.equals(team)) out.add(name); });
        teamOf.forEach((name, t) -> { if (!out.contains(name)) out.add(name); });
        return out;
    }

    public int wins(String team) { return (int) runs.values().stream().filter(r -> team.equals(r.winner())).count(); }

    public int draws() { return (int) runs.values().stream().filter(MatchResult::draw).count(); }

    /** The matches won, which is the score of a co-op series (a team series counts its teams' wins). */
    public int won() { return (int) runs.values().stream().filter(MatchResult::won).count(); }

    /** Each player's totals over the matches, in roster order. */
    public Map<String, Totals> totals() {
        var sums = new LinkedHashMap<String, Totals>();
        for (var run : runs.values()) {
            for (var p : run.players()) {
                var sum = sums.computeIfAbsent(p.name(), n -> new Totals(n, p.team(), 0, 0, 0, 0, 0, 0, 0, 0));
                boolean won = p.team().isEmpty() ? run.won() : p.team().equals(run.winner());
                sums.put(p.name(), sum.plus(p, won));
            }
        }
        var out = new LinkedHashMap<String, Totals>();
        for (var name : roster()) out.put(name, sums.get(name));
        return out;
    }

    /**
     * The series for {@code arena_status} and the match-end events: its id, arena, size, how far it has gone, each
     * match's outcome, the teams' wins and the players' totals (the keys a match's own players carry, plus matches,
     * wins and kills).
     */
    public Map<String, Object> report() {
        var out = new LinkedHashMap<String, Object>();
        out.put("id", id);
        out.put("arena", arena);
        out.put("mode", mode);
        out.put("of", of);
        out.put("played", played());
        out.put("finished", finished());
        out.put("teams", sided() ? teams() : List.of());
        if (sided()) {
            var wins = new LinkedHashMap<String, Integer>();
            for (var team : teams()) wins.put(team, wins(team));
            out.put("wins", wins);
        }
        out.put("draws", draws());
        if (!sided()) out.put("won", won());
        var list = new ArrayList<Map<String, Object>>();
        for (var run : runs.values()) {
            var row = new LinkedHashMap<String, Object>();
            row.put("match", run.match());
            row.put("outcome", run.state());
            if (run.winner() != null && !run.winner().isEmpty()) row.put("winner", run.winner());
            if (run.reason() != null) row.put("reason", run.reason());
            list.add(row);
        }
        out.put("runs", list);
        var players = new LinkedHashMap<String, Map<String, Object>>();
        totals().forEach((name, t) -> players.put(name, t.row()));
        out.put("players", players);
        return out;
    }
}
