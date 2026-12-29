package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Whole flights over the hills, trees, lakes and a village of a world the game generated. */
class GlideRealGroundTest {
    private static final RealGround GROUND = new RealGround("seed1337");

    /** The number of the one flight to look into. */
    private static final String ONLY = System.getenv("GLIDE_ONLY");

    @Test
    void aFlightOverRealGroundLandsOnTheGroundNearestItsGoal() {
        var picks = new Random(7);
        var bad = new ArrayList<String>();
        int flights = 60, lit = 0;
        for (int i = 0; i < flights; i++) {
            boolean back = i % 2 == 1;
            int[] from = spot(picks, back ? 1800 : 940), to = i == 0 ? new int[] {2000, 1000} : any(picks, back ? 940 : 1800);
            if (ONLY != null && Integer.parseInt(ONLY) != i) continue;
            String told = flight(from, to);
            if (told.startsWith("BAD")) bad.add(told);
            lit += Integer.parseInt(told.replaceAll(".* lit (\\d+) .*", "$1"));
            System.out.println("flight " + told);
        }
        assertTrue(bad.isEmpty(), bad.size() + " of " + flights + ": " + String.join("\n", bad));
        if (ONLY == null) assertTrue(lit <= 5 * flights, "rockets lit in all: " + lit);
    }

    @Test
    void aFlightStoppedAnywhereOverRealGroundComesDownUnhurt() {
        var picks = new Random(11);
        var bad = new ArrayList<String>();
        for (int i = 0; i < 40; i++) {
            int[] from = spot(picks, i % 2 == 0 ? 940 : 1800), to = any(picks, i % 2 == 0 ? 1800 : 940);
            var rig = rig(from, to).run(30 + picks.nextInt(550));
            if (!rig.motor.active()) continue;
            rig.motor.stop("cancelled");
            rig.run(2500);
            String told = "to " + to[0] + "," + to[1] + " " + rig.told();
            if (rig.motor.driving() || rig.player.hurt() > 3) bad.add(told);
            System.out.println("stopped " + told);
        }
        assertTrue(bad.isEmpty(), bad.size() + ": " + String.join("\n", bad));
    }

    private static GlideMotorTest.Rig rig(int[] from, int[] to) {
        var rig = new GlideMotorTest.Rig((x, z) -> GROUND.top(x + from[0], z + from[1]));
        rig.wet = (x, z) -> GROUND.wet(x + from[0], z + from[1]);
        return rig.to(to[0] - from[0], to[1] - from[1]);
    }

    private static String flight(int[] from, int[] to) {
        var rig = rig(from, to).run(6000);
        var status = rig.motor.status();
        double x = rig.player.x() + from[0], z = rig.player.z() + from[1];
        rig.loaded = 1e9;
        var best = new LandingSites(rig, rig::cell).near(to[0] - from[0], rig.top(to[0] - from[0], to[1] - from[1]), to[1] - from[1], 64, 8);
        double off = best.stream().mapToDouble(s -> Math.hypot(rig.player.x() - s.x() - .5, rig.player.z() - s.z() - .5)).min().orElse(-1);
        boolean good = status.get("state").equals("done") && rig.player.hurt() <= 3 && off >= 0 && off <= 6;
        return String.format("%s %d,%d to %d,%d: %s %s off %.1f of %s, down at %.0f,%.0f hurt %.1f lit %s ticks %s tick %d us, most %d", good ? "ok " : "BAD", from[0], from[1], to[0], to[1],
                status.get("state"), status.get("reason"), off, best.isEmpty() ? "none" : (best.getFirst().x() + from[0]) + "," + (best.getFirst().z() + from[1]), x, z, rig.player.hurt(), status.get("rockets"), status.get("ticks"), rig.spent / rig.ticks / 1000, rig.slowest / 1000);
    }

    private static int[] any(Random picks, int west) { return new int[] {west + picks.nextInt(240), 960 + picks.nextInt(80)}; }

    /** A place to set out from: ground, with nothing over it. */
    private static int[] spot(Random picks, int west) {
        while (true) {
            int[] at = any(picks, west);
            boolean level = true;
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                level &= !GROUND.wet(at[0] + dx, at[1] + dz) && GROUND.top(at[0] + dx, at[1] + dz) == GROUND.top(at[0], at[1]);
            }
            if (level) return at;
        }
    }
}
