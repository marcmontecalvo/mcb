package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A body's {@code /state} as whoever asks after the bot is shown it. Pure (tested by {@code BodyLookTest}). */
final class BodyLook {
    private BodyLook() {}

    /** {@code tick, body_state, position, health, food, inventory} (how many of each item) and the {@code players} in sight. */
    static Map<String, Object> of(Map<String, Object> state) {
        var body = state.get("body") instanceof Map<?, ?> map ? map : Map.of();
        var position = body.get("position") instanceof List<?> at ? at.stream().map(axis -> ((Number) axis).doubleValue()).toList() : null;
        var out = new LinkedHashMap<String, Object>();
        out.put("tick", state.get("tick"));
        out.put("body_state", state.get("state"));
        out.put("position", position == null ? null : rounded(position, 100));
        out.put("health", body.get("health"));
        out.put("food", body.get("food"));
        out.put("inventory", counts(body.get("inventory")));
        out.put("players", players(state.get("visible_entities"), position));
        return out;
    }

    static Map<String, Integer> counts(Object stacks) {
        var out = new LinkedHashMap<String, Integer>();
        if (stacks instanceof List<?> held) for (var stack : held)
            if (stack instanceof Map<?, ?> row && row.get("item") instanceof String item && row.get("count") instanceof Integer count)
                out.merge(item, count, Integer::sum);
        return out;
    }

    private static List<Map<String, Object>> players(Object seen, List<Double> from) {
        var out = new ArrayList<Map<String, Object>>();
        if (!(seen instanceof List<?> entities)) return out;
        for (var entity : entities) {
            if (!(entity instanceof Map<?, ?> row) || !"minecraft:player".equals(row.get("type")) || !(row.get("position") instanceof List<?> raw)) continue;
            var at = raw.stream().map(axis -> ((Number) axis).doubleValue()).toList();
            var player = new LinkedHashMap<String, Object>();
            player.put("name", row.get("name"));
            player.put("position", rounded(at, 10));
            player.put("distance", from == null ? null : Math.round(10 * Math.sqrt(square(at.get(0) - from.get(0)) + square(at.get(1) - from.get(1))
                    + square(at.get(2) - from.get(2)))) / 10.0);
            out.add(player);
        }
        return out;
    }

    private static double square(double n) { return n * n; }

    private static List<Double> rounded(List<Double> at, double to) { return at.stream().map(axis -> Math.round(axis * to) / to).toList(); }
}
