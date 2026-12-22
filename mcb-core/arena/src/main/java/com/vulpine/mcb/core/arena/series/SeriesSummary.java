package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** A series in numbers, from the rows of its matches. */
final class SeriesSummary {
    private static final Set<String> SIDED = Set.of("teams", "race");

    private final JsonObject hurt = new JsonObject();
    private final JsonObject uses = new JsonObject();
    private final JsonObject abilities = new JsonObject();
    private final JsonObject killers = new JsonObject();
    private final JsonObject each = new JsonObject();
    private final JsonObject outcomes = new JsonObject();
    private final JsonObject winners = new JsonObject();
    private final JsonObject allied = new JsonObject();
    private final List<Double> times = new ArrayList<>();
    private final List<Double> cleared = new ArrayList<>();
    private Double low;
    private int won;
    private int wins;

    private SeriesSummary() {}

    static JsonObject of(List<JsonObject> rows) {
        var out = new JsonObject();
        out.addProperty("runs", rows.size());
        if (rows.isEmpty()) return out;
        var sum = new SeriesSummary();
        rows.forEach(sum::add);
        return sum.write(out, rows);
    }

    private void add(JsonObject r) {
        for (var b : bots(r).entrySet()) {
            var row = b.getValue().getAsJsonObject();
            Json.add(hurt, Json.object(row, "hurt_by"));
            BotTally.merge(uses, Json.object(row, "uses"));
            Json.add(abilities, Json.object(row, "abilities"));
            var killer = BotTally.filled(row, "killed_by");
            if (killer != null) Json.count(killers, killer, 1);
            if (Json.yes(row, "bot_won")) wins++;
            if (!b.getKey().isEmpty()) tally(Json.child(each, b.getKey()), row);
        }
        var outcome = Json.text(r, "outcome");
        Json.count(outcomes, String.valueOf(outcome), 1);
        var winner = BotTally.filled(r, "winner");
        if (winner != null) Json.count(winners, winner, 1);
        var seconds = Json.number(r, "seconds");
        if ("won".equals(outcome)) {
            won++;
            if (seconds != null) times.add(seconds);
        }
        low = Json.lower(low, Json.number(r, "min_health"));
        var waves = Json.number(r, "waves_cleared");
        if (waves != null) cleared.add(waves);
        var kills = Json.object(r, "allied_team_kills");
        for (var team : kills.keySet()) Json.count(allied, team, Json.whole(kills, team, 0));
    }

    private JsonObject write(JsonObject out, List<JsonObject> rows) {
        out.addProperty("won", won);
        out.addProperty("win_rate", won / (double) rows.size());
        out.add("outcomes", outcomes);
        out.add("winners", winners);
        out.addProperty("bot_wins", wins);
        out.addProperty("median_won_seconds", median(times));
        out.addProperty("max_won_seconds", times.stream().max(Double::compare).orElse(null));
        out.addProperty("min_health", low);
        out.addProperty("mean_waves_cleared", mean(cleared));
        out.add("hurt_by", worstFirst(hurt));
        out.add("killed_by", killers);
        out.add("uses", uses);
        if (!abilities.isEmpty()) out.add("abilities", abilities);
        out.add("players", players(rows));
        if (!each.isEmpty()) out.add("bots", each);
        if (!allied.isEmpty()) out.add("allied_team_kills", allied);
        return out;
    }

    private static Double mean(List<Double> values) {
        if (values.isEmpty()) return null;
        return values.stream().mapToDouble(Double::doubleValue).sum() / values.size();
    }

    private static Double median(List<Double> values) {
        if (values.isEmpty()) return null;
        var sorted = values.stream().sorted().toList();
        int half = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(half) : (Double) ((sorted.get(half - 1) + sorted.get(half)) / 2);
    }

    private static JsonObject worstFirst(JsonObject hurt) {
        var out = new JsonObject();
        hurt.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue().getAsDouble(), a.getValue().getAsDouble()))
                .toList().forEach(e -> out.add(e.getKey(), e.getValue()));
        return out;
    }

    /** Each bot of a match and its row; the match's own row when it had one bot (or none: under no name). */
    private static JsonObject bots(JsonObject row) {
        var many = Json.object(row, "bots");
        if (!many.isEmpty()) return many;
        var one = new JsonObject();
        one.add(Objects.requireNonNullElse(Json.text(row, "bot"), ""), row);
        return one;
    }

    private static void tally(JsonObject total, JsonObject bot) {
        Json.count(total, "runs", 1);
        Json.count(total, "wins", Json.yes(bot, "bot_won") ? 1 : 0);
        Json.count(total, "bot_kills", Json.whole(bot, "bot_kills", 0));
        Json.count(total, "deaths", Json.yes(bot, "died") || BotTally.filled(bot, "killed_by") != null ? 1 : 0);
        Json.add(Json.child(total, "hurt_by"), Json.object(bot, "hurt_by"));
        total.addProperty("min_health", Json.lower(Json.number(total, "min_health"), Json.number(bot, "min_health")));
    }

    /** Each player's totals as the last match that told them had them. */
    private static JsonObject players(List<JsonObject> rows) {
        for (var r : rows.reversed()) {
            var players = Json.object(Json.object(r, "series"), "players");
            if (!players.isEmpty()) return players.deepCopy();
        }
        return new JsonObject();
    }

    static boolean sided(String mode) { return SIDED.contains(mode); }

    /** One match in a line. */
    static String line(int number, int of, JsonObject row) {
        var out = new StringBuilder("run " + number + "/" + of + ": ").append(end(row));
        if (Json.whole(row, "waves", 0) != 0) {
            out.append(" waves ").append(Objects.requireNonNullElse(Json.text(row, "waves_cleared"), "?")).append('/').append(Json.text(row, "waves"));
        }
        var seconds = Json.text(row, "seconds");
        if (seconds != null) out.append(" in ").append(seconds).append('s');
        var health = Json.text(row, "min_health");
        if (health != null) out.append(", min health ").append(health);
        var error = BotTally.filled(row, "error");
        return error == null ? out.toString() : out + " (" + error + ")";
    }

    private static String end(JsonObject row) {
        var winner = BotTally.filled(row, "winner");
        if (winner != null) return winner + " won";
        var outcome = Json.text(row, "outcome");
        if ("lost".equals(outcome) && sided(String.valueOf(Json.text(row, "mode")))) {
            var reason = Json.text(row, "reason");
            return "no winner" + (reason == null ? "" : " (" + reason + ")");
        }
        return outcome;
    }
}
