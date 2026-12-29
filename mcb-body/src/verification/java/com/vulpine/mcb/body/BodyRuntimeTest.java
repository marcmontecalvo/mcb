package com.vulpine.mcb.body;

import java.util.List;
import java.util.Map;

/** Queued-request staleness counts server ticks, not wall time (run 20261111T135214868983Z). */
public final class BodyRuntimeTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        // Received during tick 5999, which took 2.25 s of wall time; drained at tick 6000: still fresh.
        check(!BodyRuntime.staleQueued(5999, 6000), "one long tick does not age a request");
        check(!BodyRuntime.staleQueued(5999, 5999 + BodyRuntime.STALE_QUEUED_TICKS), "fresh up to the limit");
        check(BodyRuntime.staleQueued(5999, 6000 + BodyRuntime.STALE_QUEUED_TICKS), "older than the limit is stale");
        check(BodyRuntime.STALE_QUEUED_TICKS == 40, "two seconds of game time at 20 TPS");
        check(BodyRuntime.exactInt(new com.google.gson.JsonPrimitive(4), "n") == 4 && BodyRuntime.exactInt(new com.google.gson.JsonPrimitive(4.0), "n") == 4, "whole numbers");
        for (var bad : new com.google.gson.JsonPrimitive[] {new com.google.gson.JsonPrimitive(1.5), new com.google.gson.JsonPrimitive(true),
                new com.google.gson.JsonPrimitive("4"), new com.google.gson.JsonPrimitive(3e9)}) {
            String why = "";
            try { BodyRuntime.exactInt(bad, "n"); } catch (IllegalArgumentException e) { why = e.getMessage(); }
            check(why.equals("n"), "no whole number: " + bad);
        }
        // The watchdog judges after the inbox drain: a heartbeat queued during the long tick is contact.
        long ms = 1_000_000L;
        check(!BodyRuntime.watchdogDue(2_100 * ms, 2_250 * ms), "a heartbeat queued in a long tick keeps the route");
        check(BodyRuntime.watchdogDue(0, 2_250 * ms), "real silence over two seconds still cuts the client off");

        // A freshly spawned body's pre-bind snapshot is ready for /state (never bare {"state":"idle"}).
        check(!BodyRuntime.snapshotReady(Map.of()), "empty map is not ready");
        check(!BodyRuntime.snapshotReady(Map.of("state", "idle")), "bare idle map is not ready");
        var snap = BodyRuntime.statusSnapshot("launch-1", "run-1", "ep-1", "body-1", 91, "preparing",
                Map.of("registered", false, "name", "Lab1"), 2, List.of(), Map.of("revision", "ep-1"),
                Map.of("state", "idle"), Map.of("state", "idle"), Map.of("state", "idle"));
        check(BodyRuntime.snapshotReady(snap), "spawn status snapshot is ready immediately");
        check("launch-1".equals(snap.get("launch_id")), "launch_id present");
        check(Integer.valueOf(91).equals(snap.get("tick")), "tick present");
        check("preparing".equals(snap.get("state")), "preparing state present");
        check("body-1".equals(snap.get("body_id")), "body_id present");
        System.out.println("BodyRuntimeTest ok");
    }
}
