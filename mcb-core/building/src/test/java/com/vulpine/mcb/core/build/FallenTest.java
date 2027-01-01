package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Which drop of the crew's a body goes for: between two cells only what lies on its way or is about to despawn. */
class FallenTest {
    static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
    static final Pose AT = Puppet.at(new Cell(0, 65, 0));

    final List<Drop> there = new ArrayList<>();
    final Fallen fallen = new Fallen((x, y, z, r) -> there.stream()
        .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= r).toList(), null, state -> List.of());

    /** A scaffold at {@code cell} came down at {@code tick} and gave {@code drop}, which lies at rest. */
    void fell(Cell cell, Drop drop, long tick) {
        fallen.changed(cell, SCAFFOLD, BlockState.AIR, tick);
        there.add(drop);
        fallen.look(tick);
    }

    static Drop scaffolding(String id, double x, double y, double z, int lifetime) {
        return new Drop(id, Fallen.ITEM, 1, x, y, z, true, lifetime);
    }

    @Test
    void aBodyBetweenCellsGoesForADropAFewStepsAwayOnItsOwnLevel() {
        fell(new Cell(9, 65, 0), scaffolding("far", 9.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        assertNull(fallen.claimBetweenCells("a", AT, 1), "nine blocks off is a trip of its own");
        fell(new Cell(3, 65, 0), scaffolding("near", 3.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 1);
        assertNull(fallen.claimDue("b", AT, 2), "nothing is about to despawn");
        assertEquals("near", fallen.claimBetweenCells("a", AT, 2).uuid());
    }

    @Test
    void aDropRightBelowIsNoStepAwayForABodyUpOnTheWork() {
        fell(new Cell(1, 65, 0), scaffolding("below", 1.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        assertNull(fallen.claimBetweenCells("a", Puppet.at(new Cell(0, 72, 0)), 1));
        assertEquals("below", fallen.claimBetweenCells("a", Puppet.at(new Cell(0, 66, 0)), 1).uuid(), "a step down");
    }

    @Test
    void aDropAboutToDespawnIsGoneForWhereverItLies() {
        fell(new Cell(30, 65, 0), scaffolding("fresh", 30.5, 65, 0.5, Fallen.DESPAWN_MARGIN + 100), 0);
        assertNull(fallen.claimBetweenCells("a", AT, 1));
        assertNull(fallen.claimDue("a", AT, 1));
        assertEquals("fresh", fallen.claimDue("a", AT, 100).uuid(), "its margin has come");
        assertEquals("fresh", fallen.claimBetweenCells("a", AT, 100).uuid());
    }

    @Test
    void oneThatReportedNoLifetimeIsDueTheServersDespawnAfterItWasFirstSeen() {
        fell(new Cell(30, 65, 0), scaffolding("old", 30.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        long due = DropView.VANILLA_DESPAWN - Fallen.DESPAWN_MARGIN;
        fallen.look(due - 1);
        assertNull(fallen.claimBetweenCells("a", AT, due - 1));
        fallen.look(due);
        assertEquals("old", fallen.claimBetweenCells("a", AT, due).uuid());
    }

    @Test
    void aBodyWithNothingElseToDoGoesForTheNearestWhereverItLies() {
        fell(new Cell(20, 65, 0), scaffolding("far", 20.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        fell(new Cell(12, 65, 0), scaffolding("nearer", 12.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        assertEquals("nearer", fallen.claim("a", AT, 1).uuid());
        assertEquals("far", fallen.claim("b", AT, 1).uuid(), "one body goes for each");
        assertNull(fallen.claimBetweenCells("c", AT, 1));
    }

    @Test
    void whatFellToAnotherFloorStaysThere() {
        fell(new Cell(3, 65, 0), scaffolding("below", 3.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        fallen.onItsFloor(() -> true, () -> true);
        assertNull(fallen.claim("a", Puppet.at(new Cell(0, 80, 0)), 1));
        assertEquals("below", fallen.claim("a", Puppet.at(new Cell(0, 70, 0)), 1).uuid());
    }

    /** Live tower, January 1: its scaffolds came down, and ten bots climbed up to 150 blocks after each single one. */
    @Test
    void scaffoldsAloneStayBelowWhileTheLastOfThemComeDown() {
        fell(new Cell(3, 65, 0), scaffolding("below", 3.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        fallen.onItsFloor(() -> false, () -> true);
        assertNull(fallen.claim("a", Puppet.at(new Cell(0, 80, 0)), 1));
        fallen.onItsFloor(() -> false, () -> false);
        assertEquals("below", fallen.claim("a", Puppet.at(new Cell(0, 80, 0)), 1).uuid());
    }

    /** A tenth of the live tower's server went into searches for a way to scaffolds that had fallen where none leads (January 1). */
    @Test
    void whatLiesWhereNoWayIsKnownToLeadIsLeftThere() {
        fell(new Cell(3, 65, 0), scaffolding("ledge", 3.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        fallen.reached((from, to) -> false);
        fallen.look(200); // nothing more comes of the block that gave it
        assertFalse(fallen.scaffoldsRound(AT.cell(), 200), "and nobody waits for it");
        assertNull(fallen.claim("a", AT, 1));
        assertNull(fallen.claimBetweenCells("a", AT, 1));
        fallen.reached((from, to) -> from.equals(AT.cell()));
        assertEquals("ledge", fallen.claim("a", AT, 1).uuid());
    }

    @Test
    void nobodyGoesIntoAHoleInTheFloorForAnItem() {
        Cell hole = new Cell(3, 65, 0);
        fell(hole, scaffolding("inside", 3.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        fallen.notInto(c -> true);
        assertNull(fallen.claim("a", AT, 1), "no place beside it");
        fallen.notInto(hole::equals);
        assertEquals("inside", fallen.claim("a", AT, 1).uuid());
        assertFalse(fallen.stands(there.getFirst()).contains(hole));
        assertTrue(fallen.goneFor(hole));
        assertFalse(fallen.goneFor(new Cell(9, 65, 0)));
    }

    /** With ten bodies at work something lies somewhere at any time, and no idle tower came down for another one (live tower, December 30). */
    @Test
    void onlyScaffoldingCloseByIsWaitedFor() {
        Cell feet = new Cell(0, 65, 0);
        assertFalse(fallen.scaffoldsRound(feet, 0));
        fell(new Cell(50, 65, 0), scaffolding("far", 50.5, 65, 0.5, Drop.UNKNOWN_LIFETIME), 0);
        assertTrue(fallen.open(1));
        assertFalse(fallen.scaffoldsRound(feet, 1), "at the other end of the site");
        assertFalse(fallen.scaffoldsRound(new Cell(50, 80, 0), 1), "two floors down");
        assertTrue(fallen.scaffoldsRound(new Cell(40, 66, 0), 1));
    }

    /** Ten bots of the live dome went for a piece of each block of dirt that turned green in the hole they dug (December 31). */
    @Test
    void grassThatSpreadsIsNoBrokenBlock() {
        Drop dirt = new Drop("dirt", "minecraft:dirt", 1, 1.5, 65, 0.5, true, Drop.UNKNOWN_LIFETIME);
        Fallen all = new Fallen((x, y, z, r) -> List.of(dirt), null, state -> List.of("minecraft:dirt"));
        all.changed(new Cell(1, 64, 0), "minecraft:dirt", "minecraft:grass_block[snowy=false]", 0);
        all.look(0);
        assertNull(all.claim("a", AT, 1));
        all.changed(new Cell(1, 64, 0), "minecraft:grass_block[snowy=false]", BlockState.AIR, 1);
        all.look(1);
        assertEquals("dirt", all.claim("a", AT, 2).uuid(), "broken it gives one");
    }
}
