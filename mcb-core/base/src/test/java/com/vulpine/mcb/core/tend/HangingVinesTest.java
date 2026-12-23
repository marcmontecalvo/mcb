package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HangingVinesTest {
    private static final String EAST = "minecraft:vine[east=true,north=false,south=false,up=false,west=false]";

    @Test
    void theLengthThatHangsFreeIsLeftOut() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 0; y < 3; y++) {
            cells.put(new Cell(0, y, 0), EAST);
            cells.put(new Cell(1, y, 0), y == 2 ? "minecraft:stone" : y == 1 ? "minecraft:air" : "minecraft:water[level=0]");
        }
        Map<Cell, String> left = HangingVines.leaveOut(cells);
        assertEquals(cells.keySet(), left.keySet());
        assertEquals(List.of("minecraft:air[vine=true]", "minecraft:air[vine=true]", EAST),
            List.of(left.get(new Cell(0, 0, 0)), left.get(new Cell(0, 1, 0)), left.get(new Cell(0, 2, 0))));
        assertEquals(2, AmendedCells.changes(left).size());
        BlockState room = BlockState.parse(left.get(new Cell(0, 0, 0)));
        assertTrue(HangingVines.grewHere(room, BlockState.parse(EAST)) && !HangingVines.grewHere(room, BlockState.parse("minecraft:stone"))
            && !HangingVines.grewHere(BlockState.parse("minecraft:air"), BlockState.parse(EAST)));
    }

    @Test
    void oneAtTheEdgeMayHangOnWhatStandsBesideTheBuild() {
        Map<Cell, String> cells = Map.of(new Cell(0, 0, 0), EAST);
        assertSame(cells, HangingVines.leaveOut(cells));
    }
}
