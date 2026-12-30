package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TemplateTest {
    private static final String BUILD = new String(TemplateGoldenTest.build(1, 2, 1, 1,
        "[\"minecraft:air\",\"minecraft:stone\"]", 1, 0), java.nio.charset.StandardCharsets.UTF_8);

    @Test
    void loadReadsAFileAndDefaultsToNoTurn(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("t.build.json");
        Files.writeString(file, BUILD);
        Template t = Template.load(file, new Cell(10, 64, 20));
        assertEquals(List.of(new Cell(10, 64, 20), new Cell(11, 64, 20)), List.copyOf(t.cells().keySet()));
        assertEquals("minecraft:stone", t.cells().get(new Cell(10, 64, 20)));
        assertEquals("t", t.name());
        assertTrue(t.materials().isEmpty(), "this file has no bill");
        assertEquals(t.cells(), Template.parse(BUILD.getBytes(java.nio.charset.StandardCharsets.UTF_8), new Cell(10, 64, 20)).cells());
        assertEquals(new Cell(10, 64, 20), t.origin());
    }

    @Test
    void loadOfAMissingFileFails(@TempDir Path dir) {
        assertThrows(UncheckedIOException.class, () -> Template.load(dir.resolve("none.json"), new Cell(0, 0, 0), 0, false));
    }

    @Test
    void handMadeTemplatesKeepTheirCells() {
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(2, 1, 0), "minecraft:stone");
        cells.put(new Cell(0, 1, 0), "minecraft:air");
        Template t = Template.of("hand", new Cell(0, 1, 0), new Cell(3, 1, 1), cells);
        assertEquals(List.of(new Cell(2, 1, 0), new Cell(0, 1, 0)), List.copyOf(t.cells().keySet()));
        assertEquals("hand", t.name());
        assertThrows(UnsupportedOperationException.class, () -> t.cells().clear());
    }

    @Test
    void aListedTreeIsGrownWhereTheCrewBuildsAndStaysDrawnInTheFile() {
        // a log with one leaf beside it, turned a quarter, which puts the leaf a block further on in z
        String file = new String(TemplateGoldenTest.build(1, 2, 1, 1, "[\"minecraft:air\",\"minecraft:oak_log\",\"minecraft:oak_leaves\"]", 1, 2),
            java.nio.charset.StandardCharsets.UTF_8).strip();
        String trees = ",\"trees\":[{\"cell\":0,\"kind\":\"oak\",\"cells\":[1]}]}";
        Cell o = new Cell(5, 64, 5);
        Template t = Template.parse((file.substring(0, file.length() - 1) + trees).getBytes(java.nio.charset.StandardCharsets.UTF_8), o, 90, false);
        assertEquals(Map.of(o, "minecraft:oak_log", o.offset(0, 0, 1), "minecraft:oak_leaves"), t.cells());
        Template grown = t.named(key -> key).buildable();
        assertEquals("minecraft:oak_sapling[grown=true]", grown.cells().get(o));
        String room = grown.cells().get(o.offset(0, 0, 1));
        assertEquals(Verdict.OK, States.classify(room, "minecraft:oak_leaves[distance=1,persistent=false]", false));
        assertEquals(Verdict.OK, States.classify(room, "minecraft:air", false));
        assertEquals(Verdict.BREAK, States.classify(room, "minecraft:stone", false));
        assertTrue(Grove.stands(room, "minecraft:birch_log[axis=y]") && Grove.stands(grown.cells().get(o), "minecraft:oak_log[axis=y]"));
        assertTrue(!Grove.stands(grown.cells().get(o), "minecraft:dirt") && !Grove.stands(null, "minecraft:dirt") && !Grove.stands(room, null));
        assertEquals(grown, grown.buildable(), "nothing more to change");
        assertThrows(IllegalArgumentException.class, () -> Template.parse((file.substring(0, file.length() - 1)
            + trees.replace("[1]", "[2]")).getBytes(java.nio.charset.StandardCharsets.UTF_8), o));
    }

    /** Old files name the upper half of a door wrongly; a door that stands was broken for it, again and again. */
    @Test
    void theUpperHalfOfADoorIsMendedForTheCrew() {
        Cell low = new Cell(0, 0, 0), high = new Cell(0, 1, 0);
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        cells.put(low, "minecraft:oak_door[facing=north,half=lower,hinge=right,open=true,powered=false]");
        cells.put(high, "minecraft:oak_door[facing=east,half=lower,hinge=right,open=false,powered=false]");
        Template t = Template.of("door", low, new Cell(1, 2, 1), cells).buildable();
        assertEquals("minecraft:oak_door[facing=north,half=upper,hinge=right,open=true,powered=false]", t.cells().get(high));
        assertEquals(cells.get(low), t.cells().get(low));
    }

    @Test
    void aTreeTurnsTheGrassUnderItToDirt() {
        Cell ground = new Cell(0, 0, 0), trunk = new Cell(0, 1, 0);
        Map<Cell, String> cells = Map.of(ground, "minecraft:grass_block[snowy=false]", trunk, "minecraft:birch_log[axis=y]");
        assertEquals(Map.of(ground, "minecraft:dirt", trunk, "minecraft:birch_sapling[grown=true]"),
            Grove.of(cells, List.of(new Template.Tree(trunk, "birch", List.of()))));
    }

    private static final String NAMED = "minecraft:stone{\"minecraft:custom_name\":\"Item filter\"}";
    private static final String DATA = """
        ,"items": ["minecraft:dirt", "minecraft:stone{\\"minecraft:custom_name\\":\\"Item filter\\"}"],
        "data": [
          {"cell": 0, "slots": [[0, 1, 1], [3, 0, 64]], "item": 1},
          {"cell": 1, "sign": {"front": {"lines": ["A", "", "", ""], "color": "red", "glow": true},
                               "back": {"lines": ["B", "", "", ""], "color": "black", "glow": false}, "waxed": true}}]}""";

    private static byte[] withData(String data) {
        return (BUILD.strip().substring(0, BUILD.strip().length() - 1) + data).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void whatACellHoldsTurnsWithIt() {
        Cell o = new Cell(5, 64, 5);
        Template t = Template.parse(withData(DATA), o, 0, false);
        CellData chest = t.data().get(o), sign = t.data().get(o.offset(1, 0, 0));
        assertEquals(List.of(new SlotItem(0, NAMED, 1), new SlotItem(3, "minecraft:dirt", 64)), chest.slots());
        assertEquals(NAMED, chest.item());
        assertNull(chest.sign());
        assertEquals(List.of("A", "", "", ""), sign.sign().front().lines());
        assertEquals(Map.of("minecraft:red_dye", 1, "minecraft:glow_ink_sac", 1, "minecraft:honeycomb", 1), sign.sign().cost(SignText.BLANK));
        assertEquals(chest, Template.parse(withData(DATA), o, 180, false).data().get(o.offset(1, 0, 0)));
        assertEquals(chest, Template.parse(withData(DATA), o, 0, true).data().get(o.offset(1, 0, 0)));
        assertEquals(sign, Template.parse(withData(DATA), o, 90, false).data().get(o.offset(0, 0, 1)));
    }

    @Test
    void aSpawnerKnowsItsMobWhateverElseIsThere() {
        Cell o = new Cell(5, 64, 5);
        CellData spawner = Template.parse(withData("""
            ,"items": [], "data": [{"cell": 0, "spawns": "minecraft:zombie"}], "entities": [{"type": "minecraft:cow", "cell": 0, "alive": true}]}"""), o, 0, false).data().get(o);
        assertEquals("minecraft:zombie", spawner.spawns());
        assertEquals("minecraft:zombie", spawner.named(key -> key).spawns());
        assertEquals("minecraft:zombie", CellData.with(spawner, new Fixture("minecraft:chest_minecart", o, null, null, 0, null, 0, Map.of(), List.of())).spawns());
        assertEquals(1, spawner.animals().size());
    }

    private static final String HUNG = """
        ,"items": ["minecraft:clock", "minecraft:stone{\\"minecraft:custom_name\\":\\"Item filter\\"}"],
        "entities": [
          {"type": "minecraft:item_frame", "cell": 0, "facing": "west", "item": 1, "turns": 3},
          {"type": "minecraft:item_frame", "cell": 0, "facing": "up", "item": 0, "turns": 1},
          {"type": "minecraft:painting", "cell": 1, "facing": "north", "variant": "minecraft:pool"},
          {"type": "minecraft:armor_stand", "cell": 1, "yaw": 90, "worn": {"head": 1}},
          {"type": "minecraft:hopper_minecart", "cell": 1, "slots": [[2, 0, 5]]}]}""";

    @Test
    void whatHangsAndStandsTurnsWithIt() {
        Cell o = new Cell(5, 64, 5), next = o.offset(1, 0, 0);
        Fixture frame = new Fixture("minecraft:item_frame", o, "west", NAMED, 3, null, 0, Map.of(), List.of());
        Fixture lying = new Fixture("minecraft:item_frame", o, "up", "minecraft:clock", 1, null, 0, Map.of(), List.of());
        Fixture picture = new Fixture(Fixture.PAINTING, next, "north", null, 0, "minecraft:pool", 0, Map.of(), List.of());
        Fixture stand = new Fixture(Fixture.STAND, next, null, null, 0, null, 90, Map.of("head", NAMED), List.of());
        Fixture cart = new Fixture("minecraft:hopper_minecart", next, null, null, 0, null, 0, Map.of(), List.of(new SlotItem(2, "minecraft:clock", 5)));
        Template t = Template.parse(withData(HUNG), o, 0, false);
        assertEquals(List.of(frame, lying), t.data().get(o).fixtures());
        assertEquals(List.of(picture, stand, cart), t.data().get(next).fixtures());
        assertEquals(java.util.Set.of(NAMED), t.exactItems());
        assertEquals(Map.of("head", "named"), t.named(k -> k.equals(NAMED) ? "named" : k).data().get(next).fixtures().get(1).worn());

        List<Fixture> turned = Template.parse(withData(HUNG), o, 90, false).data().get(o).fixtures();
        assertEquals("north", turned.get(0).facing());
        assertEquals(3, turned.get(0).turns(), "on a wall it hangs as it hung");
        assertEquals(3, turned.get(1).turns(), "on the floor it turns along");
        assertEquals(180, Template.parse(withData(HUNG), o, 90, false).data().get(o.offset(0, 0, 1)).fixtures().get(1).yaw());

        Map<Cell, CellData> mirrored = Template.parse(withData(HUNG), o, 0, true).data();
        assertEquals("east", mirrored.get(next).fixtures().getFirst().facing());
        assertEquals(270, mirrored.get(o).fixtures().getFirst().yaw());
        // two wide, it reached one block to the west; now it hangs one to the east to reach over the same wall
        assertTrue(mirrored.get(next).fixtures().stream().anyMatch(f -> f.type().equals(Fixture.PAINTING)));
    }

    @Test
    void itemsAreRenamedTheGamesWay() {
        Cell o = new Cell(0, 0, 0);
        Template t = Template.parse(withData(DATA), o, 0, false).named(key -> key.equals(NAMED) ? "named" : key);
        assertEquals("named", t.data().get(o).item());
        assertEquals(List.of("named", "minecraft:dirt"), t.data().get(o).slots().stream().map(SlotItem::key).toList());
        assertEquals("minecraft:stone", t.cells().get(o));
    }

    @Test
    void dataOutsideTheBoxIsRefused() {
        byte[] bad = withData(DATA.replace("\"cell\": 1", "\"cell\": 2"));
        assertThrows(IllegalArgumentException.class, () -> Template.parse(bad, new Cell(0, 0, 0)));
    }

    @Test
    void turnedTemplatesSwapTheirFootprint() {
        byte[] bytes = BUILD.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Template t = Template.parse(bytes, new Cell(0, 0, 0), 90, false);
        assertEquals(new Cell(1, 1, 2), t.size());
        assertEquals("minecraft:stone", t.cells().get(new Cell(0, 0, 0)));
        assertEquals(new Cell(2, 1, 1), Template.parse(bytes, new Cell(0, 0, 0), 180, true).size());
    }
}
