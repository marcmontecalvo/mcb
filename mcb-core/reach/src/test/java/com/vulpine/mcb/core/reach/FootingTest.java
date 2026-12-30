package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Nobody digs away the block they stand on over a deep hole. */
class FootingTest {
    private static final String STONE = "minecraft:stone", DEBRIS = "minecraft:ancient_debris";
    private static final Cell HANGING = new Cell(0, 60, 0);
    private static final Pose ON_IT = new Pose(0.5, 61, 0.5, 0, 0, true);

    /** Debris in the air, so many blocks over the floor. */
    private static MemoryWorld over(int drop) {
        return new MemoryWorld().fill(new Box(new Cell(-8, 0, -8), new Cell(8, 75, 8)), "minecraft:air")
            .fill(new Box(new Cell(-8, 0, -8), new Cell(8, 60 - drop, 8)), STONE).set(HANGING, DEBRIS);
    }

    private static boolean needs(MemoryWorld w, Pose body) { return Footing.needs(ReachFixtures.world(w), body, HANGING); }

    @Test
    void aShortFallIsNoMatterAndALongOneIs() {
        assertFalse(needs(over(1), ON_IT));
        assertFalse(needs(over(3), ON_IT));
        assertTrue(needs(over(4), ON_IT));
        assertTrue(needs(over(38), ON_IT));
    }

    @Test
    void lavaCloseBelowIsWorseThanTheFall() {
        assertTrue(needs(over(3).set(HANGING.offset(0, -2, 0), "minecraft:lava"), ON_IT));
        assertFalse(needs(over(30).set(HANGING.offset(0, -2, 0), "minecraft:water"), ON_IT));
    }

    @Test
    void whoStandsOnMoreThanThatBlockStaysUp() {
        var edge = new Pose(0.9, 61, 0.5, 0, 0, true);
        assertTrue(needs(over(20), edge));
        assertFalse(needs(over(20).set(new Cell(1, 60, 0), STONE), edge));
        assertFalse(needs(over(20), new Pose(1.5, 61, 0.5, 0, 0, true)), "beside it");
        assertFalse(needs(over(20), new Pose(0.5, 62, 0.5, 0, 0, true)), "a block higher");
    }

    @Test
    void aFlyerFallsNowhere() {
        assertFalse(Footing.needs(ReachFixtures.world(over(20)).flying(), ON_IT, HANGING));
    }

    /** What two bots died of on December 30: the walk ended on the debris itself, 38 blocks up, and they broke it there. */
    @Test
    void theHangingBlockIsBrokenFromBesideIt() {
        var w = over(38);
        var goal = Goal.reachToBreak(HANGING);
        Cell top = HANGING.offset(0, 1, 0);
        var stands = new Spots(ReachFixtures.world(w)).stands(goal, Set.of(), null, c -> true);
        assertFalse(stands.containsKey(top), "not from on top of it");
        assertFalse(stands.isEmpty(), "a pillar or a bridge beside it does");
        assertEquals("long_drop", new Spots(ReachFixtures.world(w)).arrived(ON_IT, goal, Set.of()).reason());
        assertTrue(new Spots(ReachFixtures.world(w)).served(ON_IT, goal).isEmpty());
        assertTrue(new Spots(ReachFixtures.world(over(2))).arrived(ON_IT, goal, Set.of()).ok(), "low down it is as good a place as any");
        assertTrue(new Spots(ReachFixtures.world(w)).arrived(ON_IT, Goal.reachToUse(HANGING), Set.of()).ok(), "using it takes nothing away");
    }
}
