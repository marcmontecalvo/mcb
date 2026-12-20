package com.vulpine.mcb.core.arena.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Reads and writes plans as JSON. Reading checks shape and hard caps only; whether the geometry is usable is
 * {@link PlanValidator}'s call. Writing is canonical: one fill per line, so committed files diff readably.
 */
public final class PlanJson {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private PlanJson() {}

    public static Plan parse(String text) {
        JsonElement root;
        try {
            root = JsonParser.parseString(text);
        } catch (JsonParseException e) {
            throw new PlanFormatException("the plan is not valid JSON");
        }
        if (!root.isJsonObject()) throw new PlanFormatException("the plan must be a JSON object");
        return parse(root.getAsJsonObject());
    }

    public static Plan parse(JsonObject data) {
        int schema = data.has("schema") ? whole(data.get("schema"), "schema") : PlanLimits.SCHEMA;
        if (!data.has("name") || !isText(data.get("name"))) throw new PlanFormatException("name must be text");
        String name = data.get("name").getAsString();
        Cell size = triple(data.get("size"), "size", "size must be [x,y,z]");
        JsonElement fillsElement = data.get("fills");
        if (fillsElement == null || !fillsElement.isJsonArray()) throw new PlanFormatException("fills must be an array");
        JsonArray fillsArray = fillsElement.getAsJsonArray();
        if (fillsArray.size() > PlanLimits.MAX_FILLS) throw new PlanFormatException("at most " + PlanLimits.MAX_FILLS + " fills");
        List<Plan.Fill> fills = new ArrayList<>();
        for (int i = 0; i < fillsArray.size(); i++) fills.add(fill(fillsArray.get(i), i));

        Map<String, Plan.Team> teams = new LinkedHashMap<>();
        List<Cell> mobSpawns = List.of();
        Cell spectator = null;
        if (data.has("markers")) {
            if (!data.get("markers").isJsonObject()) throw new PlanFormatException("markers must be an object");
            JsonObject markers = data.getAsJsonObject("markers");
            if (markers.has("teams")) teams = teams(markers.get("teams"));
            if (markers.has("mob_spawns")) mobSpawns = cells(markers.get("mob_spawns"), "markers.mob_spawns", PlanLimits.MAX_SPAWNS);
            if (markers.has("spectator")) {
                spectator = triple(markers.get("spectator"), "markers.spectator", "markers.spectator must be [x,y,z]");
            }
        }
        Plan.Capacity capacity = capacity(data.get("capacity"), teams);
        String description = null;
        if (data.has("description")) {
            if (!isText(data.get("description"))) throw new PlanFormatException("description must be text");
            description = data.get("description").getAsString();
        }
        Plan plan = new Plan(schema, name, size, List.copyOf(fills), teams, mobSpawns, spectator, capacity, description);
        if (plan.totalCells() > PlanLimits.MAX_CELLS) {
            throw new PlanFormatException("more than " + PlanLimits.MAX_CELLS + " cells to place");
        }
        return plan;
    }

    private static boolean isText(JsonElement e) {
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString();
    }

    private static int whole(JsonElement e, String label) {
        if (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
            double d = e.getAsDouble();
            if (d == Math.rint(d) && Math.abs(d) <= Integer.MAX_VALUE) return (int) d;
        }
        throw new PlanFormatException(label + " must be a whole number");
    }

    private static boolean isTriple(JsonElement e) {
        return e != null && e.isJsonArray() && e.getAsJsonArray().size() == 3;
    }

    private static Cell triple(JsonElement e, String label, String shape) {
        if (!isTriple(e)) throw new PlanFormatException(shape);
        JsonArray a = e.getAsJsonArray();
        return new Cell(whole(a.get(0), label), whole(a.get(1), label), whole(a.get(2), label));
    }

    private static Plan.Fill fill(JsonElement e, int index) {
        String at = "fills[" + index + "]";
        if (!e.isJsonObject()) throw new PlanFormatException(at + " must be an object");
        JsonObject o = e.getAsJsonObject();
        Cell from = triple(o.get("from"), at + ".from", at + ".from must be [x,y,z]");
        Cell to = triple(o.get("to"), at + ".to", at + ".to must be [x,y,z]");
        if (!isText(o.get("block"))) throw new PlanFormatException("block must be text");
        return new Plan.Fill(from, to, o.get("block").getAsString());
    }

