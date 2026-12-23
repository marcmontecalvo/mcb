package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The work left, in the order it is done. */
class LayersTest {
    private static final Step PLACE = new Step(Step.Kind.PLACE, "minecraft:stone");
    private static final Step BREAK = new Step(Step.Kind.BREAK, null);
    private final Layers layers = new Layers(cell -> cell.y() == 100);

    @Test
    void breaksFromTheTopThenBlocksFromTheBottom() {
        layers.put(new Cell(0, 2, 0), PLACE);
        layers.put(new Cell(0, 1, 0), PLACE);
        layers.put(new Cell(0, 5, 0), BREAK);
        layers.put(new Cell(0, 9, 0), BREAK);
        assertEquals(List.of(Set.of(new Cell(0, 9, 0)), Set.of(new Cell(0, 5, 0)), Set.of(new Cell(0, 1, 0)),
                Set.of(new Cell(0, 2, 0))), List.copyOf(layers.inOrder().values()));
    }

    @Test
    void whatComesLastIsAfterTheHighestLayer() {
        Cell last = new Cell(0, 100, 0);
        layers.put(last, PLACE);
        layers.put(new Cell(0, 200, 0), PLACE);
        assertEquals(Set.of(last), layers.inOrder().lastEntry().getValue());
    }

    @Test
    void eachPlotHasLayersOfItsOwn() {
        Cell here = new Cell(15, 1, -1);
        Cell above = new Cell(0, 2, -16);
        Cell next = new Cell(16, 1, -1);
        for (Cell cell : List.of(above, here, next)) {
            layers.put(cell, PLACE);
        }
        Layers.Plot plot = Layers.Plot.of(here);
        assertEquals(new Layers.Plot(0, -1), plot);
        assertEquals(0.5, plot.from(new Cell(8, 70, -8)), .3);
        assertEquals(Set.of(plot, new Layers.Plot(1, -1)), layers.plots());
        assertEquals(List.of(Set.of(here), Set.of(above)), List.copyOf(layers.inOrder(plot).values()));
        layers.remove(next);
        assertEquals(Set.of(plot), layers.plots());
        assertTrue(layers.inOrder(new Layers.Plot(1, -1)).isEmpty());
    }

    @Test
    void aCellWhoseStepChangesMovesAndOneThatIsDoneGoes() {
        Cell cell = new Cell(0, 1, 0);
        layers.put(cell, BREAK);
        layers.put(cell, PLACE);
        assertEquals(1, layers.size());
        assertEquals(1, layers.inOrder().size());
        assertEquals(PLACE, layers.get(cell));
        layers.remove(cell);
        assertNull(layers.get(cell));
        assertTrue(layers.isEmpty());
        assertTrue(layers.inOrder().isEmpty());
        layers.remove(cell);
        assertFalse(layers.containsKey(cell));
    }
}
