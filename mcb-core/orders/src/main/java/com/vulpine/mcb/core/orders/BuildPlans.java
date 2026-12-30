package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.orders.JobPlan.End;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A build as a job: what is built and where, what it waits for and how it ended. The job gathers what it is short of itself
 * and ends {@code blocked} only when that brings nothing.
 */
final class BuildPlans {
    /** From the feet to the corner of a build whose place nobody named. */
    private static final int[] BESIDE = {3, 0, 2};
    /** Cells named in one line; the rest is counted. */
    private static final int CELLS = 3;
    /** Kinds of machine named in the answer. */
    private static final int MACHINES = 12;

    private BuildPlans() {}

    static JobPlan of(JsonObject args, JsonArray feet, Drawings drawings) {
        String name = Json.text(args, "template");
        var payload = new JsonObject();
        Map<String, Integer> special = Map.of();
        if (drawings.devices().contains(name)) {
            payload.addProperty("device", name);
        } else {
            var template = template(name, drawings);
            payload.add("template", template);
            special = SpecialItems.needed(template);
        }
        payload.addProperty("try", true);
        var origin = Json.has(args, "origin") ? args.getAsJsonArray("origin") : beside(feet);
        payload.add("origin", origin);
        payload.add("rotation", args.get("rotation"));
        payload.addProperty(JobPlan.LASTS, true);
        String notice = special.isEmpty() ? null : "The " + name + " needs items I can't make: " + SpecialItems.listed(special)
                + ". Put them in a chest here or add them later; I build the rest";
        return new JobPlan("build", payload, BuildPlans::telling, end -> ended(name, origin, end), null, notice);
    }

    /** Work on a build another bot was told to do. How that ended is the other one's to tell. */
    static JobPlan helping() {
        return new JobPlan("build", new JsonObject(), BuildPlans::telling, end -> {
            if (end.why() != null) throw new Refused(fellShort(null, end));
            return Json.of("placed", Json.has(end.state(), "done") ? end.state().get("done") : Json.tree(0));
        }, null, null);
    }

    /** One gone on with after a restart: which template it is, and where, is not known here. */
    static JobPlan goneOnWith() {
        return new JobPlan("build", Json.of(JobPlan.LASTS, true), BuildPlans::telling, end -> ended(null, null, end), null, null);
    }

    private static JsonObject template(String name, Drawings drawings) {
        String stem = name.endsWith(".build.json") ? name.substring(0, name.length() - ".build.json".length()) : name;
        var found = drawings.template(stem);
        if (found != null) return found;
        var known = drawings.templates();
        throw new Refused("No build template called '" + stem + "'; known: " + (known.isEmpty() ? "none" : String.join(", ", known))
                + "; redstone devices: " + drawings.devices().stream().sorted().collect(Collectors.joining(", ")));
    }

    private static JsonArray beside(JsonArray feet) {
        if (feet == null) throw new Refused("I don't know where I am, so no origin for the build");
        var out = new JsonArray();
        for (int axis = 0; axis < 3; axis++) out.add(feet.get(axis).getAsInt() + BESIDE[axis]);
        return out;
    }

    /** While nobody works and it waits for other jobs' cells its stage is {@code waiting}, which is no stall. */
    private static JsonObject telling(JsonObject state) {
        String waits = Json.yes(state, "held") ? waits(state) : "";
        var out = Json.of("stage", waits.isEmpty() ? Json.text(state, "phase") : "waiting");
        out.add("done", state.get("done"));
        out.add("total", state.get("total"));
        out.addProperty("detail", waits);
        return out;
    }

    /** The part of the build this body has, in words, or null while it has no part of its own. */
    static String part(JsonObject state, String body) { return body == null ? null : Json.text(Json.object(state, "parts"), body); }

    /** What it waits for: each job once, with the cells it holds in the way. */
    private static String waits(JsonObject state) {
        var on = new LinkedHashMap<String, TreeSet<String>>();
        for (var wait : Json.objects(state, "waits")) {
            var cells = on.computeIfAbsent(Json.text(wait, "on"), job -> new TreeSet<>(Comparator.comparing(BuildPlans::cell, Arrays::compare)));
            wait.getAsJsonArray("cells").forEach(cell -> cells.add(cell.getAsString()));
        }
        return on.isEmpty() ? "" : "on " + on.entrySet().stream().map(job -> "job " + job.getKey() + " for "
                + some(List.copyOf(job.getValue()), Function.identity(), " ")).collect(Collectors.joining("; "));
    }

