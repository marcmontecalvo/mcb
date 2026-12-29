package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One match of a series from its kits to its row: dresses and starts it, sends every bot to fight, sends them again when
 * the match brings them back, and writes down what came of it. A row, once there, is the end of the match.
 */
final class MatchRun {
    /** Once a second is often enough to see a match or a job end. */
    private static final int LOOK_TICKS = SeriesSpec.TICKS;
    /** A job is published within a tick or two of its start. */
    private static final int UNSEEN_LOOKS = 2;
    private static final int RESUME_TRIES = 2;
    /** How long a body may take to settle after the start moved it into the arena; it takes no job before. */
    private static final int SETTLE_TICKS = 10 * SeriesSpec.TICKS;
    private static final List<String> PLAYER_STATS = List.of("mob_kills", "player_kills", "deaths", "damage_dealt", "damage_taken", "healing");

    private final SeriesSpec spec;
    private final Field field;
    private final String matchId;
    private final int number;
    private final List<Fighter> fighters;
    private final List<String> humans;
    private final JsonObject base = new JsonObject();
    private final JsonArray waveTimes = new JsonArray();
    private final JsonArray resumes = new JsonArray();
    private JsonObject match = new JsonObject();
    private JsonObject row;
    private Integer wave;
    private boolean registered;
    private boolean sent;
    private int age;
    private int idleLooks;

    /** One bot of the match and its jobs in it: a new one for each life. */
    private static final class Fighter {
        final String name;
        final BotTally tally = new BotTally();
        final List<String> ids = new ArrayList<>();
        final List<Field.Job> past = new ArrayList<>();
        Field.Job job;
        boolean over;
        boolean awaiting;
        int unseen;
        int respawns;
        int refusals;
        String trouble;

        Fighter(String name) { this.name = name; }

        void fight(String id) {
            if (job != null) past.add(job);
            ids.add(id);
            job = null;
            unseen = 0;
            refusals = 0;
            over = false;
            awaiting = false;
        }

        void look(Field.Job now) {
            if (over) return;
            if (now != null) job = now;
            else if (job == null && unseen++ >= UNSEEN_LOOKS) job = new Field.Job(Field.Job.FAILED, "the attack never started", new JsonObject());
            else if (job == null) return;
            over = now == null || now.over();
        }

        List<Field.Job> lives() {
            var out = new ArrayList<>(past);
            if (job != null) out.add(job);
            return out;
        }
    }

    MatchRun(SeriesSpec spec, Field field, int number) {
        this.spec = spec;
        this.field = field;
        this.number = number;
        matchId = "m-" + spec.id() + "-" + number;
        fighters = spec.bots().stream().map(Fighter::new).toList();
        humans = spec.humans();
        var asked = spec.match();
        base.addProperty("mode", spec.mode());
        base.add("participants", Json.strings(spec.people()));
        base.addProperty("respawn_mode", Objects.requireNonNullElse(Json.text(asked, "respawn_mode"), "elimination"));
        base.addProperty("respawn_count", Json.whole(asked, "respawn_count", 0));
        Json.copy(asked, "team_mobs", base);
        Json.copy(asked, "team_mob_kits", base);
        if (SeriesSummary.sided(spec.mode()) && fighters.size() <= 1) {
            base.addProperty("bot_team", fighters.isEmpty() ? null : spec.teamOf(fighters.getFirst().name));
        }
        if (spec.kit() != null) base.add("kit", Json.strings(items(spec.kit())));
    }

    private static List<String> items(JsonArray kit) {
        var out = new ArrayList<String>();
        for (var e : kit) out.add(String.valueOf(e.isJsonObject() ? Json.text(e.getAsJsonObject(), "item") : e.getAsString()));
        return out;
    }

    /** What came of the match; null while it is played. */
    JsonObject row() { return row; }

