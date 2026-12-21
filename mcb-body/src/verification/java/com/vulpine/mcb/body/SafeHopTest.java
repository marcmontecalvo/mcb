package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Where a hop comes down, over real terrain facts: lava, pits, steps, walls. The flights are CritForecastTest's. */
public final class SafeHopTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static final Map<String, Object> AIR = Map.of("block", "minecraft:air", "fluid", "minecraft:empty", "collision_boxes", List.of());
    private static final Map<String, Object> LAVA = Map.of("block", "minecraft:lava", "fluid", "minecraft:lava", "collision_boxes", List.of());
    private static final Map<String, Object> STONE = Map.of("block", "minecraft:stone", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0, 0, 0, 1, 1, 1)));

    /** A stone floor topped at y 64, 24 blocks each way, changed cell by cell. */
    static final class Floor implements RouteGeometry.Reader {
        private final Map<List<Integer>, Map<String, Object>> cells = new HashMap<>();

        private Floor set(Map<String, Object> what, int x0, int x1, int y0, int y1, int z0, int z1) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) cells.put(List.of(x, y, z), what);
            return this;
        }
        Floor lava(int x0, int x1, int z0, int z1) { return set(LAVA, x0, x1, 63, 63, z0, z1); }
        Floor stone(int x0, int x1, int y0, int y1, int z0, int z1) { return set(STONE, x0, x1, y0, y1, z0, z1); }
        Floor dig(int x0, int x1, int y0, int y1, int z0, int z1) { return set(AIR, x0, x1, y0, y1, z0, z1); }

        @Override public Map<String, Object> cell(int x, int y, int z) {
            if (Math.abs(x) > 24 || Math.abs(z) > 24 || y < 50 || y > 80) return null;
            return cells.getOrDefault(List.of(x, y, z), y < 64 ? STONE : AIR);
        }
    }

    static final double RUNNING = .1532;  // stored velocity of a steady sprint

    /** The hop from the middle of the cell at the origin, eastward line, moving (vx, vz). */
    private static boolean lands(Floor floor, double vx, double vz, CritForecast.Hop hop) {
        return SafeHop.lands(new RouteGeometry(floor), .5, 64, .5, vx, vz, 1, 0, hop.forward, hop.sprint);
    }

    public static void main(String[] args) {
        for (var hop : CritForecast.Hop.values()) check(lands(new Floor(), RUNNING, 0, hop), "open floor: " + hop);

        // --- lava three cells on: past the next cell and the one after, where the old check ended
        check(!lands(new Floor().lava(3, 6, -9, 9), 0, 0, CritForecast.Hop.SPRINT), "a sprint jump comes down in it");
        check(lands(new Floor().lava(4, 6, -9, 9), 0, 0, CritForecast.Hop.WALK), "a walked jump stops short of it");
        check(!lands(new Floor().lava(2, 6, -9, 9), 0, 0, CritForecast.Hop.WALK), "and not of lava two on");
        check(lands(new Floor().lava(2, 6, -9, 9), 0, 0, CritForecast.Hop.STAND), "in place");
        check(lands(new Floor().lava(2, 6, -9, 9), 0, 0, CritForecast.Hop.BACK), "away from it");
        check(!lands(new Floor().lava(-6, -2, -9, 9), 0, 0, CritForecast.Hop.BACK), "back into it");

        // --- never over it either: a strike turns the keys round in the air, and it comes down short
        check(!lands(new Floor().lava(2, 2, -9, 9), RUNNING, 0, CritForecast.Hop.SPRINT), "over a stream");

        // --- the run-up carries on: a jump in place at a sprint moves on, and slides once down
        check(!lands(new Floor().lava(1, 6, -9, 9), RUNNING, 0, CritForecast.Hop.STAND), "in place, still running at it");
        check(!lands(new Floor().lava(-9, 9, 1, 6), 0, .25, CritForecast.Hop.STAND), "sideways too");
        var far = new RouteGeometry(new Floor().lava(5, 6, -9, 9));  // a running sprint jump and its slide take 4.49 blocks
        check(!SafeHop.lands(far, .55, 64, .5, RUNNING, 0, 1, 0, 1, true), "the slide after a running one");
        check(SafeHop.lands(far, .45, 64, .5, RUNNING, 0, 1, 0, 1, true), "a running one that stops short");

        // --- pits: down to three is a drop, deeper is none
        check(lands(new Floor().dig(2, 24, 61, 63, -9, 9), 0, 0, CritForecast.Hop.WALK), "three down");
        check(!lands(new Floor().dig(2, 24, 60, 63, -9, 9), 0, 0, CritForecast.Hop.WALK), "four down");
        // the longer fall carries it further: safe where a level landing ends, lava behind that
        check(!lands(new Floor().dig(2, 24, 61, 63, -9, 9).set(LAVA, 6, 9, 60, 60, -9, 9), RUNNING, 0, CritForecast.Hop.SPRINT),
                "off a ledge it flies on");

        // --- a wall holds the body on this side, and turns none of its sideways motion
        check(lands(new Floor().stone(2, 2, 64, 67, -9, 9).lava(3, 6, -9, 9), RUNNING, 0, CritForecast.Hop.SPRINT), "a wall before it");
        check(!lands(new Floor().stone(1, 1, 64, 67, -9, 9).lava(-9, 0, 2, 6), 0, .25, CritForecast.Hop.SPRINT), "along the wall into it");
        // a step up holds it only until it is over it
        check(!lands(new Floor().stone(2, 2, 64, 64, -9, 9).lava(3, 9, -9, 9), RUNNING, 0, CritForecast.Hop.SPRINT), "over a step into it");
        check(lands(new Floor().stone(1, 1, 64, 64, -9, 9).lava(3, 9, -9, 9), RUNNING, 0, CritForecast.Hop.SPRINT), "caught on the side of the next one");

        // --- on a lip, half over lava: along it and off it, never further out
        check(SafeHop.lands(new RouteGeometry(new Floor().lava(1, 6, -9, 9)), .8, 64, .5, 0, 0, -1, 0, 1, false), "off the lip");
        check(SafeHop.lands(new RouteGeometry(new Floor().lava(1, 6, -9, 9)), .8, 64, .5, 0, 0, 0, 1, 1, false), "along the lip");
        check(!SafeHop.lands(new RouteGeometry(new Floor().lava(1, 6, -9, 9)), .8, 64, .5, 0, 0, 1, 0, 1, false), "out over it");

        // --- standing in fire, any way out of it will do; back into some is none
        var fire = Map.<String, Object>of("block", "minecraft:fire", "fluid", "minecraft:empty", "collision_boxes", List.of());
        check(lands(new Floor().set(fire, 0, 0, 64, 64, 0, 0), 0, 0, CritForecast.Hop.SPRINT), "out of the fire");
        check(!lands(new Floor().set(fire, 0, 0, 64, 64, 0, 0), 0, 0, CritForecast.Hop.STAND), "in place in it");
        check(!lands(new Floor().set(fire, 0, 0, 64, 64, 0, 0).lava(3, 9, -9, 9), 0, 0, CritForecast.Hop.SPRINT), "out of the fire into lava");

        // --- a low ceiling ahead ends the rise, not the flight
        check(!lands(new Floor().stone(-1, 9, 66, 66, -9, 9).lava(2, 9, -9, 9), RUNNING, 0, CritForecast.Hop.SPRINT), "under a ceiling into it");

        steers();
        steps();
        System.out.println("SafeHopTest ok");
    }

    /** The escape sprint-jumps only where that jump comes down on safe ground; elsewhere it runs. */
    private static void steers() {
        var mob = List.of(new double[] {-3, .5});  // west of it: it runs east
        var open = steer(new Floor(), mob);
        check(open.heading() == 0 && open.sprint() && open.jump(), "open floor: a sprint jump east " + open);
        var shore = steer(new Floor().lava(3, 9, -24, 24), mob);  // live: 28 ticks after "clear" it died in lava three cells on
        check(shore.heading() >= 0 && !shore.jump(), "lava three on: it runs up to it " + shore);
        // a step up, one wide, with lava behind it: its side takes the run-up, so a hop from right before it ends on it
        var step = steer(new Floor().stone(1, 1, 64, 64, -24, 24).lava(2, 9, -24, 24), mob);
        check(step.heading() == 0 && step.jump(), "up a step with lava behind it " + step);
        var stairs = steer(new Floor().stone(1, 9, 64, 64, -24, 24), mob);
        check(stairs.heading() == 0 && stairs.sprint() && stairs.jump(), "up a step on open ground " + stairs);
    }

    private static EscapeTask.Steer steer(Floor floor, List<double[]> mobs) {
        return EscapeTask.look(new RouteMotor.Pose(.5, 64, .5, RUNNING, 0, -90, true, 20), new RouteGeometry(floor), mobs, 0);
    }

    /** The fight's next step is checked the way it goes, whichever way the body faces: backing off faces the target. */
    private static void steps() {
        // facing east at lava, which the sweep along its look ran over: it may back off west
        var shore = new RouteGeometry(new Floor().lava(1, 9, -9, 9));
        check(FightLogic.step(shore, new RouteMotor.Pose(.5, 64, .5, 0, 0, -90, true, 20), -1, 0, null, 0) == 1, "backing off from lava");
        check(FightLogic.step(shore, new RouteMotor.Pose(.5, 64, .5, 0, 0, 90, true, 20), 1, 0, null, 0) == 0, "backing off into it");
        var up = new RouteGeometry(new Floor().stone(1, 1, 64, 64, -9, 9));
        check(FightLogic.step(up, new RouteMotor.Pose(.5, 64, .5, 0, 0, 90, true, 20), 1, 0, null, 0) == 2, "a step up behind it");
    }
}
