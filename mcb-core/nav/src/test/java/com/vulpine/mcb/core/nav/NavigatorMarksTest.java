package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What a running walk publishes for the viewing aid: the stance it heads for and the block it will work on. */
class NavigatorMarksTest {
    private static final String STONE = "minecraft:stone", ORE = "minecraft:iron_ore";
    private static final Inventory PACK = new Inventory(Map.of("minecraft:iron_pickaxe", 1, "minecraft:cobblestone", 128), 30);

    private static NavRig reaching() {
        NavRig rig = NavRig.reaching();
        rig.body.inventory(PACK);
        rig.world.fill(new Box(new Cell(-10, 63, -10), new Cell(40, 63, 10)), STONE);
        return rig;
    }

    @Test
    void anIdleNavigatorPublishesNothing() {
        NavRig rig = reaching();
        assertEquals(Optional.empty(), rig.nav.stance());
        assertEquals(Optional.empty(), rig.nav.workBlock());
    }

    @Test
    void aNearWalkHeadsForItsCentreAndWorksOnNothing() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        Cell centre = new Cell(20, 64, 0);
        GoToAction walk = rig.goTo(Goal.near(centre, 1));
        rig.tick();
        assertEquals(Optional.of(centre), rig.nav.stance());
        assertEquals(Optional.empty(), rig.nav.workBlock());
        rig.run(walk, 600);
        assertEquals(Optional.empty(), rig.nav.stance(), "the walk is over");
    }

    @Test
    void aStandOnWalkHeadsForItsCell() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        assertEquals(Optional.of(new Cell(12, 64, 0)), rig.nav.stance());
        assertEquals(Optional.empty(), rig.nav.workBlock());
        rig.run(walk, 600);
    }

    @Test
    void aReachToBreakHeadsForAStandAndWorksOnTheBlock() {
        NavRig rig = reaching();
        Cell ore = new Cell(20, 65, 0);
        rig.block(20, 65, 0, ORE);
        GoToAction walk = rig.goTo(Goal.reachToBreak(ore));
        rig.tick();
        assertEquals(Optional.of(ore), rig.nav.workBlock());
        Cell stance = rig.nav.stance().orElseThrow();
        assertTrue(Math.abs(stance.x() - ore.x()) <= 5 && Math.abs(stance.z() - ore.z()) <= 5, "a stand near the ore: " + stance);
        rig.run(walk, 2000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(Optional.empty(), rig.nav.workBlock());
    }

    @Test
    void aReachToPlaceWorksOnTheCellItFills() {
        NavRig rig = reaching();
        Cell cell = new Cell(20, 64, 0);
        rig.goTo(Goal.reachToPlace(cell, "minecraft:cobblestone"));
        rig.tick();
        assertEquals(Optional.of(cell), rig.nav.workBlock());
        assertTrue(rig.nav.stance().isPresent());
    }

    @Test
    void aReachToBreakAnyWorksOnOneOfItsTargets() {
        NavRig rig = reaching();
        rig.block(20, 65, 0, ORE).block(23, 65, 2, ORE);
        var targets = Set.of(new Cell(20, 65, 0), new Cell(23, 65, 2));
        rig.goTo(Goal.reachToBreakAny(targets));
        rig.tick();
        assertTrue(targets.contains(rig.nav.workBlock().orElseThrow()), rig.nav.workBlock().toString());
        assertTrue(rig.nav.stance().isPresent());
    }

    @Test
    void aCancelledWalkPublishesNothing() {
        NavRig rig = reaching();
        rig.block(20, 65, 0, ORE);
        rig.goTo(Goal.reachToBreak(new Cell(20, 65, 0)));
        rig.tick();
        rig.nav.cancel();
        assertEquals(Optional.empty(), rig.nav.stance());
        assertEquals(Optional.empty(), rig.nav.workBlock());
    }
}
