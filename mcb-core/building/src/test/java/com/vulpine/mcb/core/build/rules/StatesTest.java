package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** Branches of the state rules the goldens do not reach. */
class StatesTest {
    private static final BlockFacts FACTS = Facts.vanilla();

    @Test
    void parseIsInterned() {
        assertSame(States.parse("minecraft:oak_slab[type=top]"), States.parse("minecraft:oak_slab[type=top]"));
    }

    @Test
    void unloadedAndEmptyAreNeverAnything() {
        assertFalse(States.isWet(null));
        assertFalse(States.isWet(""));
        assertTrue(States.isWet("minecraft:kelp"));
        assertTrue(States.isWet("minecraft:oak_stairs[waterlogged=true]"));
        assertFalse(States.isSolid(null, FACTS));
        assertFalse(States.sturdyUp(null, FACTS));
        assertFalse(States.isScaffolding(null));
        assertEquals(Verdict.UNKNOWN, States.classify("minecraft:stone", null, false));
    }

    @Test
    void sturdyUpByShape() {
        assertTrue(States.sturdyUp("minecraft:scaffolding[distance=0]", FACTS));
        assertFalse(States.sturdyUp("minecraft:oak_leaves[distance=1]", FACTS));
        assertTrue(States.sturdyUp("minecraft:oak_slab[type=top]", FACTS));
        assertTrue(States.sturdyUp("minecraft:oak_slab[type=double]", FACTS));
        assertFalse(States.sturdyUp("minecraft:oak_slab[type=bottom]", FACTS));
        assertTrue(States.sturdyUp("minecraft:oak_stairs[half=top]", FACTS));
        assertFalse(States.sturdyUp("minecraft:oak_stairs[half=bottom]", FACTS));
        assertTrue(States.sturdyUp("minecraft:stone", FACTS));
    }

    @Test
    void supportCellsFollowTheKind() {
        Cell p = new Cell(5, 5, 5);
        var wallTorch = States.parse("minecraft:wall_torch[facing=east]");
        assertEquals(new Cell(4, 5, 5), States.supportCell("facing_opposite", wallTorch, p));
        assertEquals(new Cell(4, 5, 5), States.supportCell("any_face", wallTorch, p));
        assertEquals(new Cell(5, 4, 5), States.supportCell("any_face", States.parse("minecraft:oak_button[face=floor,facing=east]"), p));
        assertEquals(new Cell(5, 6, 5), States.supportCell("any_face", States.parse("minecraft:oak_button[face=ceiling]"), p));
        assertNull(States.supportCell("any_face", States.parse("minecraft:oak_button[face=wall]"), p));
        assertNull(States.supportCell("facing_opposite", States.parse("minecraft:stone"), p));
        assertNull(States.supportCell("unheard_of", wallTorch, p));
        assertEquals(new Cell(5, 6, 5), States.supportCell("above", wallTorch, p));
        assertEquals("above", States.supportKind(States.parse("minecraft:lantern[hanging=true]"), FACTS));
        assertEquals("below", States.supportKind(States.parse("minecraft:soul_lantern[hanging=false]"), FACTS));
    }

    @Test
    void classifyKeepExistingAndFluids() {
        assertEquals(Verdict.BREAK, States.classify("minecraft:air", "minecraft:stone", false));
        assertEquals(Verdict.OK, States.classify("minecraft:air", "minecraft:stone", true));
        assertEquals(Verdict.OK, States.classify("minecraft:air", "minecraft:water[level=0]", false));
        assertEquals(Verdict.OK, States.classify("minecraft:water[level=0]", "minecraft:water[level=5]", false));
        assertEquals(Verdict.PLACE, States.classify("minecraft:stone", "minecraft:short_grass", false));
        assertEquals(Verdict.PLACE, States.classify("minecraft:oak_slab[type=double]", "minecraft:oak_slab[type=top]", false));
        assertEquals(Verdict.BREAK, States.classify("minecraft:oak_slab[type=double]",
            "minecraft:oak_slab[type=top,waterlogged=true]", false));
    }

    @Test
    void upperDoorHalvesIgnoreOpenAndNeverUse() {
        String upper = "minecraft:oak_door[facing=east,half=upper,hinge=left,open=false]";
        assertEquals(Verdict.OK, States.classify(upper, "minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]", false));
        String lower = "minecraft:oak_door[facing=east,half=lower,hinge=left,open=false]";
        assertEquals(Verdict.USE, States.classify(lower, "minecraft:oak_door[facing=east,half=lower,hinge=left,open=true]", false));
        assertEquals("minecraft:oak_door[facing=east,half=lower,hinge=left,open=false]",
            States.placeState("minecraft:oak_door[facing=east,half=lower,hinge=left,open=true]"));
        assertEquals("minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]",
            States.placeState("minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]"));
        assertFalse(States.useItem(upper, "minecraft:oak_door[facing=east,half=upper,hinge=left,open=true]").fixes());
    }

    @Test
    void potsAndTools() {
        assertEquals(new UseFix(true, "minecraft:cactus"), States.useItem("minecraft:potted_cactus", Materials.POT));
        assertEquals("minecraft:flower_pot", States.placeState("minecraft:potted_cactus"));
        assertEquals(new UseFix(true, "#hoe"), States.useItem("minecraft:farmland[moisture=0]", "minecraft:grass_block[snowy=false]"));
        assertEquals("minecraft:dirt", States.placeState("minecraft:dirt_path"));
        assertEquals(UseFix.NO, States.useItem("minecraft:stone", "minecraft:dirt"));
    }

    @Test
    void ignoredAndStructureWords() {
        assertTrue(States.ignored("minecraft:oak_fence").contains("north"));
        assertTrue(States.ignoredFor("minecraft:oak_door[half=upper]").contains("open"));
        assertTrue(States.isGlazing("minecraft:iron_bars"));
        assertTrue(States.isStructure("minecraft:oak_planks"));
        assertFalse(States.isStructure("minecraft:oak_door[half=lower]"));
        assertFalse(States.isStructure("minecraft:air"));
    }

    @Test
    void clickFaceRejectsAnUnknownFace() {
        assertThrows(IllegalArgumentException.class, () -> ClickFace.gives("minecraft:stone", "sideways", 0));
        assertTrue(ClickFace.gives(null, "up", 0));
        assertTrue(ClickFace.gives("", "up", 0));
        assertFalse(ClickFace.gives("minecraft:oak_slab[type=top]", "north", 0.5), "the middle promises neither half");
    }

    @Test
    void gateOnAHandBuiltWorld() {
        MemoryWorld w = new MemoryWorld();
        w.set(new Cell(0, 0, 0), "minecraft:stone");
        assertNull(Gate.check(new Cell(0, 1, 0), "minecraft:stone", w, FACTS));
        assertEquals(GateReason.FLOATING, Gate.check(new Cell(0, 5, 0), "minecraft:stone", w, FACTS));
        assertEquals(GateReason.SUPPORT, Gate.check(new Cell(1, 0, 0), "minecraft:wall_torch[facing=west]", w, FACTS));
        w.unload(new Cell(0, 2, 0));
        assertEquals(GateReason.UNKNOWN, Gate.check(new Cell(0, 1, 0), "minecraft:stone", w, FACTS));
    }
}