    /** Its numbers: cells are named in their order, not in that of their digits. */
    private static int[] cell(String text) { return Arrays.stream(text.split(",")).mapToInt(Integer::parseInt).toArray(); }

    private static <T> String some(List<T> all, Function<T, String> said, String between) {
        return all.stream().limit(CELLS).map(said).collect(Collectors.joining(between))
                + (all.size() > CELLS ? " and " + (all.size() - CELLS) + " more" : "");
    }

    private static JsonObject ended(String name, JsonArray origin, End end) {
        var state = end.state();
        if (end.why() != null) throw new Refused(fellShort(name, end));
        var out = name == null ? new JsonObject() : Json.of("template", name, "origin", origin);
        out.add("placed", Json.has(state, "done") ? state.get("done") : Json.tree(0));
        if (state.has("works")) { // a device, which the bot tried
            out.add("works", state.get("works"));
            out.add("untried", Json.has(state, "untried") ? state.get("untried") : new JsonArray());
        }
        var seen = Json.object(state, "circuits"); // the redstone beside its drawing
        if (count(seen, "machines") > 0) {
            out.add("redstone", Json.pick(seen, "machines", "as_drawn", "run", "differ", "unseen"));
            if (count(seen, "differ") > 0) {
                var at = new JsonArray();
                Json.objects(seen, "differing").forEach(machine -> at.add(machine.get("at")));
                out.add("redstone_differs_at", at);
            }
        }
        var purposes = Json.objects(state, "purposes");
        if (!purposes.isEmpty()) out.add("machines", Json.tree(machines(purposes)));
        var left = SpecialItems.missing(state);
        if (!left.isEmpty()) out.add("special_left", state.get("special_left"));
        // the animals nobody could bring are the owner's to bring as well
        Json.objects(state, "animals_left").forEach(row -> left.merge(Json.text(row, "type"), 1, Integer::sum));
        if (!Json.objects(state, "animals_left").isEmpty()) out.add("animals_left", state.get("animals_left"));
        if (!left.isEmpty()) out.addProperty("left_for_you", SpecialItems.listed(left));
        return out;
    }

    private static int count(JsonObject from, String key) {
        var n = Json.number(from, key);
        return n == null ? 0 : n.intValue();
    }

    /** What the machines are for, alike ones together, the rarest first. */
    private static List<String> machines(List<JsonObject> purposes) {
        var told = new LinkedHashMap<String, Integer>();
        purposes.forEach(row -> told.merge(Json.text(row, "is") + ": " + Json.text(row, "what"), 1, Integer::sum));
        return told.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(MACHINES)
                .map(row -> row.getValue() == 1 ? row.getKey() : row.getValue() + " x " + row.getKey()).toList();
    }

    private static String fellShort(String name, End end) {
        var blocked = Json.objects(end.state(), "site_blocked");
        if (!blocked.isEmpty() && blocked.stream().allMatch(row -> "protected".equals(Json.text(row, "reason")))) {
            return "I did not build the " + (name == null ? "house" : name) + ": its area overlaps something I must not touch ("
                    + some(blocked, row -> JobPlans.words(Json.text(row, "block")) + " at " + Json.text(row, "cell").replace(',', ' '), ", ") + ")";
        }
        var lacks = new TreeMap<String, String>();
        Json.object(end.state(), "shortfall").entrySet().forEach(row -> lacks.put(row.getKey(), row.getValue().getAsInt() + " " + JobPlans.words(row.getKey())));
        String why = Json.text(end.state(), "stall_reason");
        return "The " + (name == null ? "" : name + " ") + "build stopped: " + end.why()
                + (!lacks.isEmpty() ? " (short of " + String.join(", ", lacks.values()) + ")" : why == null || why.isEmpty() ? "" : " (" + why + ")");
    }
}
