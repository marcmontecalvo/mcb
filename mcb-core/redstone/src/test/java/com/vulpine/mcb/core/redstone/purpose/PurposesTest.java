package com.vulpine.mcb.core.redstone.purpose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.redstone.Devices;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What a machine is for, told from nothing but its blocks and what is in them. */
class PurposesTest {
    static List<Purpose> read(Template t) {
        return Purposes.of(t.cells(), t.data());
    }

    static Template device(String id, int rotation, boolean mirror) {
        return Template.parse(new Gson().toJson(Devices.get(id, Map.of()).build()).getBytes(StandardCharsets.UTF_8), new Cell(0, 64, 0), rotation, mirror);
    }

    static Template schematic(String name) {
        return Template.load(Golden.dir().toAbsolutePath().getParent().getParent().resolve("tests/fixtures/schematics/" + name + ".build.json"), new Cell(0, 0, 0), 0, false);
    }

    @ParameterizedTest
    @CsvSource({"repeater_clock, LIGHTS", "button_dispenser, DISPENSER", "iron_door, DOOR", "piston_door, DOOR", "item_sorter, SORTER", "sorting_system, SORTER", "sugar_cane_farm, FARM",
        "kelp_farm, FARM", "smelter, SMELTER", "combination_lock, DOOR", "push_button_door, DOOR", "item_elevator, MOVER", "piston_door_3x3, DOOR", "piston_door_5x5, DOOR", "piston_door_6x6, DOOR", "piston_door_8x8, DOOR", "floor_door_6x14, DOOR", "railgun, DISPENSER"})
    void eachOfOurDevicesIsWhatItIs(String id, Purpose.Kind kind) {
        for (int rotation = 0; rotation < 360; rotation += 90) {
            for (boolean mirror : new boolean[] {false, true}) {
                List<Purpose> told = read(device(id, rotation, mirror));
                assertEquals(List.of(kind), told.stream().map(Purpose::kind).toList(), rotation + " " + mirror + told);
                assertTrue(told.getFirst().trial() != null && told.getFirst().why().isEmpty(), told.toString());
            }
        }
    }

    private static Purpose at(List<Purpose> all, Purpose.Kind kind, int x, int y, int z) {
        return all.stream().filter(p -> p.kind() == kind && p.at().equals(new Cell(x, y, z))).findFirst().orElseThrow(() -> new AssertionError("no " + kind + " at " + x + " " + y + " " + z));
    }

    private static long count(List<Purpose> all, Purpose.Kind kind) {
        return all.stream().filter(p -> p.kind() == kind).count();
    }

    static Template machine(String name, int rotation, boolean mirror) {
        return Template.load(Golden.dir().toAbsolutePath().getParent().getParent().resolve("mcb-lab/src/gametest/resources/machines/" + name + ".build.json"), new Cell(0, 64, 0), rotation, mirror);
    }

    /** Our own test machines, whichever way they stand. */
    @ParameterizedTest
    @CsvSource({"box_emptier, UNLOADER, empties shulker boxes into chests", "box_filler, LOADER, packs what is put in into shulker boxes", "brewer, BREWER, brews potions in 1 stand",
        "cart_line, MOVER, brings what is in one chest into another by minecart", "mob_grinder, MOB_FARM, kills mobs and stores what they drop"})
    void boxesPotionsCartsAndMobs(String name, Purpose.Kind kind, String what) {
        for (int rotation = 0; rotation < 360; rotation += 90) {
            for (boolean mirror : new boolean[] {false, true}) {
                List<Purpose> told = read(machine(name, rotation, mirror));
                assertEquals(List.of(kind), told.stream().map(Purpose::kind).toList(), rotation + " " + mirror + told);
                assertEquals(what, told.getFirst().what());
                assertTrue(told.getFirst().trial() != null, told.toString());
            }
        }
    }

    /** Machines that somebody has to live in, or whose mobs a spawner makes; an iron farm does two things. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"wool_farm | shears sheep and stores their wool", "honey_farm | takes honeycomb from 1 hive and stores it", "egg_farm | stores the eggs of its chickens",
        "crop_field | lets a villager harvest carrot and stores it",
        "iron_farm | lets villagers call iron golems; kills iron golems and stores what they drop", "spawner_farm | kills zombies and stores what they drop"})
    void whatNeedsSomebodyInIt(String name, String what) {
        for (int rotation = 0; rotation < 360; rotation += 90) {
            for (boolean mirror : new boolean[] {false, true}) {
                List<Purpose> told = read(machine(name, rotation, mirror));
                assertEquals(what, String.join("; ", told.stream().map(Purpose::what).toList()), rotation + " " + mirror + told);
                assertTrue(told.stream().allMatch(p -> p.trial() != null && p.slow() == (p.kind() == Purpose.Kind.FARM)), told.toString());
            }
        }
    }

    /** The same drawings with the animals left out, as most are. */
    @ParameterizedTest
    @CsvSource({"wool_farm, shears sheep and stores their wool", "honey_farm, takes honeycomb from 1 hive and stores it", "crop_field, lets a villager harvest carrot and stores it"})
    void aDrawingWithoutItsAnimalsTellsItToo(String name, String what) {
        Template t = machine(name, 0, false);
        Map<Cell, CellData> data = new java.util.HashMap<>(t.data());
        data.replaceAll((c, d) -> new CellData(d.slots(), d.item(), d.sign(), d.fixtures()));
        List<Purpose> told = Purposes.of(t.cells(), data);
        assertEquals(List.of(what), told.stream().map(Purpose::what).toList());
        assertTrue(told.getFirst().trial() != null);
    }

