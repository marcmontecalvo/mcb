package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What is still to go into, onto and beside the blocks of a build. */
class ContentsTest {
    private static final Cell BOX = new Cell(0, 1, 0), SIGN = new Cell(1, 1, 0), WALL = new Cell(2, 1, 0), RAIL = new Cell(3, 1, 0);
    private static final String COAL = "minecraft:coal", CLOCK = "minecraft:clock", CART = "minecraft:hopper_minecart";
    private static final SlotItem FIRST = new SlotItem(0, COAL, 5), SECOND = new SlotItem(3, CLOCK, 1);
    private static final SignText HELLO = new SignText(new SignText.Side(List.of("Hello"), "red", false), null, false);

    private final Map<Cell, CellData> data = new HashMap<>();
    /** What hangs or stands in a cell; null: not loaded. */
    private final Map<Cell, List<Fixture>> hung = new HashMap<>();
    private final EntityView view = new EntityView() {
        @Override public List<Entity> near(double x, double y, double z, double radius) { return List.of(); }

        @Override public List<Fixture> fixtures(Cell c) { return hung.containsKey(c) ? hung.get(c) : new ArrayList<>(); }
    };

    private static Fixture painting(String variant) {
        return new Fixture(Fixture.PAINTING, WALL, "north", null, 0, variant, 0, Map.of(), List.of());
    }

    private static Fixture cart(SlotItem... load) {
        return new Fixture(CART, RAIL, null, null, 0, null, 0, Map.of(), List.of(load));
    }

    private Contents with(Cell c, CellData all) {
        data.put(c, all);
        return new Contents(data);
    }

    @Test
    void aSlotThatWasSeenFullIsDoneForGood() {
        Contents contents = with(BOX, new CellData(List.of(FIRST, SECOND), null, null));
        assertEquals(Set.of(BOX), contents.open());
        assertFalse(contents.known(BOX));
        assertTrue(contents.saw(BOX, List.of(FIRST)));
        assertTrue(contents.known(BOX));
        assertEquals(List.of(SECOND), contents.left(BOX));
        assertEquals(Map.of(CLOCK, 1), contents.cost(BOX));
        assertFalse(contents.saw(BOX, List.of()), "the hopper took it: nothing new");
        assertTrue(contents.saw(BOX, List.of(SECOND)));
        assertTrue(contents.done(BOX));
        assertEquals(List.of(), contents.left(BOX));
        contents.emptied(BOX);
        assertEquals(List.of(FIRST, SECOND), contents.left(BOX));
    }

    @Test
    void aSignIsDoneWhenItSaysTheWords() {
        Contents contents = with(SIGN, new CellData(List.of(), null, HELLO));
        assertFalse(contents.read(BOX, HELLO), "no sign there");
        assertTrue(contents.read(SIGN, SignText.BLANK));
        assertEquals(HELLO, contents.sign(SIGN));
        assertEquals(Map.of("minecraft:red_dye", 1), contents.cost(SIGN));
        assertFalse(contents.saw(SIGN, List.of()), "a sign holds nothing");
        contents.read(SIGN, HELLO);
        assertTrue(contents.done(SIGN));
        assertNull(contents.sign(SIGN));
        assertEquals(SignText.BLANK, contents.says(SIGN));
    }

    @Test
    void whatHangsIsLookedAtAgainAndAgain() {
        Contents contents = with(WALL, new CellData(List.of(), null, null, List.of(painting("minecraft:orb"))));
        assertEquals(painting("minecraft:orb"), contents.lacking(WALL));
        assertNull(contents.lacking(BOX));
        assertFalse(contents.seen(painting("minecraft:orb")));
        assertEquals(List.of(WALL), contents.look(view));
        assertEquals(List.of(), contents.look(view));
        hung.put(WALL, List.of(painting("minecraft:pool")));
        contents.look(view);
        assertTrue(contents.done(WALL));
        assertEquals(List.of(), contents.lacking());
        assertEquals(Map.of(painting("minecraft:orb"), painting("minecraft:pool")), contents.otherPictures());
        hung.put(WALL, null);
        assertEquals(List.of(), contents.look(view), "not loaded: what was known stays");
        hung.put(WALL, List.of());
        assertEquals(List.of(WALL), contents.look(view));
        assertFalse(contents.done(WALL));
    }

    @Test
    void aCartIsDoneOnceItWasSeenLoaded() {
        Fixture want = cart(FIRST, SECOND);
        Contents contents = with(RAIL, new CellData(List.of(), null, null, List.of(want)));
        hung.put(RAIL, List.of(cart()));
        contents.look(view);
        assertTrue(contents.closed(want), "nobody has looked inside");
        assertTrue(contents.worked(want, cart(FIRST)));
        assertFalse(contents.closed(want));
        assertEquals(cart(FIRST), contents.now(want));
        contents.worked(want, cart(SECOND));
        assertTrue(contents.done(RAIL), "the first slot was full before");
        hung.put(RAIL, List.of());
        contents.look(view);
        assertTrue(contents.done(RAIL), "it may roll away");
        assertFalse(contents.worked(cart(), null), "not one of the plan's");
        assertNull(contents.now(cart()));
    }

    @Test
    void theRowsOfABuildFileAreRead() {
        List<String> items = List.of(COAL, CLOCK, "minecraft:iron_helmet");
        CellData box = CellData.parse(JsonParser.parseString("{\"slots\": [[0, 0, 5], [3, 1, 1]], \"item\": 1}").getAsJsonObject(), items);
        assertEquals(new CellData(List.of(FIRST, SECOND), CLOCK, null), box);
        CellData sign = CellData.parse(JsonParser.parseString("{\"sign\": {\"front\": {\"lines\": [\"Hello\"], \"color\": \"red\", \"glow\": false}}}").getAsJsonObject(), items);
        assertEquals(new CellData(List.of(), null, HELLO), sign);
        Fixture stand = CellData.fixture(JsonParser.parseString("{\"type\": \"minecraft:armor_stand\", \"yaw\": 90, \"worn\": {\"head\": 2}}").getAsJsonObject(), WALL, items);
        assertEquals(new Fixture(Fixture.STAND, WALL, null, null, 0, null, 90, Map.of("head", "minecraft:iron_helmet"), List.of()), stand);
        Fixture frame = CellData.fixture(JsonParser.parseString("{\"type\": \"minecraft:item_frame\", \"facing\": \"west\", \"item\": 1, \"turns\": 2}").getAsJsonObject(), WALL, items);
        CellData both = CellData.with(CellData.with(box, stand), frame);
        assertEquals(List.of(stand, frame), both.fixtures());
        assertEquals(List.of(frame), CellData.with(null, frame).fixtures());
        CellData named = both.named(key -> key + "!");
        assertEquals(CLOCK + "!", named.item());
        assertEquals(COAL + "!", named.slots().getFirst().key());
        assertEquals(Map.of("head", "minecraft:iron_helmet!"), named.fixtures().getFirst().worn());
    }
}
