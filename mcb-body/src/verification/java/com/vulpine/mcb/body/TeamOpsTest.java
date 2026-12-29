package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.combat.TeamBook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** team_set, team_clear, team_note: the team book over the bridge; and the order for the fight a bot holds. */
public final class TeamOpsTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private record Sent(String type, Map<String, Object> data) {}

    private static final AtomicLong CLOCK = new AtomicLong(1_000_000);

    private static Sent run(TeamBook book, long tick, String request, long sequence) {
        var sent = new ArrayList<Sent>();
        JsonObject json = JsonParser.parseString(request).getAsJsonObject();
        TeamOps.run(json.get("op").getAsString(), json, sequence, book, tick,
                (type, data) -> sent.add(new Sent(type, data)));
        check(sent.size() == 1, "one reply");
        var reply = sent.getFirst();
        check(reply.data().get("request_sequence").equals(sequence), "sequence echoed");
        return reply;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) { return (Map<String, Object>) o; }

    private static void failed(Sent s, String reason, String label) {
        check(s.type().endsWith("_failed") && s.data().get("reason").equals(reason), label + ": " + s);
    }

    private static final String TEAMS = "{\"op\":\"team_set\",\"teams\":{\"red\":[\"Alex\",\"Bea\"],\"blue\":[\"Cy\"]},"
        + "\"arena\":\"pit\",\"mode\":\"tdm\",\"match_id\":\"m1\",\"solo\":[\"blue\"],\"roles\":{\"alex\":\"medic\"}}";

    public static void main(String[] args) {
        var book = new TeamBook(CLOCK::get);

        // team_set stores every team and replies with the snapshot
        var set = run(book, 0, TEAMS, 1);
        check(set.type().equals("team_set_done"), set.type());
        var snapshot = map(set.data().get("snapshot"));
        check(snapshot.get("arena").equals("pit") && snapshot.get("match_id").equals("m1"), "metadata: " + snapshot);
        check(map(snapshot.get("teams")).keySet().equals(java.util.Set.of("red", "blue")), "both teams");
        check(book.sameTeam("alex", "BEA") && book.solo("blue") && book.roles("red").get("alex").equals("medic"), "stored");

        failed(run(book, 0, "{\"op\":\"team_set\",\"teams\":{}}", 2), "bad_request", "no teams");
        failed(run(book, 0, "{\"op\":\"team_set\",\"teams\":{\"a\":[\"x\"],\"b\":[\"x\"]}}", 3), "bad_request", "two teams");
        failed(run(book, 0, "{\"op\":\"team_set\",\"teams\":{\"a\":\"x\"}}", 4), "bad_request", "members must be a list");
        failed(run(book, 0, "{\"op\":\"team_set\"}", 5), "bad_request", "no teams field");
        check(book.active() && book.teamOf("Cy").equals("blue"), "a refused set leaves the teams");

        // team_note: plan, strategy, message
        var plan = run(book, 0, "{\"op\":\"team_note\",\"team\":\"red\",\"plan\":\"  hold   the door \",\"by\":\"coordinator\"}", 6);
        check(plan.type().equals("team_note_done"), plan.type());
        var red = book.snapshot("red", 0);
        check("hold the door".equals(red.get("plan")) && "coordinator".equals(red.get("plan_by")), "plan: " + red);

        var strategy = run(book, 0, "{\"op\":\"team_note\",\"team\":\"red\",\"strategy\":{\"mode\":\"spread\",\"focus\":\"zombie\",\"leader\":\"bea\"},\"by\":\"coordinator\"}", 7);
        check(map(strategy.data().get("strategy")).get("focus").equals("minecraft:zombie")
            && map(strategy.data().get("strategy")).get("leader").equals("Bea"), "strategy: " + strategy);
        failed(run(book, 0, "{\"op\":\"team_note\",\"team\":\"red\",\"strategy\":{\"mode\":\"charge\"}}", 8), "bad_request", "strategy mode");
        failed(run(book, 0, "{\"op\":\"team_note\",\"team\":\"nope\",\"strategy\":{\"mode\":\"stack\"}}", 9), "not_found", "strategy of no team");

        run(book, 0, "{\"op\":\"team_note\",\"team\":\"red\",\"message\":\"on me\",\"sender\":\"Alex\"}", 10);
        var messages = (List<?>) book.snapshot("red", 0).get("recent_messages");
        check(messages.size() == 1 && map(messages.getFirst()).get("sender").equals("Alex")
            && map(messages.getFirst()).get("channel").equals("team"), "message: " + messages);
        failed(run(book, 0, "{\"op\":\"team_note\",\"team\":\"red\"}", 11), "bad_request", "nothing to note");
        failed(run(book, 0, "{\"op\":\"team_note\",\"plan\":\"x\"}", 12), "bad_request", "no team named");

        // team_claim is gone: the attack job owns what a body is going for
        failed(run(book, 100, "{\"op\":\"team_claim\"}", 13), "unknown_op", "team_claim removed");

        // an order for the fight: given, read, expired to auto, cleared with auto
        check(TeamOps.direct(book, "Alex", Map.of(), null).get("mode").equals("auto"), "no order reads auto");
        var order = TeamOps.direct(book, "Alex", Map.of("mode", "focus", "target", "creeper", "pos", List.of(1, 64, -2), "ttl_s", 10), "coordinator");
        check(order.get("mode").equals("focus") && order.get("target").equals("creeper") && order.get("active").equals(true)
            && order.get("issued_by").equals("coordinator") && order.get("position").equals(List.of(1, 64, -2))
            && order.get("remaining_s").equals(10.0), "set: " + order);
        check(book.directive("alex").mode().wire().equals("focus"), "the book holds it");
        check(TeamOps.direct(book, "Alex", Map.of(), null).get("mode").equals("focus"), "read back");
        check(TeamOps.direct(book, "Bea", Map.of(), null).get("mode").equals("auto"), "per bot");
        CLOCK.addAndGet(11_000);
        check(TeamOps.direct(book, "Alex", Map.of(), null).get("mode").equals("auto"), "expired reads auto");
        TeamOps.direct(book, "Alex", Map.of("mode", "hold", "ttl_s", 0), null);
        CLOCK.addAndGet(10_000_000);
        check(book.directive("Alex").mode().wire().equals("hold"), "ttl_s 0 holds until replaced");
        TeamOps.direct(book, "Alex", Map.of("mode", "auto"), null);
        check(book.directive("Alex").mode().wire().equals("auto"), "auto clears");

        // team_clear: only the named match's teams go
        var other = run(book, 0, "{\"op\":\"team_clear\",\"match_id\":\"m2\"}", 26);
        check(other.type().equals("team_clear_done") && other.data().get("cleared").equals(false) && book.active(), "another match's clear");
        var cleared = run(book, 0, "{\"op\":\"team_clear\",\"match_id\":\"m1\"}", 27);
        check(cleared.data().get("cleared").equals(true) && !book.active(), "cleared");
        check(map(cleared.data().get("snapshot")).get("teams").equals(Map.of()), "empty snapshot");

        // a weapon the job cannot wield is dropped, and said to be; a real one is not
        var dropped = TeamOps.direct(book, "Alex", Map.of("mode", "hold", "weapon", "minecraft:dirt"), null);
        check(Boolean.TRUE.equals(dropped.get("weapon_dropped")) && !dropped.containsKey("weapon"), "unwieldable weapon: " + dropped);
        var kept = TeamOps.direct(book, "Alex", Map.of("mode", "hold", "weapon", "minecraft:iron_sword"), null);
        check(!kept.containsKey("weapon_dropped") && "minecraft:iron_sword".equals(kept.get("weapon")), "a sword is kept: " + kept);

        var said = JsonParser.parseString("{\"team\":\"red\",\"sender\":\"Alex\",\"message\":\"left, now!\",\"channel\":\"team\"}").getAsJsonObject();
        check(TeamOps.spoken(said).equals(new TeamOps.Spoken("red", "Alex", "left, now!")), "a line to the team alone");
        said.addProperty("channel", "public");
        check(TeamOps.spoken(said) == null, "a public line is heard where it is said");
        said.remove("channel");
        said.addProperty("message", 7);
        check(TeamOps.spoken(said) == null, "no text, nothing said");

        System.out.println("TeamOpsTest ok: " + checks + " checks");
    }
}