    void begin() {
        try {
            for (var f : fighters) if (!spec.planned(f.name)) field.dress(f.name, spec.kit(), true);
            for (var h : humans) if (!spec.planned(h)) field.dress(h, spec.kit(), false);
            var begun = field.start(spec.start(number));
            for (var key : List.of("respawn_mode", "respawn_count", "respawn_delay_ticks")) {
                if (Json.get(begun, key) != null) base.add(key, begun.get(key));
            }
            if (Json.get(begun, "kits") != null) base.add("kit_assignment", begun.get("kits").deepCopy());
        } catch (Field.Refused e) {
            refuse("not_started", e, null);
        }
    }

    private void refuse(String outcome, Field.Refused why, String bot) {
        var out = base.deepCopy();
        out.remove("respawn_delay_ticks");
        out.addProperty("outcome", outcome);
        out.addProperty("error", why.getMessage());
        if (!why.issues().isEmpty()) out.add("issues", Json.strings(why.issues()));
        if (bot != null) out.addProperty("refused_by", bot);
        row = out;
    }

    void tick() {
        if (row != null) return;
        age++;
        if (!sent) {
            if (!settled() && age <= SETTLE_TICKS) {
                if (age % LOOK_TICKS == 0) endedEarly();
                return;
            }
            sent = true;
            send();
        }
        for (var f : fighters) {
            var bot = field.body(f.name);
            if (bot != null) f.tally.health(bot.health());
        }
        if (row == null && age % LOOK_TICKS == 0) look();
        if (row == null && age >= spec.timeoutTicks()) cut("timeout");
    }

    /** Whether every bot can take a job; one that never can says why when it is sent in. */
    private boolean settled() {
        return fighters.stream().allMatch(f -> field.body(f.name) instanceof Field.Bot bot && bot.ready());
    }

    private void endedEarly() {
        read();
        if (!running()) finish(Objects.requireNonNullElse(Json.text(match, "state"), "unknown"));
    }

    /** The match is on: tells the bots whose side they are on and sends them in. */
    private void send() {
        read();
        if (!fighters.isEmpty()) register();
        for (var f : fighters) {
            try {
                f.fight(field.attack(f.name, spec.arena()));
            } catch (Field.Refused e) {
                end();
                refuse("refused", e, f.name);
                return;
            }
        }
    }

    private void register() {
        var teams = spec.teams() != null ? spec.teams() : Map.of(SeriesSpec.COOP, spec.people());
        try {
            field.team(new Field.Side(matchId, spec.arena(), spec.mode(), teams, spec.solo(), spec.roles()));
            registered = true;
        } catch (Field.Refused e) {
            registered = false; // the bots still fight, each for itself
        }
    }

    private void read() {
        var now = field.match(spec.arena());
        if (now != null) match = now;
        var at = Json.number(match, "wave_index");
        if (at == null) return;
        if (wave != null && at.intValue() > wave) {
            var passed = new JsonObject();
            passed.addProperty("wave", at.intValue());
            passed.addProperty("t", seconds(age));
            waveTimes.add(passed);
        }
        wave = at.intValue();
    }

    private static double seconds(int ticks) { return Json.round(ticks / (double) SeriesSpec.TICKS, 1); }

    private boolean running() { return "running".equals(Json.text(match, "state")); }

    private void look() {
        read();
        for (var f : fighters) if (!f.over) f.look(field.job(f.ids.getLast()));
        if (running()) for (var f : fighters) bringBack(f);
        if (!fighters.stream().allMatch(f -> f.over) || active()) {
            idleLooks = 0;
        } else if (!running()) {
            finish(Objects.requireNonNullElse(Json.text(match, "state"), "unknown"));
        } else if (idleLooks++ > 0) {
            cut("abandoned"); // or the next match finds this one still going
        }
    }

    private JsonObject participant(String name) {
        for (var e : Json.array(match, "participants")) {
            if (e instanceof JsonObject p && name.equalsIgnoreCase(Json.text(p, "name"))) return p;
        }
        return null;
    }

