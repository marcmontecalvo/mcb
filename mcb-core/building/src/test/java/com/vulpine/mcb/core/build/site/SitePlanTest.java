package com.vulpine.mcb.core.build.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Hand cases for the plan rules the goldens reach only through big worlds. */
class SitePlanTest {
    private static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    /** One stone block at y=64 over dirt ground at y=63; the site is that single column. */
    private static Template stone() {
        return Template.of("t", c(0, 64, 0), c(1, 1, 1), new LinkedHashMap<>(Map.of(c(0, 64, 0), "minecraft:stone")));
    }

    private static Map<Cell, String> ground() {
        Map<Cell, String> w = new HashMap<>();
        w.put(c(0, 63, 0), "minecraft:dirt");
        w.put(c(0, 64, 0), "minecraft:air");
        return w;
    }

    @Test
    void defaultMarginIsOne() {
        Site s = Site.of(stone());
        assertEquals(new Site(-1, 1, -1, 1, 63, 64, 1), s);
    }

    @Test
    void keptScaffoldingIsLeftAloneAndAnUnloadedCellIsReported() {
        Map<Cell, String> w = ground();
        w.put(c(0, 64, 0), "minecraft:scaffolding");
        Site site = new Site(0, 0, 0, 0, 63, 64, 0);
        SitePlan kept = SitePlan.plan(site, stone(), w::get, Set.of(), null, Set.of(c(0, 64, 0)));
        assertTrue(kept.breaks().isEmpty());
        w.remove(c(0, 64, 0));
        assertEquals(List.of(c(0, 64, 0)), SitePlan.plan(site, stone(), w::get, Set.of(), null, Set.of()).unknown());
    }

    @Test
    void scaffoldingStandingInTheGroundCellDoesNotHideTheHoleUnderIt() {
        Map<Cell, String> w = ground();
        w.put(c(0, 63, 0), "minecraft:scaffolding");
        w.put(c(0, 62, 0), "minecraft:water[level=0]");
        w.put(c(0, 61, 0), "minecraft:stone");
        SitePlan plan = SitePlan.plan(new Site(0, 0, 0, 0, 63, 64, 0), stone(), w::get, Set.of(), null, Set.of(c(0, 63, 0)));
        assertTrue(plan.breaks().isEmpty());
        assertEquals(List.of(c(0, 62, 0)), plan.fills()); // the scaffold cell itself waits for the cleanup
    }

    @Test
    void aStumpInTheGroundComesOutAndIsFilled() {
        Map<Cell, String> w = ground();
        w.put(c(0, 63, 0), "minecraft:oak_log");
        w.put(c(0, 62, 0), "minecraft:stone");
        SitePlan plan = SitePlan.plan(new Site(0, 0, 0, 0, 63, 64, 0), stone(), w::get, Set.of(), null, Set.of());
        assertEquals(List.of(c(0, 63, 0)), plan.breaks());
        assertTrue(plan.fills().isEmpty()); // an oak log is support by name; the stump is cut, then refilled by the sweep
    }

    @Test
    void aFlowerInTheGroundHoleIsAHoleNotSupport() {
        Map<Cell, String> w = ground();
        w.put(c(0, 63, 0), "minecraft:poppy");
        w.put(c(0, 62, 0), "minecraft:stone");
        SitePlan plan = SitePlan.plan(new Site(0, 0, 0, 0, 63, 64, 0), stone(), w::get, Set.of(), null, Set.of());
        assertEquals(List.of(c(0, 63, 0)), plan.fills());
    }

    @Test
    void housePlacesWhereFluidsAndContainersStayTheBuildersBusiness() {
        Site site = new Site(0, 0, 0, 0, 63, 64, 0);
        for (String s : List.of("minecraft:water", "minecraft:chest", "minecraft:bedrock")) {
            Map<Cell, String> w = ground();
            w.put(c(0, 64, 0), s);
            SitePlan plan = SitePlan.plan(site, stone(), w::get, Set.of(), null, Set.of());
            assertTrue(plan.breaks().isEmpty(), s);
            assertTrue(plan.blocked().isEmpty(), s);
        }
    }

    @Test
    void aDeferredFillHoldsItsColumnBottomUp() {
        Map<Cell, String> w = ground();
        w.put(c(0, 63, 0), "minecraft:air");
        w.put(c(0, 62, 0), "minecraft:air");
        w.put(c(0, 61, 0), "minecraft:stone");
        Site site = new Site(0, 0, 0, 0, 63, 64, 0);
        SitePlan round = RoundPlan.of(site, stone(), w::get, Set.of(), null, Set.of(c(0, 62, 0)), Set.of());
        assertEquals(List.of(), round.fills()); // 62 is deferred, 63 would bury it
        assertEquals(Set.of(c(0, 62, 0)), round.held());
        assertEquals(SitePlan.DEFERRED, round.blocked().get(c(0, 62, 0)));
    }

    @Test
    void theAreaIsEveryColumnFromJustAboveTheGroundToTheTop() {
        assertEquals(Set.of(c(0, 64, 0), c(0, 65, 0), c(1, 64, 0), c(1, 65, 0)), new Site(0, 1, 0, 0, 63, 65, 0).around(Set.of(c(0, 70, 0)), 1));
        assertEquals(Set.of(c(1, 64, 0), c(1, 65, 0)), new Site(0, 1, 0, 0, 63, 65, 0).around(Set.of(c(3, 70, 1)), 2));
    }
}
