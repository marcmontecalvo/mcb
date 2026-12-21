package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A server that does what the test says: people, bots, one match, and the bots' jobs. */
final class FakeField implements Field {
    final Map<String, Person> people = new HashMap<>();
    final Map<String, Bot> bots = new HashMap<>();
    final Map<String, Job> jobs = new LinkedHashMap<>();
    final List<String> said = new ArrayList<>();
    final List<String> calls = new ArrayList<>();
    final List<JsonObject> starts = new ArrayList<>();
    JsonObject match;
    JsonObject answer = new JsonObject();
    Refused refuseStart;
    Refused refuseDress;
    Refused refuseOp;
    boolean refuseTeam;
    /** Thrown by every look at a body or a match. */
    RuntimeException fault;
    boolean carried = true;
    final Map<String, Refused> refuseAttack = new HashMap<>();
    /** What the arena's match is after a stop. */
    boolean stopEnds = true;
    /** Whether a start moves the bots into the arena, which leaves their bodies to settle. */
    boolean startMoves;

    static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    void join(String name) { people.put(key(name), new Person(name, true, false)); }

    void dead(String name) { people.put(key(name), new Person(name, false, false)); }

    void bot(String name) {
        people.put(key(name), new Person(name, true, true));
        bots.put(key(name), new Bot(true, false, 20));
    }

    void botIs(String name, boolean ready, boolean busy, double health) { bots.put(key(name), new Bot(ready, busy, health)); }

    @Override public Person person(String name) { return people.get(key(name)); }

    @Override public Bot body(String name) {
        if (fault != null) throw fault;
        return bots.get(key(name));
    }

    @Override public void say(String player, String text) { said.add(player + " < " + text); }

    @Override public boolean carries(String name, JsonArray kit) { return carried; }

    @Override public void dress(String name, JsonArray kit, boolean wear) {
        calls.add("dress " + name + (kit == null ? "" : " kit" + kit.size()) + (wear ? " wear" : ""));
        if (refuseDress != null) throw refuseDress;
    }

    @Override public void operator(String player, boolean on) {
        calls.add("op " + player + " " + on);
        if (refuseOp != null) throw refuseOp;
    }

    @Override public JsonObject start(JsonObject request) {
        calls.add("start");
        starts.add(request);
        if (refuseStart != null) throw refuseStart;
        if (startMoves) bots.replaceAll((name, bot) -> new Bot(false, bot.busy(), bot.health()));
        return answer;
    }

    @Override public JsonObject match(String arena) {
        if (fault != null) throw fault;
        return match;
    }

    @Override public void stop(String arena) {
        calls.add("stop " + arena);
        if (stopEnds && match != null) match.addProperty("state", "stopped");
    }

    @Override public String attack(String bot, String arena) {
        calls.add("attack " + bot);
        var refused = refuseAttack.get(bot);
        if (refused != null) throw refused;
        var id = "job-" + bot + "-" + jobs.size();
        jobs.put(id, new Job(Job.RUNNING, null, new JsonObject()));
        return id;
    }

    @Override public Job job(String id) { return jobs.get(id); }

    @Override public void halt(String bot) { calls.add("halt " + bot); }

    @Override public void team(Side side) {
        calls.add("team " + side.matchId() + " " + side.teams());
        if (refuseTeam) throw new Refused("bad_request: teams");
    }

    @Override public void disband(String matchId) { calls.add("disband " + matchId); }

    /** The latest job of this bot. */
    String jobOf(String bot) {
        String last = null;
        for (var id : jobs.keySet()) if (id.startsWith("job-" + bot + "-")) last = id;
        return last;
    }

    void over(String bot, String state, String error, String result) {
        jobs.put(jobOf(bot), new Job(state, error, SeriesSpecTest.json(result)));
    }
}
