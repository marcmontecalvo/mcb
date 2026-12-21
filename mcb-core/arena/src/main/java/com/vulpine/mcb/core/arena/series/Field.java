package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;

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
