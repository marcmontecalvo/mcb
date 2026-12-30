package com.vulpine.mcb.core.chat;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What a bot says about a job a player gave it in chat: how it ended, and of a build which part it takes, how far it is and
 * what it waits for. Of several bots on one build only the one that was told to build says how the build goes.
 */
final class JobNews {
    /** A build this small is over before anybody asks how far it is. */
    private static final int WORTH_COUNTING = 200;
    private static final Map<String, String> STAGES = Map.of("structure", "The ground is ready. I'm putting up the walls.",
        "details", "Walls and roof are up. Doors, lights and furniture are next.", "cleanup", "Everything is in place. I'm taking the scaffolding down.");
    /** The stages in which each bot has a part of its own; what is left after them is not worth telling apart. */
    private static final Set<String> SHARED = Set.of("site", "structure", "details");
    private static final String[] QUARTERS = {"", "A quarter", "Half", "Three quarters"};

    /** Per running job, what was already said: each once, let go when the job ends. */
    private final Map<String, Set<String>> said = new HashMap<>();

    /** The line to say about a job event, or null for nothing. */
    String line(String type, JsonObject job) {
        String id = text(job, "id");
        if (type.equals("job_finished")) said.remove(id);
        String source = text(object(job, "actor"), "source");
        if (!source.equals("chat") && !source.equals("command")) return null;
        return switch (type) {
            case "job_finished" -> ended(job);
            case "job_progress" -> underWay(id, job);
            default -> null;
        };
    }

    /** Another intent's "waiting" is a stage (an arena's next wave), not a wait. */
    private String underWay(String id, JsonObject job) {
        String intent = text(job, "intent");
        if (intent.equals("follow")) return lost(id, job);
        if (!intent.equals("build") && !intent.equals("help")) return null;
        var progress = object(job, "progress");
        String stage = text(progress, "stage"), part = text(progress, "part"), detail = text(progress, "detail");
        var lines = new ArrayList<String>();
        if (intent.equals("build")) {
            if (stage.equals("waiting") && !detail.isEmpty() && first(id, "wait " + detail)) lines.add("Waiting " + detail + ".");
            // a build that goes back to its walls, a hole having been made in them, does not start over
            if (STAGES.containsKey(stage) && first(id, "stage " + stage)) lines.add(STAGES.get(stage));
            int quarter = quarter(progress);
            if (quarter > 0 && first(id, "quarter " + quarter)) {
                for (int before = 1; before < quarter; before++) first(id, "quarter " + before);
                lines.add(QUARTERS[quarter] + " done: " + text(progress, "done") + " of " + text(progress, "total") + " blocks.");
            }
        }
        if (!part.isEmpty() && SHARED.contains(stage)) {
            String asked = asked(text(object(job, "args"), "part"));
            if (asked == null) {
                // the ground is shared out anew every so often: once a stage is enough to know who is where
                if (first(id, "part " + stage)) lines.add("I'll take " + part + ".");
            } else if (part.equals(asked)) {
                if (first(id, "asked " + asked)) lines.add("I'll take " + asked + ".");
            } else if (!said.getOrDefault(id, Set.of()).contains("asked " + asked) && first(id, "before " + asked)) {
                lines.add("I'll take " + asked + " when it can be built. Until then I help with " + part + ".");
            }
        }
        return lines.isEmpty() ? null : String.join(" ", lines);
    }

    /** Whom it follows got away: said once, until it has them in sight again. */
    private String lost(String id, JsonObject job) {
        var progress = object(job, "progress");
        if (!text(progress, "stage").equals("lost sight")) {
            said.getOrDefault(id, new HashSet<>()).remove("lost");
            return null;
        }
        if (text(progress, "detail").endsWith("(offline)") || !first(id, "lost")) return null; // nobody there to hear it
        return "I lost sight of " + text(object(job, "args"), "player") + ". I'll wait here; say \"follow me\" and I'll find you.";
    }

    /** What was handed over: "10 oak planks". */
    private static String given(JsonObject job) {
        var out = new ArrayList<String>();
        object(object(job, "result"), "given").entrySet().forEach(row -> out.add(row.getValue().getAsInt() + " "
                + row.getKey().replaceFirst("^minecraft:", "").replace('_', ' ')));
        return String.join(" and ", out);
    }

    /** The part a player named, as the build calls it; null for none. */
    private static String asked(String part) {
        return switch (part) {
            case "north", "south", "east", "west" -> "the " + part + " side";
            case "roof" -> "the roof";
            case "upstairs", "downstairs" -> part;
            default -> null;
        };
    }

    /** The quarters of the build that stand, 0 to 3; 0 for a small one. */
    private static int quarter(JsonObject progress) {
        double done = number(progress, "done"), total = number(progress, "total");
        return total < WORTH_COUNTING ? 0 : Math.min(3, (int) (4 * done / total));
    }

    private boolean first(String id, String line) { return said.computeIfAbsent(id, key -> new HashSet<>()).add(line); }

    private static String ended(JsonObject job) {
        String intent = text(job, "intent");
        var args = object(job, "args");
        // the bot that was told to build says how the build ended, or once it has left one of the others
        boolean help = intent.equals("help"), lead = job.get("lead") != null && job.get("lead").getAsBoolean();
        if (help && !lead && !text(job, "error").startsWith("I am off")) return null;
        if (text(job, "state").equals("failed")) {
            String error = text(job, "error");
            if (help) return error + ".";
            String what = intent.equals("build") ? "build (" + text(args, "template") + ")" : intent;
            return "Couldn't finish " + what + ": " + (error.isEmpty() ? "something went wrong" : error) + ".";
        }
        if (!text(job, "state").equals("succeeded")) return null; // whoever cancelled it knows
        return switch (intent) {
            case "gather" -> {
                if (text(args, "bring").equals("true")) yield null; // handing it over says it
                String count = text(args, "count");
                String note = text(object(job, "result"), "note");
                yield "Done: gathered " + (count.isEmpty() ? "" : count + " ") + text(args, "item").replaceFirst("^minecraft:", "")
                    + (text(args, "store").equals("true") ? " and put it in the chests at the base." : ".")
                    + (note.isEmpty() ? "" : " " + note + ".");
            }
            case "build" -> "Finished building " + text(args, "template") + ".";
            case "help" -> "The build is finished.";
            case "give" -> "Here you go: " + given(job) + ".";
            case "store" -> "I put my things in the chests at the base.";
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

    private static double number(JsonObject from, String key) {
        var value = from.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsDouble() : 0;
    }
}
