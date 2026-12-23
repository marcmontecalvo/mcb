package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.BuildTask.Kind;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The order a worker takes the tasks it can do from where it stands: what it was just placing changes the order. */
class LocalOrderTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String STONE = "minecraft:stone";

    static BuildTask place(Cell c, String item, int rank) {
        return new BuildTask(Kind.PLACE, c, item, item, Map.of(item, 1), null, false, rank, true, false, false, false);
    }

    static BuildTask breakAt(Cell c, int rank) {
        return new BuildTask(Kind.BREAK, c, null, null, Map.of(), null, false, rank, false, false, false, false);
    }

    static List<Cell> sorted(List<BuildTask> tasks, Cell last, String lastItem) {
        List<BuildTask> copy = new ArrayList<>(tasks);
        copy.sort(LocalOrder.order(c -> null, last, lastItem));
        return copy.stream().map(BuildTask::cell).toList();
    }

    @Test
    void theItemJustPlacedGoesFirstAmongCellsOfOneLayer() {
        BuildTask plank = place(new Cell(0, 65, 0), PLANKS, 0), stone = place(new Cell(1, 65, 0), STONE, 1);
        assertEquals(List.of(plank.cell(), stone.cell()), sorted(List.of(stone, plank), null, null), "no last item: base rank");
        assertEquals(List.of(stone.cell(), plank.cell()), sorted(List.of(plank, stone), null, STONE), "the stone it holds in hand first");
        assertEquals(List.of(plank.cell(), stone.cell()), sorted(List.of(stone, plank), null, PLANKS));
    }

    @Test
    void theNearerCellToTheLastOneComesNextWhenItemsAreAlike() {
        BuildTask far = place(new Cell(5, 65, 0), PLANKS, 0), near = place(new Cell(1, 65, 0), PLANKS, 1);
        assertEquals(List.of(near.cell(), far.cell()), sorted(List.of(far, near), new Cell(0, 65, 0), PLANKS));
        assertEquals(List.of(far.cell(), near.cell()), sorted(List.of(near, far), null, PLANKS), "no last cell: base rank");
    }

    @Test
    void layerBeatsItemAndBreaksBeatPlaces() {
        BuildTask high = place(new Cell(0, 66, 0), STONE, 0), low = place(new Cell(3, 65, 0), PLANKS, 1);
        BuildTask brk = breakAt(new Cell(9, 70, 9), 2);
        assertEquals(List.of(brk.cell(), low.cell(), high.cell()), sorted(List.of(high, low, brk), null, STONE),
            "a break first, then the lower layer although the other item is in hand");
    }

    @Test
    void topDownBreaksOrderHighestFirstWhilePlacesStayBottomUp() {
        BuildTask lowBreak = breakAt(new Cell(0, 65, 0), 0), highBreak = breakAt(new Cell(0, 67, 0), 1);
        BuildTask lowPlace = place(new Cell(1, 65, 0), PLANKS, 2), highPlace = place(new Cell(1, 66, 0), PLANKS, 3);
        List<BuildTask> topDown = new ArrayList<>(List.of(lowBreak, highBreak, highPlace, lowPlace));
        topDown.sort(LocalOrder.order(c -> null, null, null, true));
        assertEquals(List.of(highBreak.cell(), lowBreak.cell(), lowPlace.cell(), highPlace.cell()),
            topDown.stream().map(BuildTask::cell).toList());

        List<BuildTask> bottomUp = new ArrayList<>(List.of(highBreak, lowBreak, highPlace, lowPlace));
        bottomUp.sort(LocalOrder.order(c -> null, null, null, false));
        assertEquals(List.of(lowBreak.cell(), highBreak.cell(), lowPlace.cell(), highPlace.cell()),
            bottomUp.stream().map(BuildTask::cell).toList());
    }
}
