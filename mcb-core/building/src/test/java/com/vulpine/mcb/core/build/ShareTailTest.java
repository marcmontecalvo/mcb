package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The tail of a structure: one body carries the blocks of most of what is left and two stand by with nothing in their
 * bags (live 3-bot house-large, tick 8242: the carrier held 39 of 50 ready cells and walked 2,291 ticks over 22 walks
 * while the others logged {@code share_done}). A player with a stack in hand and two idle mates throws each of them a
 * share of it.
 */
class ShareTailTest {
    private static final String PLANKS = "minecraft:oak_planks";

    private final SimWorld world = new SimWorld();

    ShareTailTest() {
        floor(world);
    }

    private static void floor(SimWorld w) {
        w.drops(SimWorld.DropMode.ENTITIES);
        w.fill(Box.of(new Cell(-14, 64, -14), new Cell(70, 64, 70)), "minecraft:stone");
    }

    /**
     * Posts of planks a long walk apart (7 by 7, eight blocks between them): every cell is a stand of its own, as the
     * tail of a house is, and a body takes about 40 ticks a cell, mostly walking.
     */
    private static Map<Cell, String> posts() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) cells.put(new Cell(x * 8, 65, z * 8), PLANKS);
        return cells;
    }

    private SimBuild build(int bodies) {
        SimBuild b = new SimBuild(world, BuildRig.template(posts()), BuildOptions.defaults(), List.of());
        b.add("a", new Cell(24, 65, 28), Map.of(PLANKS, 49));
        if (bodies > 1) b.add("b", new Cell(-4, 65, 24), Map.of());
        if (bodies > 2) b.add("c", new Cell(52, 65, 24), Map.of());
        return b.start();
    }

    @SuppressWarnings("unchecked")
    private static int placed(SimBuild b, String id) {
        Map<String, Object> bodies = (Map<String, Object>) b.job.snapshot().get("bodies");
        return ((Number) ((Map<String, Object>) bodies.get(id)).get("placed")).intValue();
    }

    @Test
    void idleBodiesGetAShareOfTheCarriersStackAndFinishSooner() {
        SimBuild solo = build(1);
        solo.run(6000);
        assertEquals(JobStatus.DONE, solo.job.status(), String.valueOf(solo.job.snapshot()));
        long alone = solo.sim.tick();

        SimWorld second = new SimWorld();
        floor(second);
        SimBuild crew = new SimBuild(second, BuildRig.template(posts()), BuildOptions.defaults(), List.of());
        crew.add("a", new Cell(24, 65, 28), Map.of(PLANKS, 49));
        crew.add("b", new Cell(-4, 65, 24), Map.of());
        crew.add("c", new Cell(52, 65, 24), Map.of());
        crew.start().run(6000);

        assertEquals(JobStatus.DONE, crew.job.status(), String.valueOf(crew.job.snapshot()));
        int others = placed(crew, "b") + placed(crew, "c");
        assertTrue(others >= 16 && placed(crew, "a") < 49 - 8,
            "the idle bodies took a share of the stack: b " + placed(crew, "b") + ", c " + placed(crew, "c")
                + ", a " + placed(crew, "a") + " of " + (others + placed(crew, "a")) + " ticks " + crew.sim.tick() + " alone " + alone);
        assertTrue(crew.sim.tick() < alone * 0.8, "three bodies finish sooner than the carrier alone: "
            + crew.sim.tick() + " vs " + alone);
    }

    /**
     * The levelling is across every idle body, not the first to ask: with one carrier and two idle bodies, each of the
     * two takes a real part of the queue (tick 67 of the first run: b took 22 of 45 and c, asking at once, was held out
     * until b's hand-off was over; then c's 11 cells did not pay for a hand-off, and c placed nothing). Every hand-off
     * is from the carrier: cells a body was just handed are not handed on while they are still on their way.
     */
    @Test
    void everyIdleBodyTakesAShareOfTheTail() {
        SimBuild solo = build(1);
        solo.run(6000);
        SimWorld second = new SimWorld();
        floor(second);
        SimBuild crew = new SimBuild(second, BuildRig.template(posts()), BuildOptions.defaults(), List.of());
        crew.add("a", new Cell(24, 65, 28), Map.of(PLANKS, 49));
        crew.add("b", new Cell(-4, 65, 24), Map.of());
        crew.add("c", new Cell(52, 65, 24), Map.of());
        crew.start().run(6000);
        assertEquals(JobStatus.DONE, crew.job.status(), String.valueOf(crew.job.snapshot()));
        int a = placed(crew, "a"), b = placed(crew, "b"), c = placed(crew, "c");
        assertTrue(b >= 10 && c >= 10, "each idle body took a real part of the tail: a " + a + ", b " + b + ", c " + c);
        assertTrue(crew.sim.tick() < solo.sim.tick() * 0.65, "three bodies take about a third each: " + crew.sim.tick()
            + " vs " + solo.sim.tick() + " alone");
        List<Object> givers = crew.sim.hub().events(0).stream().filter(e -> e.type().equals("job_share"))
            .map(e -> e.data().get("giver")).toList();
        assertTrue(givers.stream().allMatch("a"::equals), "only the carrier hands over: " + givers);
    }

    /**
     * Where a throw cannot land (a world with no item entities), a hand-off fails at the throw. The same failure from
     * the same pair a second time ends their hand-offs: the idle bodies go back to idling instead of walking to the
     * carrier every few ticks, and the carrier finishes the job about as fast as alone.
     */
    @Test
    void aHandOffThatFailsTheSameWayTwiceIsNotTriedAgainBetweenThePair() {
        SimBuild solo = build(1);
        solo.run(6000);
        long alone = solo.sim.tick();

        SimWorld direct = new SimWorld();
        direct.fill(Box.of(new Cell(-14, 64, -14), new Cell(70, 64, 70)), "minecraft:stone");
        SimBuild crew = new SimBuild(direct, BuildRig.template(posts()), BuildOptions.defaults(), List.of());
        crew.add("a", new Cell(24, 65, 28), Map.of(PLANKS, 49));
        crew.add("b", new Cell(-4, 65, 24), Map.of());
        crew.add("c", new Cell(52, 65, 24), Map.of());
        crew.start().run(6000);

        assertEquals(JobStatus.DONE, crew.job.status(), String.valueOf(crew.job.snapshot()));
        assertEquals(49, placed(crew, "a"), "nothing moved, the carrier placed it all");
        long stops = crew.sim.hub().events(0).stream().filter(e -> e.type().equals("stop_requested")
            && "take".equals(e.data().get("kind"))).count();
        assertTrue(stops <= 4, stops + " take stops posted for two idle bodies and one carrier");
        assertTrue(crew.sim.tick() < alone * 1.5, "the failed hand-offs cost little: " + crew.sim.tick() + " vs " + alone);
    }
}