    private static boolean returning(JsonObject p) { return Json.yes(p, "returning") || "returning".equals(Json.text(p, "state")); }

    /** Whether a running match goes on without any bot fighting: for a person, a return to come, or the sides' mobs. */
    private boolean active() {
        if (!running()) return false;
        if (fighters.isEmpty() || fighters.stream().anyMatch(f -> f.awaiting)) return true;
        for (var e : Json.array(match, "participants")) {
            if (!(e instanceof JsonObject p)) continue;
            if (returning(p) || Json.yes(p, "alive") && SeriesSpec.has(humans, String.valueOf(Json.text(p, "name")))) return true;
        }
        var mobs = Json.object(match, "teams_allied_mobs_alive");
        for (var team : mobs.keySet()) if (Json.whole(mobs, team, 0) > 0) return true;
        return !Json.object(match, "team_mobs").isEmpty();
    }

    /** Follows a bot through its respawn: once it is back and ready it is dressed again (when it came back bare) and fights on. */
    private void bringBack(Fighter f) {
        var p = participant(f.name);
        if (p == null) return;
        if (returning(p)) {
            f.awaiting = true;
            return;
        }
        var state = Json.text(p, "state");
        if ("eliminated".equals(state) || "forfeited".equals(state)) {
            f.awaiting = false;
            return;
        }
        int used = Json.whole(p, "respawns_used", 0);
        if (used > f.respawns) {
            f.respawns = used;
            f.awaiting |= f.over;
        }
        if (!f.awaiting || !f.over || !Json.yes(p, "alive")) return;
        var bot = field.body(f.name);
        if (bot != null && bot.ready() && !bot.busy()) resume(f);
    }

    private void resume(Fighter f) {
        try {
            boolean bare = spec.kit() != null && !spec.planned(f.name) && !field.carries(f.name, spec.kit());
            if (bare) field.dress(f.name, spec.kit(), true);
            f.fight(field.attack(f.name, spec.arena()));
            var back = new JsonObject();
            back.addProperty("bot", f.name);
            back.addProperty("t", seconds(age));
            back.addProperty("job_id", f.ids.getLast());
            back.addProperty("rekitted", bare);
            resumes.add(back);
        } catch (Field.Refused e) {
            if (++f.refusals < RESUME_TRIES) return;
            f.awaiting = false;
            f.trouble = e.getMessage();
        }
    }

    void step(String jobId, JsonObject step) {
        for (var f : fighters) if (f.ids.contains(jobId)) f.tally.step(step);
    }

    /** Ends the match now, whatever stands. */
    void cut(String outcome) {
        if (row != null) return;
        read();
        end();
        finish(outcome);
    }

    private void end() {
        for (var f : fighters) field.halt(f.name);
        field.stop(spec.arena());
        leave();
    }

    private void leave() {
        if (registered) field.disband(matchId);
        registered = false;
    }

    /** Who fights whom and how it stands; null when no bot is told about it. */
    JsonObject hunting() {
        if (!registered) return null;
        var out = new JsonObject();
        out.addProperty("match_id", matchId);
        out.addProperty("arena", spec.arena());
        out.addProperty("mode", spec.mode());
        out.add("teams", Json.teams(spec.teams() != null ? spec.teams() : Map.of(SeriesSpec.COOP, spec.people())));
        out.add("solo", Json.strings(spec.solo()));
        var roles = new JsonObject();
        spec.roles().forEach(roles::addProperty);
        out.add("roles", roles);
        out.add("match", match);
        return out;
    }

    private void finish(String outcome) {
        leave();
        var out = base.deepCopy();
        out.remove("respawn_delay_ticks");
        out.addProperty("outcome", outcome);
        out.addProperty("reason", Json.text(match, "reason"));
        fromJobs("waves_cleared", "wave_index", out);
        fromJobs("waves", "waves", out);
        out.addProperty("seconds", seconds(Json.whole(match, "ticks", age)));
        out.addProperty("min_health", fighters.stream().map(f -> f.tally.low()).reduce(null, Json::lower));
        out.add("wave_times", waveTimes);
        board(out);
        out.add("respawns", respawns());
        botRows(out, outcome);
        if (!Json.array(match, "kit_rerolls").isEmpty()) Json.child(out, "kit_assignment").add("respawn_rerolls", match.get("kit_rerolls").deepCopy());
        row = out;
    }

