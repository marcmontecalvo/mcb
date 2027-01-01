package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * On a site of several floors the job knows the way to a box. A body looked for one five blocks over its head by itself: its
 * search ran out of nodes ten times, and it stood under the box for three minutes (live, December 30).
 */
class WayToTheBoxTest {
    private static final String LANTERN = "minecraft:lantern";
    private static final Cell STAIRS = new Cell(20, 64, 0), LANDING = new Cell(20, 69, 0);

    private Rig rig;
    private Scripted bot;
    private Ticker clock;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        bot = rig.scripted("a");
        clock = bot.ticker();
        rig.known(NEAR, LANTERN, 4);
    }

    private static SupplyLedger.Ways ways(List<Cell> legs) {
        return new SupplyLedger.Ways() {
            @Override
            public double far(Pose from, Cell box) {
                return from.distanceTo(box);
            }

            @Override
            public List<Cell> legs(Cell from, Cell box) {
                return legs;
            }
        };
    }

    private List<Cell> walked() {
        return bot.calls("goTo").stream().map(c -> Rig.target((com.vulpine.mcb.core.body.Goal) c.args().getFirst())).toList();
    }

    @Test
    void theBodyIsLedAlongTheWayTheJobKnows() {
        rig.ledger.ways(ways(List.of(STAIRS, LANDING)));
        assertEquals(Status.DONE, clock.run(rig.ledger.fetch(bot.body, map(LANTERN, 4))));
        assertEquals(List.of(STAIRS, LANDING, NEAR), walked());
        assertTrue(bot.calls("goTo").get(0).args().getFirst() instanceof com.vulpine.mcb.core.body.Goal.Near, "the end of a leg is passed, not stood on");
        assertEquals(4, bot.count(LANTERN));
    }

    @Test
    void aLegNobodyGetsToIsNoReasonToGiveTheBoxUp() {
        rig.ledger.ways(ways(List.of(STAIRS, LANDING)));
        bot.unreachable.add(STAIRS);
        assertEquals(Status.DONE, clock.run(rig.ledger.fetch(bot.body, map(LANTERN, 4))));
        assertEquals(List.of(STAIRS, NEAR), walked(), "then it looks for the way by itself");
    }

    @Test
    void theBoxOnItsFloorIsNearerThanTheOneOverIt() {
        Cell other = NEAR.offset(9, 0, 0);
        rig.known(other, LANTERN, 4);
        rig.ledger.ways(new SupplyLedger.Ways() {
            @Override
            public double far(Pose from, Cell box) {
                return box.equals(NEAR) ? 100 : 9;
            }

            @Override
            public List<Cell> legs(Cell from, Cell box) {
                return List.of();
            }
        });
        assertEquals(Status.DONE, clock.run(rig.ledger.fetch(bot.body, map(LANTERN, 4))));
        assertEquals(List.of(other), walked());
    }
}
