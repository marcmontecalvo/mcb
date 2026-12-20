package com.vulpine.mcb.core.arena.standings;

import java.util.List;

/** The series the Python standings tests used: a five-match duel three matches in, and a two-match co-op hunt. */
final class SeriesFixtures {
    private SeriesFixtures() {}

    static final List<String> DUEL_TEAMS = List.of("red", "blue");

    static Stat stat(String name, String team, int mobs, int players, int deaths, double dealt, double taken, double healing) {
        return new Stat(name, team, mobs, players, deaths, dealt, taken, healing);
    }

    /** MCBot (red) against Ann and Bob (blue): red won match 1, blue match 2, match 3 was a draw. */
    static SeriesRecord duel() {
        var record = new SeriesRecord("s1", "duel", "teams", 5);
        record.add(new MatchResult(1, "won", "red", null, DUEL_TEAMS, List.of(
                stat("MCBot", "red", 0, 2, 0, 40, 12, 8),
                stat("Ann", "blue", 0, 0, 1, 7.5, 20, 0),
                stat("Bob", "blue", 0, 0, 1, 5, 20, 0))));
        record.add(new MatchResult(2, "won", "blue", null, DUEL_TEAMS, List.of(
                stat("MCBot", "red", 0, 0, 1, 30, 20, 10),
                stat("Ann", "blue", 0, 1, 0, 12.5, 10, 4),
                stat("Bob", "blue", 0, 0, 0, 9, 6, 0))));
        record.add(new MatchResult(3, "lost", null, "draw", DUEL_TEAMS, List.of(
                stat("MCBot", "red", 0, 0, 0, 0, 0, 0),
                stat("Ann", "blue", 0, 0, 0, 0, 0, 0),
                stat("Bob", "blue", 0, 0, 0, 0, 0, 0))));
        return record;
    }

    /** MCBot and Ann against the waves: won, then lost. */
    static SeriesRecord hunt() {
        var record = new SeriesRecord("s2", "vault", "waves", 2);
        record.add(new MatchResult(1, "won", null, null, List.of(), List.of(
                stat("MCBot", "", 9, 0, 0, 0, 0, 0), stat("Ann", "", 4, 0, 0, 0, 0, 0))));
        record.add(new MatchResult(2, "lost", null, "participants_down", List.of(), List.of(
                stat("MCBot", "", 2, 0, 0, 0, 0, 0), stat("Ann", "", 5, 0, 0, 0, 0, 0))));
        return record;
    }
}
