package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * One order as the job it is.
 *
 * @param kind    the kind of job
 * @param payload what the job reads
 * @param telling a job's state as progress: {@code stage, detail, done, total}, as far as its kind knows them
 * @param ending  what the job gave when it reached its aim, or a {@link Refused} saying why it did not
 * @param spent   what a job had done that ended short of its aim; null when its kind does not say
 * @param notice  what the bot says when it starts, or null
 */
record JobPlan(String kind, JsonObject payload, UnaryOperator<JsonObject> telling, Function<End, JsonObject> ending,
        UnaryOperator<JsonObject> spent, String notice) {
    /** A request whose job goes on after a restart of the server. */
    static final String LASTS = "survives_restart";

    /**
     * How a job ended.
     *
     * @param why  why it fell short, or null when it reached its aim
     * @param feet the cell the body stands in, or null
     */
    record End(JsonObject state, String why, JsonArray feet) {}

    boolean lasts() { return Json.yes(payload, LASTS); }
}
