package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** The server as a series needs it: the players, the arena's match and the bots' jobs. Every call is on the server thread. */
public interface Field {
    record Person(String name, boolean alive, boolean fake) {}

    /** {@code busy}: it has a job running. */
    record Bot(boolean ready, boolean busy, double health) {}

    record Job(String state, String error, JsonObject result) {
        public static final String RUNNING = "running";
        public static final String SUCCEEDED = "succeeded";
        public static final String FAILED = "failed";
        public static final String CANCELLED = "cancelled";

        /**
         * A job's published snapshot as its outcome: null while it waits for its turn. Why it ended is the first of its
         * state's reason, stop and error; a job whose bot left it ({@code no_bodies}) lost it to a death.
         */
        public static Job of(JsonObject snapshot) {
            var status = Objects.requireNonNullElse(Json.text(snapshot, "status"), "");
            if (status.equals("QUEUED")) return null;
            var state = Json.object(snapshot, "state");
            var result = state.deepCopy();
            for (var told : List.of("stage", "detail", "reason")) result.remove(told);
            return switch (status) {
                case "RUNNING" -> new Job(RUNNING, null, result);
                case "DONE" -> new Job(SUCCEEDED, null, result);
                case "CANCELLED" -> new Job(CANCELLED, "stopped", result);
                default -> new Job(FAILED, why(status, state), result);
            };
        }

        private static String why(String status, JsonObject state) {
            var why = Stream.of("reason", "stop", "error").map(key -> Json.text(state, key))
                    .filter(t -> t != null && !t.isEmpty()).findFirst().orElse(status.toLowerCase(Locale.ROOT));
            if (why.equals("no_bodies")) return "died";
            var detail = Json.text(state, "detail");
            return detail == null || detail.isEmpty() ? why : detail;
        }

        boolean over() { return !RUNNING.equals(state); }
    }

    /** Who fights whom in one match, for the bots' team book. */
    record Side(String matchId, String arena, String mode, Map<String, List<String>> teams, List<String> solo, Map<String, String> roles) {}

    /** The server said no; the message is the reason and its detail. */
    final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient List<String> issues;

        public Refused(String message) { this(message, List.of()); }

        public Refused(String message, List<String> issues) {
            super(message);
            this.issues = List.copyOf(issues);
        }

        public List<String> issues() { return issues; }
    }

    /** Null when nobody of that name is on the server. */
    Person person(String name);

    /** Null when no bot of that name is on the server. */
    Bot body(String name);

    void say(String player, String text);

    /** Whether the player holds at least one of every item of the kit. */
    boolean carries(String name, JsonArray kit);

    /** Heals the player and, with a kit, swaps what they carry for it. */
    void dress(String name, JsonArray kit, boolean wear);

    void operator(String player, boolean on);

    /** Starts a match (an {@code arena_start} request) and returns its answer. */
    JsonObject start(JsonObject request);

    /** The arena's match as its status tells it; null without one. */
    JsonObject match(String arena);

    void stop(String arena);

    /** Sends a bot to fight in the arena and returns the job's id. */
    String attack(String bot, String arena);

    /** Null for a job that is not known (not published yet, or no longer kept). */
    Job job(String id);

    /** Ends whatever the bot is doing. */
    void halt(String bot);

    void team(Side side);

    void disband(String matchId);
}