    /** The most any bot saw, for one that died early missed the later waves; what the match says when no bot does. */
    private void fromJobs(String key, String matchKey, JsonObject out) {
        com.google.gson.JsonElement most = null;
        for (var f : fighters) {
            for (var life : f.lives()) {
                var seen = Json.get(life.result(), key);
                if (seen != null && (most == null || seen.getAsInt() > most.getAsInt())) most = seen;
            }
        }
        out.add(key, most != null ? most : Json.get(match, matchKey));
    }

    private void botRows(JsonObject out, String outcome) {
        var rows = new LinkedHashMap<String, JsonObject>();
        for (var f : fighters) {
            var team = SeriesSummary.sided(spec.mode()) ? spec.teamOf(f.name) : null;
            var bot = f.tally.row(f.lives(), team, match, outcome);
            if (f.trouble != null) bot.addProperty("error", f.trouble);
            rows.put(f.name, bot);
        }
        if (rows.isEmpty()) {
            out.add("job_state", null);
            out.add("error", null);
        } else if (rows.size() == 1) {
            rows.forEach((name, bot) -> {
                bot.remove("team"); // bot_team says it
                out.addProperty("bot", name);
                bot.entrySet().forEach(e -> out.add(e.getKey(), e.getValue()));
            });
        } else {
            BotTally.totals(rows).entrySet().forEach(e -> out.add(e.getKey(), e.getValue()));
            var bots = new JsonObject();
            rows.forEach(bots::add);
            out.add("bots", bots);
        }
    }

    /** The match's own tally: who won, and what each player did. */
    private void board(JsonObject out) {
        Json.copy(match, "winner", out);
        var players = new JsonObject();
        for (var e : Json.array(match, "participants")) {
            if (!(e instanceof JsonObject p) || Json.text(p, "name") == null) continue;
            var entry = new JsonObject();
            Json.copy(p, "team", entry);
            for (var stat : PLAYER_STATS) {
                if (Json.get(p, stat) != null) entry.add(stat, p.get(stat));
                else entry.addProperty(stat, 0);
            }
            players.add(Json.text(p, "name"), entry);
        }
        if (!players.isEmpty()) out.add("players", players);
        for (var key : List.of("team_kills", "series", "teams_allied_mobs_alive", "teams_total_alive", "allied_team_kills")) Json.copy(match, key, out);
    }

    private JsonObject respawns() {
        var told = Json.object(match, "respawns");
        var out = new JsonObject();
        out.add("mode", told.has("mode") ? told.get("mode") : base.get("respawn_mode"));
        out.add("count", told.has("count") ? told.get("count") : base.get("respawn_count"));
        out.add("events", Json.array(told, "events").deepCopy());
        out.add("bot_resumes", resumes);
        Json.copy(base, "respawn_delay_ticks", out);
        if (out.has("respawn_delay_ticks")) out.add("delay_ticks", out.remove("respawn_delay_ticks"));
        Json.copy(told, "delay_ticks", out);
        Json.copy(told, "teams", out);
        var participants = new JsonObject();
        for (var e : Json.array(match, "participants")) {
            if (!(e instanceof JsonObject p) || Json.text(p, "name") == null) continue;
            var one = new JsonObject();
            for (var key : List.of("team", "state", "deaths", "respawns_used", "respawns_left")) Json.copy(p, key, one);
            if (one.has("state") || one.has("respawns_used") || one.has("respawns_left")) participants.add(Json.text(p, "name"), one);
        }
        if (!participants.isEmpty()) out.add("participants", participants);
        return out;
    }
}
