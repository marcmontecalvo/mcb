package com.vulpine.mcb.body;

import static com.vulpine.mcb.core.job.JobPayload.bad;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.vulpine.mcb.core.combat.Directive;
import com.vulpine.mcb.core.combat.TeamBook;
import com.vulpine.mcb.core.job.JobPayload;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * The team ops of a body, over the hub's {@link TeamBook}:
 * <ul>
 * <li>{@code team_set {teams: {name: [members]}, arena?, mode?, match_id?, solo?, roles?}} replaces every team;
 * <li>{@code team_clear {match_id?}} clears them (with a match id, only that match's);
 * <li>{@code team_note {team, plan? | strategy? {mode, focus?, leader?} | message?, by?, sender?, channel?}}.
 * </ul>
 * Replies {@code <op>_done}, or {@code <op>_failed} ({@code reason} code, {@code detail}). One server tick. A bot's order
 * for the fight comes by the order desk ({@link #direct}).
 */
final class TeamOps {
    private TeamOps() {}

    static final List<String> OPS = List.of("team_set", "team_clear", "team_note");

    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type OBJECT = new TypeToken<Map<String, Object>>() { }.getType();

    /** {@code tick} is the server's. */
    static void run(String op, JsonObject request, long sequence, TeamBook book, long tick,
                    BiConsumer<String, Map<String, Object>> emit) {
        try {
            Map<String, Object> args = GSON.fromJson(request, OBJECT);
            var reply = new LinkedHashMap<String, Object>();
            switch (op) {
                case "team_set" -> reply.put("snapshot", set(book, args));
                case "team_clear" -> {
                    reply.put("cleared", book.clear(text(args, "match_id")));
                    reply.put("snapshot", book.snapshotAll(tick));
                }
                case "team_note" -> note(book, args, reply);
                default -> throw new IllegalArgumentException("unknown_op: " + op);
            }
            reply.put("request_sequence", sequence);
            emit.accept(op + "_done", reply);
        } catch (RuntimeException error) {
            String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            int colon = message.indexOf(':');
            emit.accept(op + "_failed", Map.of("request_sequence", sequence,
                    "reason", colon < 0 ? message : message.substring(0, colon),
                    "detail", colon < 0 ? "" : message.substring(colon + 1).strip()));
        }
    }

    /**
     * Gives the bot the order in {@code args} (none without a {@code mode}) and tells the one it holds now. A weapon the
     * attack job cannot wield is not honoured: {@code weapon_dropped} says so rather than keep it quietly.
     */
    static Map<String, Object> direct(TeamBook book, String bot, Map<String, Object> args, String by) {
        String weapon = text(args, "weapon");
        boolean dropped = args.get("mode") != null && weapon != null && com.vulpine.mcb.core.combat.Weapons.of(weapon).isEmpty();
        if (args.get("mode") != null) {
            var order = new LinkedHashMap<>(args);
            if (dropped) order.remove("weapon");
            book.direct(bot, Directive.parse(order, by, book.nowMs()));
        }
        var held = new LinkedHashMap<>(book.directive(bot).toMap(book.nowMs()));
        if (dropped) held.put("weapon_dropped", true);
        return held;
    }

    /** A line said to one team alone. */
    record Spoken(String team, String sender, String text) {}

    /** What a {@code team_note} says on the team's own channel, or null: public lines are heard where they are said. */
    static Spoken spoken(JsonObject request) {
        String team = string(request, "team"), sender = string(request, "sender"), text = string(request, "message");
        String channel = string(request, "channel");
        return team == null || sender == null || text == null || channel != null && !channel.equals("team") ? null
                : new Spoken(team, sender, text);
    }

    private static String string(JsonObject from, String key) {
        return from.get(key) instanceof com.google.gson.JsonPrimitive value && value.isString() ? value.getAsString() : null;
    }

    private static Map<String, Object> set(TeamBook book, Map<String, Object> args) {
        Map<String, List<String>> teams = new LinkedHashMap<>();
        for (var entry : JobPayload.object(args.get("teams"), "teams").entrySet()) {
            teams.put(entry.getKey(), names(entry.getValue(), "teams"));
        }
        Map<String, String> roles = new LinkedHashMap<>();
        if (args.get("roles") != null) {
            for (var entry : JobPayload.object(args.get("roles"), "roles").entrySet()) {
                if (!(entry.getValue() instanceof String role)) throw bad("roles");
                roles.put(entry.getKey(), role);
            }
        }
        List<String> solo = args.get("solo") == null ? List.of() : names(args.get("solo"), "solo");
        return book.set(teams, text(args, "arena"), text(args, "mode"), text(args, "match_id"), solo, roles);
    }

    private static void note(TeamBook book, Map<String, Object> args, Map<String, Object> reply) {
        String team = text(args, "team");
        if (team == null) throw bad("team");
        String by = text(args, "by");
        boolean any = false;
        if (args.get("plan") != null) {
            book.plan(team, text(args, "plan"), by);
            any = true;
        }
        if (args.get("strategy") != null) {
            var strategy = JobPayload.object(args.get("strategy"), "strategy");
            reply.put("strategy", book.strategy(team, text(strategy, "mode"), text(strategy, "focus"),
                    text(strategy, "leader"), by));
            any = true;
        }
        if (args.get("message") != null) {
            String channel = text(args, "channel");
            book.note(team, text(args, "sender"), text(args, "message"), channel);
            any = true;
        }
        if (!any) throw bad("plan, strategy or message");
    }

    /** A string field, null when absent; anything else is refused. */
    private static String text(Map<String, Object> args, String field) {
        Object value = args.get(field);
        if (value == null) return null;
        if (!(value instanceof String s)) throw bad(field);
        return s;
    }

    private static List<String> names(Object raw, String field) {
        var out = new ArrayList<String>();
        for (Object item : JobPayload.list(raw, field, 64)) {
            if (!(item instanceof String s)) throw bad(field);
            out.add(s);
        }
        return out;
    }
}
