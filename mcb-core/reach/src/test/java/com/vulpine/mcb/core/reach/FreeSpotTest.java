package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** gather_runner.free_spot: where a station goes. */
class FreeSpotTest {
    private static final Cell CENTER = new Cell(0, 64, 0);
    private static final Cell FEET = new Cell(9, 64, 9);
    private static final Optional<Cell> WEST = Optional.of(new Cell(-1, 64, 0));

    private static MemoryWorld flat() {
        return new MemoryWorld().fill(new Box(new Cell(-6, 63, -6), new Cell(6, 63, 6)), "minecraft:stone");
    }

    private static Optional<Cell> near(MemoryWorld w, Set<Cell> taken) {
        return FreeSpot.near(ReachFixtures.world(w), CENTER, FEET, taken);
    }

    @Test
    void theCentreItselfWhenFree() {
        assertEquals(Optional.of(CENTER), near(flat(), Set.of()));
    }

    @Test
    void takenAndTheBodysFeetAreSkippedThenManhattanThenDxThenDz() {
        assertEquals(WEST, near(flat(), Set.of(CENTER)));
        assertEquals(Optional.of(new Cell(0, 64, -1)), near(flat(), Set.of(CENTER, new Cell(-1, 64, 0))));
        assertEquals(WEST, FreeSpot.near(ReachFixtures.world(flat()), CENTER, CENTER, Set.of()));
    }

    @Test
    void aCellMustBeAir() {
        assertEquals(WEST, near(flat().set(CENTER, "minecraft:stone"), Set.of()));
        assertEquals(Optional.of(CENTER), near(flat().set(CENTER, "minecraft:cave_air"), Set.of()));
    }

    @Test
    void anUnknownCellIsNotAnOffer() {
        assertEquals(WEST, near(flat().unload(CENTER), Set.of()));
    }

    @Test
    void theCellBelowMustHaveAFaceToClick() {
        var below = new Cell(0, 63, 0);
        assertEquals(WEST, near(flat().set(below, "minecraft:air"), Set.of()));
        // run 20261117T030711461347Z chose the air over a red tulip: no stance sees a face there
        assertEquals(WEST, near(flat().set(below, "minecraft:poppy"), Set.of()));
        assertEquals(WEST, near(flat().set(below, "minecraft:short_grass"), Set.of()));
        assertEquals(WEST, near(flat().unload(below), Set.of()));
    }

    @Test
    void aChestShulkerOrEnderChestBelowKeepsItsLidClear() {
        // run 20261117T013027902540Z put the crafting table on the supply chest: cannot_open ever after
        for (String lid : new String[] {
            "minecraft:chest[facing=north,type=single,waterlogged=false]",
            "minecraft:trapped_chest[facing=north,type=single,waterlogged=false]",
            "minecraft:ender_chest[facing=north,waterlogged=false]",
            "minecraft:red_shulker_box[facing=up]"}) {
            assertEquals(WEST, near(flat().set(new Cell(0, 63, 0), lid), Set.of()), lid);
        }
    }

    @Test
    void headRoomIsRequired() {
        assertEquals(WEST, near(flat().set(new Cell(0, 65, 0), "minecraft:stone"), Set.of()));
        assertEquals(WEST, near(flat().unload(new Cell(0, 65, 0)), Set.of()));
    }

    @Test
    void scaffoldingIsAFaceToClick() {
        var w = flat().set(new Cell(0, 63, 0), "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        assertEquals(Optional.of(CENTER), near(w, Set.of()));
    }

    @Test
    void onceNothingWithinTwoWorksWhateverIsNearestRoundAboutIsTaken() {
        assertEquals(Optional.empty(), near(new MemoryWorld(), Set.of()));
        var every = new HashSet<Cell>();
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) every.add(CENTER.offset(dx, 0, dz));
        assertEquals(Optional.of(new Cell(-3, 64, 0)), near(flat(), every));
    }

    @Test
    void onAHillsideTheSpotIsUpOrDown() {
        var w = new MemoryWorld();
        for (int x = -6; x <= 6; x++) w.fill(new Box(new Cell(x, 55, 0), new Cell(x, 63 + x, 0)), "minecraft:stone");
        w.set(CENTER.offset(0, -1, 0), "minecraft:chest[facing=north,type=single,waterlogged=false]");
        assertEquals(Optional.empty(), FreeSpot.level(ReachFixtures.world(w), CENTER, FEET, Set.of()));
        assertEquals(Optional.of(new Cell(-1, 63, 0)), near(w, Set.of()));
    }
}
