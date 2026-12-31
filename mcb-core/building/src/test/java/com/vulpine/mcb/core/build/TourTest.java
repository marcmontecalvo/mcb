package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.Assignment.Want;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Which boxes a body on a wide site goes round. */
class TourTest {
    private static final String GLASS = "minecraft:glass", PANE = "minecraft:glass_pane", STONE = "minecraft:stone";
    private static final Cell FEET = new Cell(0, 100, 0);

    /** Up to {@code slots} stacks of 64. */
    private static Predicate<Map<String, Integer>> slots(int slots) {
        return items -> items.values().stream().mapToInt(n -> Math.ceilDiv(n, 64)).sum() <= slots;
    }

    private static List<Want> wall(Cell at, String item, int n) {
        List<Want> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new Want(at.offset(i % 16, i / 16, 0), Map.of(item, 1)));
        return out;
    }

    private static Tour.Box box(int x, int y, int z, Map<String, Integer> holds) {
        return new Tour.Box(new Cell(x, y, z), holds);
    }

    /** 2,500 ticks past nine boxes for 196 blocks (the live tower in the simulator, December 31). */
    @Test
    void theBoxesWithAHandfulAreLeftOut() {
        List<Tour.Box> boxes = List.of(box(60, 100, 0, Map.of(GLASS, 4)), box(60, 112, 40, Map.of(GLASS, 2)), box(10, 100, 5, Map.of(GLASS, 64)),
            box(12, 100, 5, Map.of(GLASS, 60)));
        Tour t = Tour.best(wall(new Cell(16, 100, 0), GLASS, 130), Map.of(), FEET, boxes, slots(30));
        assertEquals(Map.of(GLASS, 124), t.want());
        assertEquals(List.of(new Cell(10, 100, 5), new Cell(12, 100, 5)), List.copyOf(t.from().keySet()));
    }

    /** But when a handful is all there is, it is fetched: the last block of a build is one. */
    @Test
    void theLastBlockIsFetchedHoweverFarItsBoxIs() {
        Tour t = Tour.best(wall(new Cell(0, 160, 0), STONE, 1), Map.of(), FEET, List.of(box(150, 64, 80, Map.of(STONE, 9))), slots(30));
        assertEquals(Map.of(new Cell(150, 64, 80), Map.of(STONE, 1)), t.from());
    }

    /** A load of 384 panes went back into a box for glass, and the glass for panes, over and over. */
    @Test
    void whatItHoldsForItsWorkStaysInTheBag() {
        List<Want> cells = wall(new Cell(8, 100, 0), GLASS, 256);
        List<Tour.Box> boxes = List.of(box(3, 100, 3, Map.of(GLASS, 640)));
        assertTrue(Tour.best(cells, Map.of(PANE, 384), FEET, boxes, slots(6)).none());
        Tour some = Tour.best(cells, Map.of(PANE, 384), FEET, boxes, slots(8));
        assertEquals(new HashMap<>(Map.of(PANE, 384, GLASS, 128)), some.want());
        assertEquals(Map.of(GLASS, 128), some.from().get(new Cell(3, 100, 3)));
    }

    @Test
    void theBoxOnItsFloorComesBeforeTheFullerOneAtTheFoot() {
        List<Tour.Box> boxes = List.of(box(20, 0, 0, Map.of(GLASS, 1728)), box(20, 100, 0, Map.of(GLASS, 192)));
        Tour t = Tour.best(wall(new Cell(8, 100, 0), GLASS, 192), Map.of(), FEET, boxes, slots(30));
        assertEquals(List.of(new Cell(20, 100, 0)), List.copyOf(t.from().keySet()));
    }

    /** One place is chosen of all there is to do: not one block here and one there of what the bag has room for. */
    @Test
    void aLoadIsForOnePlace() {
        List<Want> cells = new ArrayList<>(wall(new Cell(8, 100, 0), GLASS, 128));
        for (int i = 0; i < 40; i++) cells.add(new Want(new Cell(100 + 20 * (i % 3), 20 * i, 60), Map.of(STONE, 1)));
        List<Tour.Box> boxes = List.of(box(4, 100, 0, Map.of(GLASS, 640)), box(6, 100, 0, Map.of(STONE, 640)));
        assertEquals(Map.of(GLASS, 128), Tour.best(cells, Map.of(), FEET, boxes, slots(30)).want());
    }

    /** A bot walked 240 blocks to the boxes and back for 40 blocks in one room, and the rooms beside it lacked the same. */
    @Test
    void whereTheBoxesAreFarAwayALoadIsForMoreRooms() {
        List<Want> cells = new ArrayList<>();
        for (int room = 0; room < 3; room++) cells.addAll(wall(new Cell(32 * room, 100, 0), GLASS, 40));
        assertEquals(Map.of(GLASS, 120), Tour.best(cells, Map.of(), FEET, List.of(box(-240, 100, 0, Map.of(GLASS, 640))), slots(30)).want());
        assertEquals(Map.of(GLASS, 40), Tour.best(cells, Map.of(), FEET, List.of(box(2, 100, 0, Map.of(GLASS, 640))), slots(30)).want());
    }
}