    @Test
    void aSpawnerByItself() {
        Cell c = new Cell(0, 64, 0);
        Map<Cell, String> plan = Map.of(c, "minecraft:spawner", c.offset(1, -1, 0), "minecraft:stone");
        Purpose told = Purposes.of(plan, Map.of(c, new CellData(List.of(), null, null, List.of(), List.of(), "minecraft:skeleton"))).getFirst();
        assertEquals("makes skeletons", told.what());
        assertTrue(told.trial() != null);
        Purpose blank = Purposes.of(plan, Map.of()).getFirst();
        assertNull(blank.trial());
        assertEquals("the drawing does not say which mob its spawner makes", blank.why());
    }

    /** Without the chests that what comes out goes to there is nothing to look into. */
    @Test
    void withoutItsChestsAMachineIsToldAndNotTried() {
        for (var one : Map.of("box_filler", "where the full boxes go", "box_emptier", "where the items and the boxes go", "brewer", "where the potions go").entrySet()) {
            Template t = machine(one.getKey(), 0, false);
            Map<Cell, String> cells = new java.util.HashMap<>(t.cells());
            int low = cells.entrySet().stream().filter(e -> store(e.getValue())).mapToInt(e -> e.getKey().y()).min().orElseThrow();
            cells.replaceAll((c, state) -> store(state) && c.y() == low ? "minecraft:stone" : state);
            Purpose told = Purposes.of(cells, t.data()).getFirst();
            assertNull(told.trial(), told.toString());
            assertTrue(told.why().contains(one.getValue()), told.why());
        }
    }

    private static boolean store(String state) {
        return state.startsWith("minecraft:chest") || state.startsWith("minecraft:barrel");
    }

    /** How many animals are let in where as many as were drawn are to be seen. */
    private static int letIn(Purpose honey) {
        List<Entity> bees = new ArrayList<>();
        for (int i = 0; i < 9; i++) bees.add(new Entity("bee" + i, "minecraft:bee", 161.5 + i, 15.5, 70.5, .7, .6, null, false, false));
        Proof proof = honey.trial().begin(new Scene(c -> null, (x, y, z, r) -> List.of(), (x, y, z, r) -> bees));
        int hatched = 0;
        for (int t = 0; t < 5_000 && !proof.over(); t++) {
            Proof.Turn turn = proof.turn();
            if (turn != null) {
                if (turn.act() == Proof.Act.HATCH) hatched++;
                proof.done(List.of());
            }
            proof.tick();
        }
        return hatched;
    }

    /** The giant base: what its builder wrote on the signs is what is read from the blocks. */
    @Test
    void theGiantBase() {
        List<Purpose> all = read(schematic("dome-base-only"));
        assertEquals("makes white carpets, the fuel of its 86 furnaces", at(all, Purpose.Kind.MAKER, 93, 0, 85).what());
        assertEquals("smelts what is put in, in 88 furnaces", at(all, Purpose.Kind.SMELTER, 93, 0, 85).what());
        assertEquals("sorts 118 items, each into its own chests", at(all, Purpose.Kind.SORTER, 130, 15, 126).what());
        assertEquals("grows sea pickle with bone meal and stores it", at(all, Purpose.Kind.FARM, 87, 14, 149).what());
        Purpose honey = at(all, Purpose.Kind.FARM, 149, 10, 75);
        assertEquals("takes honey from 22 hives and stores it", honey.what());
        assertTrue(honey.slow() && honey.trial() != null, honey.toString());
        assertEquals(3, letIn(honey), "the nine bees of the drawing live in the hives of the meadow beside it");
        assertEquals("takes what floats by into 25 chests", at(all, Purpose.Kind.MOVER, 166, 5, 115).what());
        assertTrue(at(all, Purpose.Kind.UNKNOWN, 77, 15, 149).what().contains("PUMPKIN CARVER"));
        assertEquals(8, count(all, Purpose.Kind.SORTER) + 1); // six halls and the one of the honey farm
        assertEquals(2, count(all, Purpose.Kind.DOOR));
        // the lever that starts the moss farm is no machine of its own
        assertTrue(all.stream().noneMatch(p -> p.at().equals(new Cell(96, 14, 141))));
        assertTrue(all.stream().filter(p -> p.kind() == Purpose.Kind.UNKNOWN).allMatch(p -> p.trial() == null && !p.why().isEmpty()));
    }

    @Test
    void theTowerAndTheMansion() {
        List<Purpose> all = read(schematic("tower-large"));
        assertEquals(3, count(all, Purpose.Kind.DOOR));
        assertEquals(3, count(all, Purpose.Kind.UNKNOWN));
        assertEquals(1, count(all, Purpose.Kind.LIGHTS));
        assertEquals(7, all.size(), all.toString()); // door handles made of levers are nothing
        assertEquals(List.of(), read(schematic("mansion-large")));
    }

    /** A drawing without what is in its hoppers shows that something is sorted, and not what. */
    @Test
    void aSorterWithEmptyFiltersIsNotTried() {
        Purpose told = Purposes.of(device("item_sorter", 0, false).cells(), Map.of()).getFirst();
        assertEquals(Purpose.Kind.SORTER, told.kind());
        assertEquals("its filter is empty: the drawing does not say for which items", told.why());
        assertNull(told.trial());
    }
}
