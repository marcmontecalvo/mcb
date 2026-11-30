package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.FAR;
import static com.vulpine.mcb.core.supply.Rig.MID;
import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.PLANKS;
import static com.vulpine.mcb.core.supply.Rig.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Several simulated bodies sharing one ledger and the same chests: the bugs the ledger exists to prevent. */
class FetchScenarioTest {
    private Rig rig;
    private Seen a;
    private Ticker clock;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        a = rig.body("a");
        clock = rig.ticker();
    }

    private static List<Cell> withdrawCells(Seen body) {
        List<Cell> out = new ArrayList<>();
        for (Seen.Call call : body.calls("container")) {
            if (call.args().get(1) == ContainerOp.WITHDRAW) out.add((Cell) call.args().get(0));
        }
        return out;
    }

    @Test
    void twoBodiesWantingTheLast64PlanksGoToDifferentChests() {
        Seen b = rig.body("b");
        rig.known(NEAR, PLANKS, 64);
        rig.known(FAR, PLANKS, 64);
        Fetch fa = rig.ledger.fetch(a, map(PLANKS, 64));
        Fetch fb = rig.ledger.fetch(b, map(PLANKS, 64));

        Status[] end = clock.run(5000, t -> {}, fa, fb);

        assertEquals(Status.DONE, end[0]);
        assertEquals(Status.DONE, end[1]);
        assertEquals(64, a.count(PLANKS));
        assertEquals(64, b.count(PLANKS));
        assertEquals(List.of(NEAR), withdrawCells(a));
        assertEquals(List.of(FAR), withdrawCells(b));
    }

    @Test
    void withOneChestAndTheNeedSetTheSecondBodyIsDoneAtOnce() {
        Seen b = rig.body("b");
        rig.known(NEAR, PLANKS, 64);
        rig.ledger.setNeed(map(PLANKS, 64));
        Fetch fa = rig.ledger.fetch(a, map(PLANKS, 64));
        Fetch fb = rig.ledger.fetch(b, map(PLANKS, 64));

        assertEquals(Status.RUNNING, fa.tick(0));
        assertEquals(Status.DONE, fb.tick(0));
        assertTrue(fb.result().got().isEmpty());
        assertTrue(fb.result().shortBy().isEmpty());
        assertTrue(b.calls().isEmpty());
        assertEquals(Status.DONE, clock.run(fa));
        assertEquals(64, a.count(PLANKS));
    }

    @Test
    void threeBodiesNeverCarryMoreThanTheNeed() {
        Seen b = rig.body("b");
        Seen c = rig.body("c");
        rig.known(NEAR, PLANKS, 100);
        rig.known(MID, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        rig.ledger.setNeed(map(PLANKS, 287));
        Fetch fa = rig.ledger.fetch(a, map(PLANKS, 287));
        Fetch fb = rig.ledger.fetch(b, map(PLANKS, 287));
        Fetch fc = rig.ledger.fetch(c, map(PLANKS, 287));
        List<Integer> peak = new ArrayList<>();

        Status[] end = clock.run(5000, t -> peak.add(a.count(PLANKS) + b.count(PLANKS) + c.count(PLANKS)),
            fa, fb, fc);

        for (Status s : end) assertEquals(Status.DONE, s);
        assertTrue(peak.stream().allMatch(n -> n <= 287), "carried over the need: " + peak);
        assertEquals(287, a.count(PLANKS) + b.count(PLANKS) + c.count(PLANKS));
        assertTrue(fa.result().shortBy().isEmpty() && fb.result().shortBy().isEmpty()
            && fc.result().shortBy().isEmpty());
        assertEquals(300 - 287, rig.count(NEAR, PLANKS) + rig.count(MID, PLANKS) + rig.count(FAR, PLANKS));
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void bodiesTakingTheSameChestOneAfterTheOtherAreSerialisedByTheClaim() {
        Seen b = rig.body("b");
        rig.known(NEAR, PLANKS, 128);
        Fetch fa = rig.ledger.fetch(a, map(PLANKS, 64));
        Fetch fb = rig.ledger.fetch(b, map(PLANKS, 64));

        Status[] end = clock.run(5000, t -> {}, fa, fb);

        assertEquals(Status.DONE, end[0]);
        assertEquals(Status.DONE, end[1]);
        assertEquals(64, a.count(PLANKS));
        assertEquals(64, b.count(PLANKS));
        assertEquals(0, rig.count(NEAR, PLANKS));
    }

    @Test
    void theBodyNearerTheChestTakesItAndTheOtherGoesElsewhere() {
        Seen b = rig.body("b", new Cell(8, 64, 0));
        rig.known(NEAR, PLANKS, 64);
        rig.known(FAR, PLANKS, 64);
        Fetch fb = rig.ledger.fetch(b, map(PLANKS, 64));
        Fetch fa = rig.ledger.fetch(a, map(PLANKS, 64));

        Status[] end = clock.run(5000, t -> {}, fb, fa);

        assertEquals(Status.DONE, end[0]);
        assertEquals(Status.DONE, end[1]);
        assertEquals(64, a.count(PLANKS));
        assertEquals(64, b.count(PLANKS));
        assertNotEquals(withdrawCells(a), withdrawCells(b));
    }
}
