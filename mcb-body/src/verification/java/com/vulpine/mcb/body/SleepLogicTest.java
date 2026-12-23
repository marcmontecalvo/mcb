package com.vulpine.mcb.body;

/** What the sleep op refuses and how a night ends. */
public final class SleepLogicTest {
    public static void main(String[] args) {
        same("would_explode", SleepLogic.refuse(true, false), "a bed outside the overworld");
        same("would_explode", SleepLogic.refuse(true, true), "...whoever is in it");
        same("occupied", SleepLogic.refuse(false, true), "a bed in use");
        same(null, SleepLogic.refuse(false, false), "a free bed");
        same(null, SleepLogic.step(true, false), "asleep");
        same("done", SleepLogic.step(false, false), "up by day");
        same("woken", SleepLogic.step(false, true), "up at night");
        same("[7,64,-2]", OpRequest.sleep(new com.vulpine.mcb.core.world.Cell(7, 64, -2)).get("pos").toString(), "the request names the head");
        System.out.println("SleepLogicTest passed");
    }

    private static void same(String want, String got, String what) {
        if (!java.util.Objects.equals(want, got)) throw new AssertionError(what + ": wanted " + want + ", got " + got);
    }
}
