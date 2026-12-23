package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OrdersTest {
    @Test
    void theMotorIsToldOfTheProtectedCellsTheStepWouldTouch() {
        Cell dug = new Cell(1, 64, 0), placed = new Cell(1, 63, 0), free = new Cell(1, 65, 0), far = new Cell(40, 64, 0);
        var edit = new RoutePlanner.Edit(new RoutePlanner.Node(0, 64, 0), new RoutePlanner.Node(1, 64, 0),
            List.of(new int[] {1, 64, 0}, new int[] {1, 65, 0}), List.of(new int[] {1, 63, 0}), "step", List.of());
        StepOrder order = Orders.step("s", edit, WalkRules.OPEN.withProtected(Set.of(dug, far)),
            Abilities.of(ReachFixtures.blocks(), Inventory.empty(36), Map.of()), Set.of(placed, new Cell(-9, 64, 0)));
        assertEquals(Set.of(dug, placed), order.rules().protectedCells());
        assertEquals(List.of(dug, free), order.breaks());
        assertEquals(List.of(placed), order.places());
    }
}
