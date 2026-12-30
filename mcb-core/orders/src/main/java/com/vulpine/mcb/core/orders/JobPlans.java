package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.orders.JobPlan.End;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** The job each intent is, how it is told while it runs and how its end reads. A build's words are {@link BuildPlans}'. */
final class JobPlans {
    /** The fields of a job's state that say how it goes, not what it did. */
    private static final Set<String> TELLING = Set.of("stage", "detail", "reason");

    private JobPlans() {}

    /**
     * @param args checked ({@link Arguments})
     * @param feet the cell the body stands in, or null when nobody knows
     * @throws Refused when there is no such template, or nothing says where to build
     */
    static JobPlan of(String intent, JsonObject args, Actor who, JsonArray feet, Drawings drawings) {
        return switch (intent) {
            case "goto" -> walk(args, who);
            case "follow" -> {
                String player = Json.text(args, "player");
                yield escort("follow", hinted(Json.pick(args, "player", "distance"), player, who), player, player);
            }
            case "guard" -> {
                var target = Json.object(args, "target");
                String player = Json.text(target, "player");
                yield escort("guard", hinted(Json.pick(args, "target", "distance"), player, who), called(target), player);
            }
            case "gather" -> gather(args);
            case "give" -> give(args, who);
            case "store" -> store();
            case "build" -> BuildPlans.of(args, feet, drawings);
            case "help" -> BuildPlans.helping();
            case "device" -> device(args);
            case "portal" -> portal(args);
            case "attack" -> attack(args);
            default -> throw new Refused(intent + " is not a job");
        };
    }

    /** A job the game gave the bot itself: an arena match's fight, or a build it goes on with after a restart. */
    static JobPlan given(String kind) {
        return kind.equals("build") ? BuildPlans.goneOnWith()
                : new JobPlan(kind, new JsonObject(), JobPlans::staged, JobPlans::tallied, JobPlans::tally, null);
    }

    // ---- walks

    private static JobPlan walk(JsonObject args, Actor who) {
        var target = Json.object(args, "target");
        String player = Json.text(target, "player"), label = called(target);
        return new JobPlan("goto", hinted(Json.pick(args, "target", "radius"), player, who),
                state -> {
                    var gap = Json.number(state, "gap");
                    String way = Json.text(state, "detail");
                    if (gap == null && way != null && !way.isEmpty()) return Json.of("stage", "walking", "detail", way); // to a portal
                    return Json.of("stage", "walking", "detail",
                            "to " + label + (gap == null ? "" : ", " + Math.round(gap.doubleValue()) + " blocks to go"));
                },
                end -> {
                    if (end.why() != null) throw fellShort("get to " + label, player, end);
                    return Json.of("arrived", label, "position", end.feet());
                }, null, null);
    }

    private static JobPlan escort(String kind, JsonObject payload, String label, String player) {
        return new JobPlan(kind, payload, state -> Json.pick(state, "stage", "detail"),
                end -> {
                    if (end.why() != null) throw fellShort(kind + " " + label, player, end);
                    return end.state();
                }, null, null);
    }

    /** What to call a walk's target. */
    private static String called(JsonObject target) {
        if (target.has("player")) return Json.text(target, "player");
        if (target.has("place")) return Json.text(target, "place");
        String dimension = target.has("dimension") ? dimension(Json.text(target, "dimension")) : null;
        if (!target.has("pos")) return dimension;
        return where(target.getAsJsonArray("pos")) + (dimension == null ? "" : " in " + dimension);
    }

    private static String dimension(String id) {
        String said = words(id);
        return said.startsWith("the ") ? said : "the " + said;
    }

    static String where(JsonArray cell) {
        return cell.asList().stream().map(axis -> String.valueOf(axis.getAsInt())).collect(Collectors.joining(" "));
    }

    /** A player out of sight is looked for first where they asked from. */
    private static JsonObject hinted(JsonObject payload, String player, Actor who) {
        if (player != null && who.position() != null && player.equalsIgnoreCase(who.name())) payload.add("hint", cellOf(who.position()));
        return payload;
    }

    /** The cell somebody stands in: on a slab's top it is the slab's. */
    static JsonArray cellOf(List<Double> at) {
        var out = new JsonArray();
        out.add((int) Math.floor(at.get(0)));
        out.add((int) Math.floor(at.get(1) + 1e-6));
        out.add((int) Math.floor(at.get(2)));
        return out;
    }

    private static Refused fellShort(String aim, String player, End end) {
        if (end.why().equals("not_seen")) return new Refused("I can't see " + player);
        if (end.why().equals("unknown_place")) return new Refused(Json.text(end.state(), "detail"));
        String here = end.feet() == null ? "an unknown place" : where(end.feet());
        if (end.why().equals("target_left_dimension")) {
            String there = Json.text(end.state(), "target_dimension");
            return new Refused(player + " went to " + (there == null ? "another dimension" : dimension(there)) + "; I am at " + here);
        }
        if (end.why().equals("no_portal")) return new Refused("I could not " + aim + ": I know no nether portal and see none near " + here);
        return new Refused("I could not " + aim + "; I stopped at " + here + " (" + end.why() + ")");
    }

    /** An id as words: {@code minecraft:oak_log} is oak log, {@code #minecraft:logs} is logs. */
    static String words(String id) { return id.replaceFirst("^#", "").replaceFirst("^minecraft:", "").replace('_', ' '); }

    // ---- fights

    private static JobPlan attack(JsonObject args) {
        var target = Json.object(args, "target");
        // The job takes the nearest hostile as a target that names nobody.
        var payload = Json.of("target", target.has("nearest_hostile") ? new JsonObject() : target);
        if (Json.has(args, "weapon")) payload.add("weapon", args.get("weapon"));
        if (Json.yes(args, "boss")) payload.addProperty("boss", true);
        return new JobPlan("attack", payload, JobPlans::staged, JobPlans::tallied, JobPlans::tally, null);
    }

