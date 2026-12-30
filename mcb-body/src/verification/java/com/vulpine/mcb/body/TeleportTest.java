package com.vulpine.mcb.body;

/** A jump in position is a teleport only when the body's own speed does not explain it. */
public final class TeleportTest {
    public static void main(String[] args) {
        check(CarpetBodyAdapter.teleported(100, 0.0), "a 10 block jump at rest is a teleport");
        check(!CarpetBodyAdapter.teleported(9, 0.0), "three blocks is a step, not a teleport");
        check(!CarpetBodyAdapter.teleported(25, 4.8), "a riptide launch covers five blocks in a tick");
        check(!CarpetBodyAdapter.teleported(36, 5.5), "a fast glide covers six");
        check(CarpetBodyAdapter.teleported(400, 3.0), "twenty blocks is a teleport even at speed");
        check(CarpetBodyAdapter.still(0, true, false), "standing still on the ground");
        check(!CarpetBodyAdapter.still(0.01, true, false), "sliding on the ground");
        check(!CarpetBodyAdapter.still(0, false, false), "at the top of a fall");
        check(CarpetBodyAdapter.still(0.01, false, true), "bobbing in water, where it never stands");
        check(!CarpetBodyAdapter.still(1, false, true), "still falling into the water");
        check(CarpetBodyAdapter.teleported(25, 0.1), "five blocks with no speed behind it is a teleport");
        System.out.println("TeleportTest ok");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
