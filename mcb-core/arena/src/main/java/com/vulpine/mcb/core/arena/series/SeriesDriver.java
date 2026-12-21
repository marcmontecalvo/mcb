package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Plays a series of the same match on the server: waits for its people to be ready and its bots to be free, plays each
 * match ({@link MatchRun}) and keeps every match's row and the series' summary. Whoever asked for it reads them with
 * {@link #status}; nothing here waits for anybody outside the server.
 */
public final class SeriesDriver {
    /** A bot that died in the last match is back by then. */
    private static final int BOTS_TICKS = 90 * SeriesSpec.TICKS;
    private static final Set<String> NEVER_PLAYED = Set.of("not_started", "refused");

    private enum Phase { PLAYERS, BOTS, MATCH, OVER }

    private final SeriesSpec spec;
    private final Field field;
    private final List<String> notes = new ArrayList<>();
    private final List<JsonObject> rows = new ArrayList<>();
    private JsonObject summary = SeriesSummary.of(List.of());
    private String state = "running";
    private String error;
    private Phase phase;
    private ReadyCheck check;
    private MatchRun run;
    private int number;
    private int waited;

    public SeriesDriver(SeriesSpec spec, Field field) {
        this.spec = spec;
        this.field = field;
        next();
    }

    public String id() { return spec.id(); }

    public boolean over() { return phase == Phase.OVER; }

    private void next() {
        number++;
        waited = 0;
        run = null;
        boolean ask = !spec.humans().isEmpty() && (number > 1 || spec.waitFirst());
        phase = ask ? Phase.PLAYERS : Phase.BOTS;
        var which = "Arena " + spec.arena() + (number > 1 ? ", match " + number + " of " + spec.matches() + "," : "");
        check = ask ? new ReadyCheck(field, spec.people(), which, notes::add) : null;
    }

    /** Once per server tick. */
    public void tick() {
        switch (phase) {
            case PLAYERS -> players();
            case BOTS -> bots();
            case MATCH -> {
                run.tick();
                if (run.row() != null) record();
            }
            case OVER -> { }
        }
    }

    private void players() {
        if (waited++ % SeriesSpec.TICKS != 0) return;
        if (check.look()) {
            phase = Phase.BOTS;
            waited = 0;
        } else if (waited > spec.readyTicks()) {
            var why = check.missing() + " after " + seconds(spec.readyTicks()) + "s";
            fail("players_not_ready: " + why, why);
        }
    }

    private static String seconds(int ticks) {
        return BigDecimal.valueOf(ticks / (double) SeriesSpec.TICKS).stripTrailingZeros().toPlainString();
    }

    private void bots() {
        if (number == 1 && waited == 0) operators();
        for (var name : spec.bots()) {
            var bot = field.body(name);
            if (bot != null && bot.ready() && !bot.busy()) continue;
            if (++waited > BOTS_TICKS) fail(name + " is not ready", name + " is not ready");
            return;
        }
        run = new MatchRun(spec, field, number);
        phase = Phase.MATCH;
        run.begin();
        if (run.row() != null) record();
    }

    private void operators() {
        spec.ops().forEach((player, on) -> {
            if (SeriesSpec.has(spec.bots(), player)) return;
            try {
                field.operator(player, on);
                notes.add(player + ": operator " + (on ? "on" : "off"));
            } catch (Field.Refused e) {
                notes.add(player + ": operator status not set (" + e.getMessage() + ")");
            }
        });
    }

    private void fail(String why, String detail) {
        notes.add("run " + number + ": " + detail + "; the series stops");
        finish("failed", why);
    }

    private void finish(String how, String why) {
        state = how;
        error = why;
        phase = Phase.OVER;
    }

    private void record() {
        write();
        if (sameFailureTwice()) fail(Json.text(rows.getLast(), "error"), "the same failure as the match before");
        else if (number == spec.matches()) finish("finished", null);
        else next();
    }

    private void write() {
        var row = run.row();
        rows.add(row);
        summary = SeriesSummary.of(rows);
        notes.add(SeriesSummary.line(number, spec.matches(), row));
    }

    /** Whether two matches in a row could not be played for the same reason: a third would not either. */
    private boolean sameFailureTwice() {
        if (rows.size() < 2) return false;
        var last = rows.getLast();
        var before = rows.get(rows.size() - 2);
        var why = Json.text(last, "error");
        return NEVER_PLAYED.contains(Json.text(last, "outcome")) && why != null && why.equals(Json.text(before, "error"));
    }

    /** Someone said they are ready. */
    public void heard(String player) {
        if (check != null) check.heard(player);
    }

    /** One step of a running job (any job's: the others are left alone). */
    public void step(String jobId, JsonObject step) {
        if (run != null) run.step(jobId, step);
    }

    /** Ends the series and the match it is in. */
    public void stop(String why) {
        if (phase == Phase.OVER) return;
        if (phase == Phase.MATCH) {
            run.cut("stopped");
            write();
        }
        finish("stopped", why);
    }

    /** Ends the series over a fault of ours; the match in it is cut when that still works. */
    void broke(RuntimeException fault) {
        var why = "internal: " + fault;
        try {
            stop(why);
        } catch (RuntimeException again) {
            fault.addSuppressed(again);
        }
        finish("failed", why);
    }

    /** What happened, with only the notes and rows after the first {@code notesAfter} and {@code rowsAfter}. */
    public JsonObject status(int notesAfter, int rowsAfter) {
        var out = new JsonObject();
        out.addProperty("id", spec.id());
        out.addProperty("arena", spec.arena());
        out.addProperty("state", state);
        out.addProperty("error", error);
        out.addProperty("match", number);
        out.addProperty("of", spec.matches());
        out.addProperty("playing", phase == Phase.MATCH);
        out.add("notes", Json.strings(after(notes, notesAfter)));
        out.addProperty("next_note", notes.size());
        var fresh = new JsonArray();
        after(rows, rowsAfter).forEach(fresh::add);
        out.add("rows", fresh);
        out.addProperty("next_row", rows.size());
        out.add("summary", summary);
        return out;
    }

    private static <T> List<T> after(List<T> all, int seen) { return all.subList(Math.clamp(seen, 0, all.size()), all.size()); }

    /** The match being played, for whoever follows its teams; null between matches and without bots in it. */
    public JsonObject hunting() { return run == null || over() ? null : run.hunting(); }
}
