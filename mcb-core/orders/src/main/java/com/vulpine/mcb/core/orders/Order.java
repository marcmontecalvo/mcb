package com.vulpine.mcb.core.orders;

import com.google.gson.JsonObject;

/** The record of one job a bot was given: who asked for what, how far it is and what came of it. Its id is the job's. */
final class Order {
    /** Working out what to tell of a job at most this often, unless its stage changes. */
    static final double TELL_EVERY_S = 1.0;

    final String id;
    final String bot;
    final String intent;
    final JsonObject args;
    final Actor who;
    final String key;
    final JobPlan plan;
    final double created;
    private String state = "queued";
    private Double started;
    private Double finished;
    private final JsonObject progress = Json.of("stage", null, "done", null, "total", null, "detail", null);
    private JsonObject result;
    private String error;
    /** The job has it; before that it waits for the body. */
    boolean sent;
    /** What was last told of the job itself; null: the guard has spoken since. */
    JsonObject told;
    private double updated;
    private double announced = Double.NEGATIVE_INFINITY;
    /** The log level the bot goes back to when a job that asked for its own is over. */
    String levelBefore;

    Order(String id, String bot, String intent, JsonObject args, Actor who, String key, JobPlan plan, double now) {
        this.id = id;
        this.bot = bot;
        this.intent = intent;
        this.args = args;
        this.who = who;
        this.key = key;
        this.plan = plan;
        this.created = now;
        this.updated = now;
    }

    boolean open() { return finished == null; }

    boolean queued() { return state.equals("queued"); }

    boolean running() { return state.equals("running"); }

    boolean now() { return !"next".equals(Json.text(args, "when")); }

    String stage() { return Json.text(progress, "stage"); }

    JsonObject progress() { return progress; }

    /** When it last got further. */
    double updated() { return updated; }

    void begin(double now) {
        state = "running";
        started = now;
        updated = now;
    }

    void end(String how, JsonObject result, String error, double now) {
        state = how;
        finished = now;
        this.result = result;
        this.error = error;
    }

    /** Takes in what it is doing; what is null stays as it was. True when it is time to tell of it. */
    boolean advance(JsonObject next, double now) {
        String stage = Json.text(next, "stage");
        boolean turned = stage != null && !stage.equals(stage());
        next.entrySet().stream().filter(row -> !row.getValue().isJsonNull() && progress.has(row.getKey()))
                .forEach(row -> progress.add(row.getKey(), row.getValue()));
        updated = now;
        if (!turned && now - announced < TELL_EVERY_S) return false;
        announced = now;
        return true;
    }

    /** For the host and a model: times are seconds since 1970, or null. */
    JsonObject toJson() {
        return Json.of("id", id, "intent", intent, "args", args.deepCopy(), "actor", who.toJson(), "key", key, "state", state,
                "created_at", created, "started_at", started, "finished_at", finished, "progress", progress.deepCopy(),
                "result", result == null ? null : result.deepCopy(), "error", error);
    }

    JsonObject brief() { return Json.of("id", id, "intent", intent, "args", args.deepCopy()); }
}
