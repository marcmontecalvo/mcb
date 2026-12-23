package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BoxSlotsTest {
    @Test
    void joinedChestsOpenAsOneBoxOfTwiceTheSlots() {
        assertEquals(27, BoxSlots.of("minecraft:chest"));
        assertEquals(27, BoxSlots.of("minecraft:chest[facing=north,type=single,waterlogged=false]"));
        assertEquals(54, BoxSlots.of("minecraft:chest[facing=north,type=left]"));
        assertEquals(54, BoxSlots.of("minecraft:trapped_chest[type=right]"));
        assertEquals(27, BoxSlots.of("minecraft:barrel[facing=up]"));
        assertEquals(27, BoxSlots.of("minecraft:red_shulker_box"));
        assertEquals(0, BoxSlots.of("minecraft:stone"));
        assertEquals(0, BoxSlots.of(null));
    }

    @Test
    void anyBlockAHandFillsHasItsOwnSlots() {
        assertEquals(27, BoxSlots.inside("minecraft:chest[facing=north,type=left]")); // its half of the two
        assertEquals(27, BoxSlots.inside("minecraft:barrel[facing=up]"));
        assertEquals(9, BoxSlots.inside("minecraft:dropper[facing=up,triggered=false]"));
        assertEquals(6, BoxSlots.inside("minecraft:chiseled_bookshelf[facing=north]"));
        assertEquals(5, BoxSlots.inside("minecraft:hopper"));
        assertEquals(3, BoxSlots.inside("minecraft:smoker"));
        assertEquals(3, BoxSlots.inside("minecraft:oak_shelf[facing=north]"));
        assertEquals(1, BoxSlots.inside("minecraft:lectern"));
        assertEquals(0, BoxSlots.inside("minecraft:bookshelf"));
        assertEquals(0, BoxSlots.inside(null));
    }

    @Test
    void theOtherHalfHasItsPlaceBeforeItStands() {
        Cell at = new Cell(0, 64, 0);
        assertEquals(Optional.of(at.offset(-1, 0, 0)), BoxSlots.partnerCell(at, "minecraft:chest[facing=south,type=left]"));
        assertEquals(Optional.of(at.offset(1, 0, 0)), BoxSlots.partnerCell(at, "minecraft:trapped_chest[facing=south,type=right]"));
        for (String none : new String[] {"minecraft:chest[facing=south,type=single]", "minecraft:chest[type=left]", "minecraft:barrel[facing=up]",
            "minecraft:oak_slab[type=top]"}) {
            assertEquals(Optional.empty(), BoxSlots.partnerCell(at, none), none);
        }
    }

    @Test
    void otherHalfIsWhereTheChestJoinsAndOnlyWhenThatHalfAnswers() {
        Cell at = new Cell(0, 64, 0);
        Map<Cell, String> world = new HashMap<>();
        // Facing north, the left half joins to the east (clockwise), the right half to the west.
        world.put(at, "minecraft:chest[facing=north,type=left]");
        world.put(at.offset(1, 0, 0), "minecraft:chest[facing=north,type=right]");
        assertEquals(Optional.of(at.offset(1, 0, 0)), BoxSlots.otherHalf(at, world::get));
        assertEquals(Optional.of(at), BoxSlots.otherHalf(at.offset(1, 0, 0), world::get));

        world.put(at, "minecraft:trapped_chest[facing=east,type=left]");
        world.put(at.offset(0, 0, 1), "minecraft:trapped_chest[facing=east,type=right]");
        assertEquals(Optional.of(at.offset(0, 0, 1)), BoxSlots.otherHalf(at, world::get));
        world.put(at, "minecraft:chest[facing=south,type=right]");
        world.put(at.offset(1, 0, 0), "minecraft:chest[facing=south,type=left]");
        assertEquals(Optional.of(at.offset(1, 0, 0)), BoxSlots.otherHalf(at, world::get));
        world.put(at, "minecraft:chest[facing=west,type=left]");
        world.put(at.offset(0, 0, -1), "minecraft:chest[facing=west,type=right]");
        assertEquals(Optional.of(at.offset(0, 0, -1)), BoxSlots.otherHalf(at, world::get));

        // A half whose neighbour is not its partner (broken, another kind, unloaded) stands alone.
        world.put(at.offset(0, 0, -1), "minecraft:trapped_chest[facing=west,type=right]");
        assertEquals(Optional.empty(), BoxSlots.otherHalf(at, world::get));
        world.put(at.offset(0, 0, -1), "minecraft:chest[facing=west,type=left]");
        assertEquals(Optional.empty(), BoxSlots.otherHalf(at, world::get));
        world.remove(at.offset(0, 0, -1));
        assertEquals(Optional.empty(), BoxSlots.otherHalf(at, world::get));
        world.put(at, "minecraft:chest[facing=north,type=single]");
        assertEquals(Optional.empty(), BoxSlots.otherHalf(at, world::get));
        world.put(at, "minecraft:barrel[facing=up]");
        assertEquals(Optional.empty(), BoxSlots.otherHalf(at, world::get));
        world.put(at, "minecraft:chest[type=left]");
        assertEquals(Optional.empty(), BoxSlots.otherHalf(at, world::get));
        assertEquals(Optional.empty(), BoxSlots.otherHalf(at, c -> null));
    }
}
