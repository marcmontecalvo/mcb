package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Ore a body comes by that nobody asked for: it is taken along, as a player takes it. */
class GrabOreTest {
    private static final String COAL = "minecraft:coal", RAW_IRON = "minecraft:raw_iron", RAW_COPPER = "minecraft:raw_copper";
    private static final String COAL_ORE = "minecraft:coal_ore", IRON_ORE = "minecraft:iron_ore", COPPER_ORE = "minecraft:copper_ore";
    private static final String STONE_PICKAXE = "minecraft:stone_pickaxe", IRON_PICKAXE = "minecraft:iron_pickaxe";
    private static final int G = Wilds.GROUND;

    private static Wilds start(Wilds wilds, Map<String, Object> want, Map<String, Object> more) {
        var payload = new LinkedHashMap<String, Object>(Map.of("want", want, "starter_tools", false));
        payload.putAll(more);
        return wilds.start(payload);
    }

    private static List<Map<String, Object>> grabs(Wilds wilds) {
        return wilds.sim.hub().events(0).stream().filter(e -> e.type().equals("job_ore_grabbed")).map(e -> e.data()).toList();
    }

    /** Coal twelve blocks east; iron beside the way there, copper beside the coal, more iron a long way off. */
    private static Wilds passing() {
        var wilds = new Wilds();
        wilds.fill(12, G, 0, 14, G, 0, COAL_ORE);
        wilds.fill(6, G, 4, 7, G, 4, IRON_ORE);
        wilds.fill(13, G, -5, 14, G, -5, COPPER_ORE);
        wilds.fill(0, G, -30, 2, G, -30, IRON_ORE);
        return wilds;
    }

