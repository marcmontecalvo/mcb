package com.vulpine.mcb.core.orders;

import static com.vulpine.mcb.core.orders.ArgumentsTest.json;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The game, scripted: jobs do what a test says they do. */
final class FakeWorld implements World {
    final List<String> bots = new ArrayList<>(List.of("MCBot"));
    final List<String> online = new ArrayList<>(List.of("Owner", "Kid", "MCBot"));
    final Map<String, List<Double>> at = new HashMap<>(Map.of("MCBot", List.of(0.5, 64.0, 0.5)));
    final Map<String, JsonObject> jobs = new LinkedHashMap<>();
    final Map<String, String> jobOf = new HashMap<>();
    final List<JsonObject> started = new ArrayList<>();
    final List<String> did = new ArrayList<>();
    final List<String> spoken = new ArrayList<>();
    final List<JsonObject> events = new ArrayList<>();
    final List<String> news = new ArrayList<>();
    final Map<String, List<String>> teams = new LinkedHashMap<>();
    Guarding guarding = new Guarding(null, false, false, 0);
    boolean ready = true;
    JsonArray chests = new JsonArray();
    JsonArray base;
    RuntimeException refusal;
    String level = "live";
    JsonArray places = new JsonArray();
    String dimension = "minecraft:overworld";
    Map<String, Integer> spare = Map.of();
    final Map<String, JsonObject> kept = new HashMap<>();

    /** The job is now so. */
    void job(String id, String status, String state) { jobs.put(id, Json.of("kind", "x", "status", status, "state", json(state))); }

    List<String> told(String type) {
        return events.stream().filter(e -> type.equals(Json.text(e, "type"))).map(e -> Json.text(Json.object(e, "job"), "id")).toList();
    }

    JsonObject last(String type) { return Json.object(events.stream().filter(e -> type.equals(Json.text(e, "type"))).toList().getLast(), "job"); }

    private void here(String bot) { if (!at.containsKey(bot)) throw Refused.away(); }

    @Override public List<String> bots() { return List.copyOf(bots); }
    @Override public List<String> players() { return online; }
    @Override public boolean ready(String bot) { return ready && at.containsKey(bot); }
    @Override public List<Double> position(String bot) { return at.get(bot); }
    @Override public JsonArray chests(String bot, List<Double> near, int blocks) {
        did.add("chests " + near + " " + blocks);
        return chests;
    }
    @Override public JsonArray base(String bot) { return base; }
    @Override public String dimension(String name) { return dimension; }
    @Override public Map<String, Integer> spare(String bot) { here(bot); return spare; }
    @Override public void keep(String bot, JsonObject order) { if (order == null) kept.remove(bot); else kept.put(bot, order.deepCopy()); }
    @Override public JsonObject kept(String bot) { return kept.get(bot); }
    @Override public boolean forget(String bot, String name) { here(bot); did.add("forget " + name); return name.equals("mine"); }
    @Override public JsonObject look(String bot) { return at.containsKey(bot) ? json("{'health':20,'food':18,'inventory':{'minecraft:oak_log':12,'minecraft:torch':3}}") : new JsonObject(); }
    @Override public void start(String bot, JsonObject request) {
        if (refusal != null) throw refusal;
        started.add(request);
        String id = Json.text(request, "job_id");
        job(id, Json.yes(request, "replace") ? "RUNNING" : "QUEUED", "{}");
        if (Json.yes(request, "replace")) jobOf.put(bot, id);
    }
    @Override public JsonObject job(String id) { return jobs.get(id); }
    @Override public String jobOf(String bot) { return jobOf.get(bot); }
    @Override public void join(String bot, String id, String part) {
        if (refusal != null) throw refusal;
        jobOf.put(bot, id);
        did.add("join " + bot + " " + id + " " + part);
    }
    @Override public String bodyId(String bot) { return "body-" + bot; }
    @Override public void halt(String bot) { did.add("halt " + bot); }
    @Override public Guarding guarding(String bot) { return guarding; }
    @Override public void rest(String bot) { did.add("rest " + bot); }
    @Override public JsonObject defense(String bot, JsonObject changes) {
        here(bot);
        did.add("defense " + changes);
        return json("{'floor_health':7,'floor_hearts':3.5,'threat_radius':12.0,'ally_radius':32,'base_radius':64}");
    }
    @Override public JsonArray places(String bot) { here(bot); return places; }
    @Override public JsonObject remember(String bot, String name, JsonArray cell, String dimension) {
        here(bot);
        return Json.of("name", name, "position", cell, "dimension", dimension);
    }
    @Override public JsonObject tactic(String bot, JsonObject next, String by) {
        here(bot);
        if (next != null) did.add("tactic " + next + " by " + by);
        return json("{'mode':'auto'}");
    }
    @Override public JsonObject team(String bot) { return Json.of("team", null); }
    @Override public Map<String, List<String>> teams() { return teams; }
    @Override public void teamNote(String team, String sender, String text) { did.add(team + "/" + sender + ": " + text); }
    @Override public void speak(String bot, String text, String to) { here(bot); spoken.add(bot + (to == null ? "" : ">" + to) + ": " + text); }
    @Override public String logLevel(String bot, String next) {
        here(bot);
        if (next != null) did.add("log " + (level = next));
        return level;
    }
    @Override public void emit(String type, JsonObject data) { events.add(type.equals("order") ? data : Json.of("type", type, "job", data)); }
    @Override public void news(String bot, String type, JsonObject job) { news.add(type + " " + Json.text(job, "id")); }
}
