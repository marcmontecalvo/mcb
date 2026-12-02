package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** gather_plan: the planner's answer to a bridge request, and the refusal of a malformed one. */
public final class GatherPlanOpTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    private record Sent(String type, Map<String, Object> data) {}

    private static Sent run(String request, long sequence) {
        var sent = new ArrayList<Sent>();
        GatherPlanOp.run(JsonParser.parseString(request).getAsJsonObject(), sequence,
                (type, data) -> sent.add(new Sent(type, data)));
        check(sent.size() == 1, "one reply");
        return sent.getFirst();
    }

    /** The reply as a client reads it off the event stream. */
    private static JsonObject wire(Sent sent) {
        return new Gson().toJsonTree(BodyRuntime.eventData(sent.data())).getAsJsonObject();
    }

    public static void main(String[] args) {
        var done = run("""
                {"schema_version":1,"op":"gather_plan","want":{"oak_planks":4},"inventory":{"minecraft:oak_log":1}}""", 7);
        check(done.type().equals("gather_plan_done"), done.type());
        var plan = wire(done);
        check(plan.get("request_sequence").getAsLong() == 7, "answers by sequence");
        var task = plan.getAsJsonArray("tasks").get(0).getAsJsonObject();
        check(task.get("type").getAsString().equals("Craft") && task.get("result").getAsString().equals("minecraft:oak_planks"), task.toString());
        check(plan.getAsJsonArray("missing").isEmpty(), "nothing missing");
        check(plan.has("cost") && plan.has("surplus"), "the plan's whole shape");

        var failed = run("{\"op\":\"gather_plan\",\"want\":{}}", 8);
        check(failed.type().equals("gather_plan_failed"), failed.type());
        check(failed.data().get("reason").equals("bad_request") && failed.data().get("detail").equals("want"), failed.data().toString());
        check(failed.data().get("request_sequence").equals(8L), "a refusal answers by sequence too");

        check(BodyRuntime.JOB_SAFE_OPS.containsAll(List.of("gather_plan", "region_dump")), "a body in a job still answers reads");
        System.out.println("GatherPlanOpTest ok (" + checks + " checks)");
    }
}
