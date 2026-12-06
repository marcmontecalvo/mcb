package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a hand opens on the way: wooden doors, gates and trapdoors read as open passages, iron ones stay shut. */
class HandOpenedTest {
    private static final List<List<Double>> FULL = List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0));
    private static final List<List<Double>> TOP = List.of(List.of(0.0, 13 / 16.0, 0.0, 1.0, 1.0, 1.0));

    private static Map<String, Object> cell(String block, String half, String open) {
        return Map.of("block", block, "collision_boxes", "top".equals(half) ? TOP : FULL,
            "properties", Map.of("half", half, "open", open, "facing", "north"));
    }

    @Test
    void woodenTrapdoorsDoorsAndGatesOpenByHandIronDoesNot() {
        for (String b : List.of("minecraft:oak_trapdoor", "minecraft:crimson_trapdoor", "minecraft:oak_door",
            "minecraft:oak_fence_gate", "minecraft:copper_trapdoor")) {
            assertTrue(HandOpened.opensByHand(b), b);
        }
        assertFalse(HandOpened.opensByHand("minecraft:iron_trapdoor"));
        assertFalse(HandOpened.opensByHand("minecraft:iron_door"));
        assertFalse(HandOpened.opensByHand("minecraft:stone"));
    }

    @Test
    void aClosedWoodenTrapdoorAtTheTopOfItsCellReadsAsTheOpenSlabOnItsWall() {
        Map<String, Object> open = HandOpened.opened(cell("minecraft:oak_trapdoor", "top", "false"));
        assertEquals(List.of(List.of(0.0, 0.0, 1 - 3 / 16.0, 1.0, 1.0, 1.0)), open.get("collision_boxes"));
    }

    @Test
    void anIronTrapdoorAnOpenOneAndAFloorHatchKeepTheirShape() {
        Map<String, Object> iron = cell("minecraft:iron_trapdoor", "top", "false");
        assertSame(iron, HandOpened.opened(iron));
        Map<String, Object> already = cell("minecraft:oak_trapdoor", "top", "true");
        assertSame(already, HandOpened.opened(already));
        Map<String, Object> floor = cell("minecraft:oak_trapdoor", "bottom", "false");
        assertSame(floor, HandOpened.opened(floor), "a hatch in the floor is walked over shut");
    }

    @Test
    void aDoorOrGateReadsAsEmptyAndIronStays() {
        assertEquals(List.of(), HandOpened.opened(cell("minecraft:oak_door", "lower", "false")).get("collision_boxes"));
        assertEquals(List.of(), HandOpened.opened(cell("minecraft:oak_fence_gate", "lower", "false")).get("collision_boxes"));
        Map<String, Object> iron = cell("minecraft:iron_door", "lower", "false");
        assertSame(iron, HandOpened.opened(iron));
    }

    @Test
    void aBodyPassesTheTopTrapdoorOnlyOnceItReadsAsOpen() {
        Map<String, Object> shut = cell("minecraft:oak_trapdoor", "top", "false");
        Map<String, Object> floor = Map.of("block", "minecraft:stone", "collision_boxes", FULL);
        Map<String, Object> air = Map.of("block", "minecraft:air", "collision_boxes", List.of());
        RouteGeometry.Reader raw = (x, y, z) -> y == -1 ? floor : y == 0 ? shut : air;
        RouteGeometry.Reader hand = (x, y, z) -> HandOpened.opened(raw.cell(x, y, z));
        var at = new RouteMotor.Point(0, 0, 0);
        assertFalse(new RouteGeometry(raw).standable(at), "a closed hatch over the feet is in the way");
        assertTrue(new RouteGeometry(hand).standable(at));
    }

    @Test
    void aDoorTheBodyOpenedIsClosedBehindItOnceItIsThroughAndOut() {
        // a player shuts the door behind them: in the doorway it stays open, out of it it is shut
        assertEquals(HandOpened.Behind.IN_DOORWAY, HandOpened.behind(true, true, false, 0.5));
        assertEquals(HandOpened.Behind.CLOSE, HandOpened.behind(true, false, true, 1.0));
    }

    @Test
    void aDoorOpenedButNotYetWalkedThroughWaitsWhileTheBodyIsNearAndClosesOnceItHasGoneBy() {
        assertEquals(HandOpened.Behind.WAIT, HandOpened.behind(true, false, false, HandOpened.PASSED_BY));
        assertEquals(HandOpened.Behind.CLOSE, HandOpened.behind(true, false, false, HandOpened.PASSED_BY + 0.1));
    }

    @Test
    void aDoorAlreadyShutOrBrokenIsForgotten() {
        assertEquals(HandOpened.Behind.FORGET, HandOpened.behind(false, true, true, 0.0));
    }
}
