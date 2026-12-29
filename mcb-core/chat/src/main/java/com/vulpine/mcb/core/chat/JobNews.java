package com.vulpine.mcb.core.chat;

import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** What a bot says about a job a player gave it in chat: how it ended, and what a build waits for. */
final class JobNews {
    /** Per running job, the waits already said: each once, let go when the job ends. */
    private final Map<String, Set<String>> waits = new HashMap<>();

    /** The line to say about a job event, or null for nothing. */
    String line(String type, JsonObject job) {
        String id = text(job, "id");
        if (type.equals("job_finished")) waits.remove(id);
        String source = text(object(job, "actor"), "source");
        if (!source.equals("chat") && !source.equals("command")) return null;
        return switch (type) {
            case "job_finished" -> ended(job);
            case "job_progress" -> waiting(id, job);
            default -> null;
        };
    }

    private String waiting(String id, JsonObject job) {
        var progress = object(job, "progress");
        String detail = text(progress, "detail");
        // Another intent's "waiting" is a stage (an arena's next wave), not a wait.
        if (!text(job, "intent").equals("build") || !text(progress, "stage").equals("waiting") || detail.isEmpty()) return null;
        return waits.computeIfAbsent(id, key -> new HashSet<>()).add(detail) ? "Waiting " + detail + "." : null;
    }

    private static String ended(JsonObject job) {
        String intent = text(job, "intent");
        var args = object(job, "args");
        if (text(job, "state").equals("failed")) {
            String error = text(job, "error");
            String what = intent.equals("build") ? "build (" + text(args, "template") + ")" : intent;
            return "Couldn't finish " + what + ": " + (error.isEmpty() ? "something went wrong" : error) + ".";
        }
        if (!text(job, "state").equals("succeeded")) return null; // whoever cancelled it knows
        return switch (intent) {
            case "gather" -> {
                String count = text(args, "count");
                String note = text(object(job, "result"), "note");
                yield "Done: gathered " + (count.isEmpty() ? "" : count + " ") + text(args, "item").replaceFirst("^minecraft:", "") + "."
                    + (note.isEmpty() ? "" : " " + note + ".");
            }
            case "build" -> "Finished building " + text(args, "template") + ".";
            case "goto" -> "I'm there!";
            case "attack" -> "Done with the fight.";
            default -> "Finished " + intent + ".";
        };
    }

    private static String text(JsonObject from, String key) {
        var value = from.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static JsonObject object(JsonObject from, String key) {
        return from.get(key) instanceof JsonObject value ? value : new JsonObject();
    }
}
