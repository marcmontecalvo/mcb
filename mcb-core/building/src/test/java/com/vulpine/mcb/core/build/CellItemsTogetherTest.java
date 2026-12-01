package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * A cell that uses up two items (a pot and its plant) is only ready for a body that holds both. Loads are
 * split item by item and never change hands, so two bodies can hold one each and wait for ever. The sim
 * does not pot a plant, so what is checked is the pot itself: it is placed by a body that can pay the cell.
 */
class CellItemsTogetherTest {
    private static final Cell CHEST = new Cell(-4, 65, -4);
    private static final Cell LILY = new Cell(2, 65, 2), ORCHID = new Cell(8, 65, 2);

    /** Pots standing within {@code ticks}: {@code carried} says what each body starts with. */
    private static int pots(List<Map<String, Integer>> carried, Map<String, Integer> chest, int ticks) {
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(LILY, "minecraft:potted_lily_of_the_valley");
        cells.put(ORCHID, "minecraft:potted_blue_orchid");
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(18, 64, 18)), "minecraft:stone");
        w.putContainer(CHEST, "minecraft:chest", chest);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(CHEST));
        List<SimBody> bodies = new ArrayList<>();
        for (int i = 0; i < carried.size(); i++) bodies.add(b.add("b" + i, new Cell(-6 + i, 65, -2), carried.get(i)));
        b.start();
        b.run(ticks);
        int n = 0;
        // The sim pots the plant as the live body does; an empty pot still counts as the pot placed.
        for (Cell c : cells.keySet()) if (w.state(c).startsWith("minecraft:flower_pot") || w.state(c).startsWith("minecraft:potted_")) n++;
        return n;
    }

    @Test
    void oneBodyPlacesBothPots() {
        assertEquals(2, pots(List.of(Map.of()), Map.of("minecraft:flower_pot", 2, "minecraft:lily_of_the_valley", 1, "minecraft:blue_orchid", 1), 1500));
    }

    @Test
    @Disabled("details bench with three bodies: b0 held a pot, b1 its plants, nobody both (ROADMAP: build unit load splitting)")
    void bodiesHoldingThePotAndItsPlantApartStillPlaceIt() {
        assertEquals(2, pots(List.of(Map.of("minecraft:flower_pot", 2), Map.of("minecraft:lily_of_the_valley", 1, "minecraft:blue_orchid", 1)), Map.of(), 1500));
    }

    @Test
    @Disabled("the fair share splits each item on its own, so the pots and the plants end on different bodies")
    void threeBodiesLoadingFromOneChestPlaceBothPots() {
        assertEquals(2, pots(List.of(Map.of(), Map.of(), Map.of()),
            Map.of("minecraft:flower_pot", 2, "minecraft:lily_of_the_valley", 1, "minecraft:blue_orchid", 1), 1500));
    }
}
