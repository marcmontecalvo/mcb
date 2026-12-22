package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What one bot did in one match, over every life it had in it: its fights step by step, and its jobs' ends. */
final class BotTally {
    /** How many flights' detail a bot's row keeps (the counts cover all of them). */
    private static final int MAX_FLIGHTS = 8;
    private static final Set<String> USES = Set.of("eat", "drink", "throw");

    private final JsonObject hurt = new JsonObject();
    private final JsonObject picks = new JsonObject();
    private final JsonObject uses = new JsonObject();
    private final JsonObject abilities = new JsonObject();
    private final com.google.gson.JsonArray flights = new com.google.gson.JsonArray();
    private String killedBy;
    private boolean died;
    private Double low;

    void health(double now) { low = Json.lower(low, now); }

    Double low() { return low; }

    void step(JsonObject step) {
        var action = String.valueOf(Json.text(step, "action"));
        Json.add(hurt, Json.object(step, "hurt_by"));
        var killer = filled(step, "killed_by");
        if (killer != null) killedBy = killer;
        died |= killer != null || action.equals("died");
        var target = filled(step, "target_type");
        var weapon = filled(step, "weapon");
        if (target != null && weapon != null) Json.count(Json.child(picks, target), weapon, 1);
        var moves = Json.object(step, "moves");
        for (var move : moves.keySet()) Json.count(abilities, move, moves.get(move).getAsLong());
        // a spear fight's ticks by what LanceLogic chose, and the held charges that hit
        var lance = Json.object(step, "lance");
        for (var move : lance.keySet()) Json.count(abilities, "lance_" + move, lance.get(move).getAsLong());
        var charges = Json.array(step, "charge_log").size();
        if (charges > 0) Json.count(abilities, "charge_hits", charges);
        var gaveUp = filled(step, "smash_given_up");
        if (gaveUp != null) Json.count(abilities, "smash_given_up_" + gaveUp, 1);
        for (var f : Json.array(step, "fly_log")) {
            if (!(f instanceof JsonObject flight)) continue;
            Json.count(abilities, "flight_ended_" + Json.text(flight, "ended"), 1);
            if (flights.size() < MAX_FLIGHTS) flights.add(flight.deepCopy());
        }
        if (action.equals("pearl_hop")) Json.count(abilities, Json.yes(step, "ok") ? "pearl_hop" : "pearl_hop_failed", 1);
        var purpose = filled(step, "purpose");
        if (USES.contains(action) && Json.yes(step, "ok") && purpose != null) {
            var potion = filled(step, "potion");
            Json.count(Json.child(uses, purpose), String.valueOf(potion != null ? potion : Json.text(step, "item")), 1);
        }
    }

    /** The text of a field; null when it is missing or empty. */
    static String filled(JsonObject o, String key) {
        var text = Json.text(o, key);
        return text == null || text.isEmpty() ? null : text;
    }

    /** {@code lives}: the bot's jobs in the match, the last one last. {@code team} is null in a match without sides. */
    JsonObject row(List<Field.Job> lives, String team, JsonObject match, String outcome) {
        var out = new JsonObject();
        var last = lives.isEmpty() ? null : lives.getLast();
        out.addProperty("min_health", low);
        out.addProperty("job_state", last == null ? null : last.state());
        out.addProperty("error", last == null ? null : last.error());
        out.add("hurt_by", hurt.deepCopy());
        out.addProperty("killed_by", killedBy);
        out.addProperty("died", died);
        out.add("picks", picks.deepCopy());
        out.add("uses", uses.deepCopy());
        if (!abilities.isEmpty()) out.add("abilities", abilities.deepCopy());
        if (!flights.isEmpty()) out.add("flights", flights.deepCopy());
        var results = lives.stream().map(Field.Job::result).toList();
        sum(results, "hits", "hits", out);
        sum(results, "damage", "damage", out);
        sum(results, "kills", "bot_kills", out);
        if (lives.size() > 1) out.addProperty("respawn_resumes", lives.size() - 1);
        if (team != null) {
            out.addProperty("team", team);
            if ("won".equals(outcome) || "lost".equals(outcome)) out.addProperty("bot_won", team.equals(Json.text(match, "winner")));
        }
        return out;
    }

    /** The sum of a field over the rows that have it (none: no field): damage to two decimals, the rest whole. */
    private static void sum(Iterable<JsonObject> rows, String field, String as, JsonObject out) {
        var values = new ArrayList<Double>();
        for (var r : rows) if (Json.number(r, field) != null) values.add(Json.number(r, field));
        if (values.isEmpty()) return;
        double total = values.stream().map(BigDecimal::new).reduce(BigDecimal.ZERO, BigDecimal::add).doubleValue(); // exact until rounded
        if (field.equals("damage")) out.addProperty(as, Json.round(total, 2));
        else out.addProperty(as, Math.round(total));
    }

    /** What several bots did together. */
    static JsonObject totals(Map<String, JsonObject> rows) {
        var out = new JsonObject();
        for (var field : List.of("bot_kills", "hits", "damage")) sum(rows.values(), field, field, out);
        var hurt = new JsonObject();
        var uses = new JsonObject();
        var abilities = new JsonObject();
        for (var r : rows.values()) {
            Json.add(hurt, Json.object(r, "hurt_by"));
            merge(uses, Json.object(r, "uses"));
            Json.add(abilities, Json.object(r, "abilities"));
        }
        out.add("hurt_by", hurt);
        out.add("uses", uses);
        if (!abilities.isEmpty()) out.add("abilities", abilities);
        return out;
    }

    static void merge(JsonObject uses, JsonObject more) {
        for (var purpose : more.keySet()) {
            var used = more.getAsJsonObject(purpose);
            for (var what : used.keySet()) Json.count(Json.child(uses, purpose), what, used.get(what).getAsLong());
        }
    }
}
