package com.vulpine.mcb.lab;

/** Queue aging in ticks, as in BodyRuntime (run 20261111T135214868983Z). */
public final class LabRuntimeTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        check(!LabRuntime.staleQueued(5999, 6000), "one long tick does not age a request");
        check(LabRuntime.staleQueued(5999, 6000 + LabRuntime.STALE_QUEUED_TICKS), "older than the limit is stale");
        System.out.println("LabRuntimeTest ok");
    }
}