    @Test
    void oreOnTheWayIsGrabbed() {
        var wilds = passing();
        wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 3), Map.of()).run(4000).print("ore on the way").done();
        assertEquals(3, wilds.left(IRON_ORE), wilds::report);
        assertEquals("minecraft:iron_ore", wilds.at(0, G, -30));
        assertEquals(0, wilds.left(COPPER_ORE), wilds::report);
        assertEquals(2, wilds.held(RAW_IRON), wilds::report);
        assertTrue(wilds.held(RAW_COPPER) >= 4, wilds::report);
        var told = grabs(wilds);
        assertEquals(2, told.size(), told::toString);
        for (var grab : told) {
            assertEquals("a", grab.get("body"));
            assertTrue(String.valueOf(grab.get("deposit")).startsWith("vein:" + grab.get("item") + "@"), grab::toString);
            assertEquals(wilds.held((String) grab.get("item")), grab.get("count"));
        }
        @SuppressWarnings("unchecked") var have = (Map<String, Object>) wilds.state().get("have");
        assertEquals(java.util.Set.of(COAL), have.keySet(), "what is grabbed is no want");
    }

    @Test
    void turnedOffItIsLeft() {
        var wilds = passing();
        wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 3), Map.of("grab_ores", false)).run(4000).done();
        assertEquals(5, wilds.left(IRON_ORE), wilds::report);
        assertEquals(2, wilds.left(COPPER_ORE), wilds::report);
        assertEquals(List.of(), grabs(wilds));
    }

    /** Each vein lies beside the one before, and all but the first a good way from where the body was going. */
    @Test
    void oneVeinDoesNotLeadItOnToTheNext() {
        var wilds = new Wilds();
        wilds.fill(12, G, 0, 14, G, 0, COAL_ORE);
        wilds.fill(6, G, 5, 7, G, 5, IRON_ORE);
        wilds.fill(6, G, 12, 7, G, 12, COPPER_ORE);
        wilds.fill(6, G, 19, 7, G, 19, IRON_ORE);
        wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 3), Map.of()).run(4000).print("a row of veins").done();
        assertEquals(2, wilds.left(IRON_ORE), wilds::report);
        assertEquals(2, wilds.left(COPPER_ORE), wilds::report);
        assertEquals(1, grabs(wilds).size(), wilds::report);
    }

    /** One block of coal is all there is to do, so the other body waits for it: it is brought first. */
    @Test
    void oreIsNotGrabbedWhileAnotherWaitsForTheRestOfTheOrder() {
        var wilds = new Wilds();
        wilds.put(18, G, 0, COAL_ORE);
        var a = wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        wilds.body("b", -6, 0, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 1), Map.of("explore_cap", 0)).until(
            () -> wilds.sim.hub().events(0).stream().anyMatch(e -> e.type().equals("job_wait") && "b".equals(e.data().get("body"))), 200);
        // Its coal goes, so it is at a clean point beside iron, with other coal further on.
        int x = a.pose().cell().x() + 3;
        assertTrue(x < 14, "still on its way");
        wilds.fill(x, G, 5, x + 1, G, 5, IRON_ORE).put(18, G, 0, "minecraft:air").put(22, G, 0, COAL_ORE);
        wilds.run(4000).print("one waits").done();
        assertEquals(Wilds.c(22, G, 0), wilds.broken.get("a").getFirst(), wilds.broken::toString);
    }

    /** Nobody sees what lies in the rock. */
    @Test
    void oreWithNoFaceOpenIsNotKnownOf() {
        var wilds = new Wilds();
        wilds.fill(12, G, 0, 14, G, 0, COAL_ORE);
        wilds.fill(11, G - 3, 2, 12, G - 3, 2, IRON_ORE);
        wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 3), Map.of()).run(4000).done();
        assertEquals(2, wilds.left(IRON_ORE), wilds::report);
    }

    /** A hand and a wooden pickaxe get nothing out of iron ore. */
    @Test
    void oreNoToolIsHeldForIsLeft() {
        var wilds = passing();
        wilds.body("a", 0, 0, "minecraft:wooden_pickaxe", 1);
        start(wilds, Map.of(COAL, 3), Map.of()).run(4000).done();
        assertEquals(5, wilds.left(IRON_ORE), wilds::report);
        assertEquals(List.of(), grabs(wilds));
    }

    /** The vein of the job is begun and more than is wanted: the grab comes in between and the vein is finished all the same. */
    @Test
    void theVeinBegunIsGoneBackToAndFinished() {
        var wilds = new Wilds();
        wilds.fill(10, G, 0, 21, G, 0, COAL_ORE);
        wilds.fill(12, G, 5, 13, G, 5, IRON_ORE);
        wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 9), Map.of()).run(6000).print("grab amid a vein").done();
        assertEquals(0, wilds.left(COAL_ORE), wilds::report);
        assertEquals(0, wilds.left(IRON_ORE), wilds::report);
    }

    /** One of the team takes the vein, the others go on with the work. */
    @Test
    void aGrabbedVeinIsOneBodys() {
        var wilds = new Wilds();
        wilds.fill(12, G, 0, 23, G, 0, COAL_ORE);
        wilds.fill(10, G, 4, 13, G, 4, IRON_ORE);
        wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        wilds.body("b", 0, 3, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 12), Map.of()).run(6000).print("grab with a mate").done();
        assertEquals(0, wilds.left(IRON_ORE), wilds::report);
        assertEquals(1, grabs(wilds).size(), () -> grabs(wilds).toString());
        long miners = wilds.broken.values().stream().filter(cells -> cells.stream().anyMatch(c -> c.z() == 4 && c.y() == G)).count();
        assertEquals(1, miners, wilds::report);
    }

    /** A wanted ore goes by the pool: it is no grab. */
    @Test
    void whatIsWantedIsNoGrab() {
        var wilds = passing();
        wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 3, RAW_IRON, 2), Map.of()).run(4000).done();
        assertEquals(List.of(RAW_COPPER), grabs(wilds).stream().map(g -> g.get("item")).toList());
    }

    /** What is taken along goes into the chest with the rest. */
    @Test
    void whatIsGrabbedIsDeliveredToo() {
        var wilds = passing();
        wilds.put(0, G, 3, "minecraft:chest[facing=north,type=single,waterlogged=false]");
        wilds.body("a", 0, 0, STONE_PICKAXE, 1);
        start(wilds, Map.of(COAL, 3), Map.of("deliver", Map.of("container", List.of(0, G, 3)))).run(6000).print("grab and deliver").done();
        assertEquals(0, wilds.held(RAW_IRON), wilds::report);
        assertEquals(0, wilds.held(RAW_COPPER), wilds::report);
        assertEquals(2, grabs(wilds).size());
    }

    private static Object[] full(int slots, Object... more) {
        var items = new ArrayList<Object>(List.of(more));
        IntStream.range(0, slots).forEach(i -> items.addAll(List.of("minecraft:" + WOOLS.get(i) + "_wool", 64)));
        return items.toArray();
    }

    private static final List<String> WOOLS = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
        "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    /** Two free slots: the coal takes one, the granite dug through to it the other. The granite goes, and the iron comes along. */
    @Test
    void aFullPackThrowsWhatWasDugThroughNotOre() {
        var wilds = new Wilds();
        wilds.fill(9, G, -1, 11, G + 2, 1, "minecraft:granite");
        wilds.put(10, G + 1, 0, COAL_ORE).put(10, G, 0, COAL_ORE);
        wilds.fill(10, G, 5, 11, G, 5, IRON_ORE);
        wilds.body("a", 0, 0, full(16, STONE_PICKAXE, 1, "minecraft:glass", 64 * 16, "minecraft:bricks", 64));
        start(wilds, Map.of(COAL, 2), Map.of()).run(6000).print("grab with a full pack").done();
        assertEquals(2, wilds.held(RAW_IRON), wilds::report);
        assertEquals(0, wilds.held("minecraft:granite"), wilds::report);
        assertEquals(64 * 16, wilds.held("minecraft:glass"), "what it came with is not thrown away");
    }

    @Test
    void aPackFullOfWhatIsKeptLeavesTheOre() {
        var wilds = new Wilds();
        wilds.fill(10, G, 0, 11, G, 0, COAL_ORE);
        wilds.fill(10, G, 5, 11, G, 5, IRON_ORE);
        wilds.body("a", 0, 0, full(16, STONE_PICKAXE, 1, "minecraft:glass", 64 * 18));
        start(wilds, Map.of(COAL, 2), Map.of()).run(6000).done();
        assertEquals(2, wilds.left(IRON_ORE), wilds::report);
        assertEquals(List.of(), grabs(wilds));
    }

    private static Wilds diamonds(Object... held) {
        var wilds = new Wilds();
        wilds.fill(12, G, 0, 16, G, 7, "minecraft:diamond_ore");
        wilds.fill(12, G, 11, 16, G, 14, COPPER_ORE);
        var body = wilds.body("a", 0, 0, held);
        // The diamonds take 40 of the 55 uses it has left, and the copper would take 20.
        for (int i = 0; i < 195; i++) body.items().wear(IRON_PICKAXE);
        return start(wilds, Map.of("minecraft:diamond", 40), Map.of()).run(6000).done();
    }

    @Test
    void aGrabIsMinedWithTheLowestTool() {
        var wilds = diamonds(IRON_PICKAXE, 1, STONE_PICKAXE, 1);
        assertEquals(0, wilds.left(COPPER_ORE), wilds::report);
        // All twenty with the stone one; the way costs either a few blocks more.
        assertTrue(wilds.sim.body("a").inventory().usesLeft(STONE_PICKAXE) <= 131 - 20, wilds::report);
    }

    @Test
    void aGrabDoesNotWearTheToolTheWantNeeds() {
        var wilds = diamonds(IRON_PICKAXE, 1);
        assertEquals(20, wilds.left(COPPER_ORE), wilds::report);
        assertEquals(40, wilds.held("minecraft:diamond"));
    }
}