    private static JsonObject staged(JsonObject state) {
        var out = Json.pick(state, "stage", "detail");
        if (Json.has(state, "waves")) {
            out.add("done", state.get("waves_cleared"));
            out.add("total", state.get("waves"));
        }
        return out;
    }

    private static JsonObject tallied(End end) {
        if (end.why() != null) throw new Refused(inItsWords(end));
        return tally(end.state());
    }

    private static String inItsWords(End end) {
        String detail = Json.text(end.state(), "detail");
        return detail == null || detail.isEmpty() ? end.why() : detail;
    }

    /** What a fight came to: kills, shots, damage and the rest. */
    private static JsonObject tally(JsonObject state) {
        var out = new JsonObject();
        state.entrySet().stream().filter(entry -> !TELLING.contains(entry.getKey())).forEach(entry -> out.add(entry.getKey(), entry.getValue()));
        return out;
    }

    // ---- items

    private static JobPlan gather(JsonObject args) {
        String item = Json.text(args, "item");
        int count = args.get("count").getAsInt();
        int[] had = {-1}; // what the body held when the job was first looked at
        return new JobPlan("gather", Json.of("want", Json.of(item, count)),
                state -> {
                    int have = held(state);
                    if (had[0] < 0) had[0] = have;
                    return Json.of("stage", Json.text(state, "phase"), "done", have, "total", count, "detail", tasks(state) + " tasks");
                },
                end -> {
                    int have = held(end.state());
                    String worn = unreplaced(end.state());
                    if (end.why() == null) {
                        var result = Json.of("item", item, "held", have, "gathered", have - Math.max(0, had[0]), "tasks", tasks(end.state()));
                        if (!worn.isEmpty()) result.addProperty("note", worn);
                        return result;
                    }
                    var reasons = new LinkedHashSet<String>();
                    Json.objects(end.state(), "missing").forEach(row -> {
                        if (!Json.has(row, "replaces")) reasons.add(Json.text(row, "reason"));
                    });
                    throw new Refused("I have " + have + "/" + count + " " + words(item) + "; gathering stopped (" + end.why()
                            + (reasons.isEmpty() ? "" : ": " + String.join(", ", reasons)) + ")" + (worn.isEmpty() ? "" : ". " + worn));
                }, null, null);
    }

    private static JobPlan give(JsonObject args, Actor who) {
        String item = Json.text(args, "item"), player = Json.text(args, "player");
        return new JobPlan("give", hinted(Json.has(args, "count") ? Json.pick(args, "player", "item", "count") : Json.pick(args, "player", "item"), player, who),
                state -> Json.pick(state, "stage", "detail"),
                end -> {
                    if ("nothing_to_give".equals(end.why())) throw new Refused("I have no " + words(item) + " to give");
                    if (end.why() != null) throw fellShort("give " + player + " the " + words(item), player, end);
                    return Json.of("player", player, "given", end.state().get("given"));
                }, null, null);
    }

    /** A gather of what it holds already, all of it for the chests: no trip for tools, wood or anything else. What it holds the desk adds. */
    private static JobPlan store() {
        return new JobPlan("gather", Json.of("starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0, "explore_cap", 0, "grab_ores", false),
                state -> Json.of("stage", Json.text(state, "phase"), "detail", "putting things away"),
                end -> {
                    if (end.why() != null) throw new Refused("I could not put everything away (" + end.why() + ")");
                    return new JsonObject();
                }, null, null);
    }

    /** What to say of the worn tools a gather could not make again, whether or not it got what it was after; empty for none. */
    private static String unreplaced(JsonObject state) {
        var lacks = new LinkedHashMap<String, Set<String>>();
        Json.objects(state, "missing").forEach(row -> {
            if (Json.has(row, "replaces")) {
                lacks.computeIfAbsent(words(Json.text(row, "replaces")), tool -> new LinkedHashSet<>()).add(words(Json.text(row, "item")));
            }
        });
        return lacks.entrySet().stream().map(worn -> "My " + worn.getKey() + " is worn out and I found no "
                + String.join(" or ", worn.getValue()) + " for a new one").collect(Collectors.joining(". "));
    }

    private static int held(JsonObject state) {
        return Json.object(state, "have").entrySet().stream().mapToInt(entry -> entry.getValue().getAsInt()).sum();
    }

    private static int tasks(JsonObject state) { return state.get("plan") instanceof JsonArray plan ? plan.size() : 0; }

    private static JobPlan portal(JsonObject args) {
        return new JobPlan("portal", Json.pick(args, "at", "to"), state -> Json.pick(state, "stage", "detail"), end -> {
            if (end.why() != null) throw new Refused("I could not finish the portal: " + inItsWords(end));
            return Json.pick(end.state(), "detail", "portals");
        }, null, null);
    }

    private static JobPlan device(JsonObject args) {
        var payload = Json.pick(args, "device", "do");
        if (Json.has(args, "item")) {
            String item = "minecraft:" + Json.text(args, "item").replaceFirst("^minecraft:", "");
            payload.add("items", Json.of(item, Json.has(args, "count") ? args.get("count") : Arguments.MAX_COUNT));
        }
        if (Json.has(args, "into")) payload.add("into", args.get("into"));
        return new JobPlan("run_device", payload, JobPlans::staged, end -> {
            if (end.why() != null) throw new Refused(inItsWords(end));
            return Json.pick(end.state(), "device", "do", "detail", "origin", "moved", "left");
        }, null, null);
    }
}