    private static List<Cell> cells(JsonElement e, String label, int max) {
        String shape = label + " must be a list of at most " + max + " [x,y,z]";
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().size() > max) throw new PlanFormatException(shape);
        List<Cell> out = new ArrayList<>();
        for (JsonElement item : e.getAsJsonArray()) out.add(triple(item, label, shape));
        return List.copyOf(out);
    }

    private static Map<String, Plan.Team> teams(JsonElement e) {
        if (!e.isJsonObject()) throw new PlanFormatException("markers.teams must be an object");
        JsonObject o = e.getAsJsonObject();
        if (o.size() > PlanLimits.MAX_TEAMS) throw new PlanFormatException("at most " + PlanLimits.MAX_TEAMS + " teams");
        Map<String, Plan.Team> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : o.entrySet()) {
            String at = "markers.teams." + entry.getKey();
            if (!entry.getValue().isJsonObject()) throw new PlanFormatException(at + " must be an object");
            JsonObject team = entry.getValue().getAsJsonObject();
            List<Cell> pads = cells(team.get("pads"), at + ".pads", PlanLimits.MAX_PADS);
            Cell teamEntry = team.has("entry") ? triple(team.get("entry"), at + ".entry", at + ".entry must be [x,y,z]") : null;
            out.put(entry.getKey(), new Plan.Team(pads, teamEntry));
        }
        return out;
    }

    private static Plan.Capacity capacity(JsonElement e, Map<String, Plan.Team> teams) {
        int perTeam = 0;
        for (Plan.Team t : teams.values()) perTeam = Math.max(perTeam, t.pads().size());
        int count = teams.size(), mobs = 64;
        if (e != null) {
            if (!e.isJsonObject()) throw new PlanFormatException("capacity must be an object");
            JsonObject o = e.getAsJsonObject();
            count = ranged(o, "teams", count, PlanLimits.MAX_TEAMS);
            perTeam = ranged(o, "per_team", perTeam, PlanLimits.MAX_PADS);
            mobs = ranged(o, "mobs", mobs, PlanLimits.MAX_MOBS);
        }
        return new Plan.Capacity(count, perTeam, mobs);
    }

    private static int ranged(JsonObject o, String key, int fallback, int max) {
        if (!o.has(key)) return fallback;
        String label = "capacity." + key;
        int value = whole(o.get(key), label);
        if (value < 0 || value > max) throw new PlanFormatException(label + " must be 0.." + max);
        return value;
    }

    // ---- writing ----

    private static JsonArray array(Cell c) {
        JsonArray a = new JsonArray();
        a.add(c.x());
        a.add(c.y());
        a.add(c.z());
        return a;
    }

    private static JsonArray arrays(List<Cell> cells) {
        JsonArray a = new JsonArray();
        for (Cell c : cells) a.add(array(c));
        return a;
    }

    private static JsonObject fillObject(Plan.Fill f) {
        JsonObject o = new JsonObject();
        o.add("from", array(f.from()));
        o.add("to", array(f.to()));
        o.addProperty("block", f.block());
        return o;
    }

    private static JsonObject teamObject(Plan.Team t) {
        JsonObject o = new JsonObject();
        o.add("pads", arrays(t.pads()));
        if (t.entry() != null) o.add("entry", array(t.entry()));
        return o;
    }

    private static JsonObject capacityObject(Plan.Capacity c) {
        JsonObject o = new JsonObject();
        o.addProperty("teams", c.teams());
        o.addProperty("per_team", c.perTeam());
        o.addProperty("mobs", c.mobs());
        return o;
    }

    /** The plan as a JSON tree (the same data as {@link #toJson}). */
    public static JsonObject toObject(Plan plan) {
        JsonObject o = new JsonObject();
        o.addProperty("schema", plan.schema());
        o.addProperty("name", plan.name());
        if (plan.description() != null) o.addProperty("description", plan.description());
        o.add("size", array(plan.size()));
        JsonArray fills = new JsonArray();
        for (Plan.Fill f : plan.fills()) fills.add(fillObject(f));
        o.add("fills", fills);
        o.add("markers", markersObject(plan));
        o.add("capacity", capacityObject(plan.capacity()));
        return o;
    }

    private static JsonObject markersObject(Plan plan) {
        JsonObject markers = new JsonObject();
        JsonObject teams = new JsonObject();
        for (Map.Entry<String, Plan.Team> e : plan.teams().entrySet()) teams.add(e.getKey(), teamObject(e.getValue()));
        markers.add("teams", teams);
        markers.add("mob_spawns", arrays(plan.mobSpawns()));
        if (plan.spectator() != null) markers.add("spectator", array(plan.spectator()));
        return markers;
    }

    /** Python's {@code json.dumps(value, separators=(", ", ": "))}. */
    private static String compact(JsonElement e) {
        if (e.isJsonArray()) {
            return e.getAsJsonArray().asList().stream().map(PlanJson::compact).collect(Collectors.joining(", ", "[", "]"));
        }
        if (e.isJsonObject()) {
            return e.getAsJsonObject().entrySet().stream()
                    .map(en -> GSON.toJson(en.getKey()) + ": " + compact(en.getValue()))
                    .collect(Collectors.joining(", ", "{", "}"));
        }
        return GSON.toJson(e);
    }

    /** Canonical text: one fill per line, one team per line; byte-identical to what the Python generator wrote. */
    public static String toJson(Plan plan) {
        StringBuilder out = new StringBuilder("{\n");
        out.append("  \"schema\": ").append(plan.schema()).append(",\n");
        out.append("  \"name\": ").append(GSON.toJson(plan.name())).append(",\n");
        if (plan.description() != null) out.append("  \"description\": ").append(GSON.toJson(plan.description())).append(",\n");
        out.append("  \"size\": ").append(compact(array(plan.size()))).append(",\n");
        out.append("  \"fills\": [\n");
        out.append(plan.fills().stream().map(f -> "    " + compact(fillObject(f))).collect(Collectors.joining(",\n")));
        out.append("\n  ],\n");
        out.append("  \"markers\": {\n    \"teams\": {\n");
        out.append(plan.teams().entrySet().stream()
                .map(e -> "      " + GSON.toJson(e.getKey()) + ": " + compact(teamObject(e.getValue())))
                .collect(Collectors.joining(",\n")));
        out.append("\n    },\n");
        out.append("    \"mob_spawns\": ").append(compact(arrays(plan.mobSpawns())));
        if (plan.spectator() != null) {
            out.append(",\n    \"spectator\": ").append(compact(array(plan.spectator())));
        }
        out.append("\n  },\n");
        out.append("  \"capacity\": ").append(compact(capacityObject(plan.capacity()))).append("\n}\n");
        return out.toString();
    }
}
