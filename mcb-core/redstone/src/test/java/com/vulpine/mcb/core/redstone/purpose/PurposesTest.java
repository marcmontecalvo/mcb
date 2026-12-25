package com.vulpine.mcb.core.redstone.purpose;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.Gson;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.redstone.Devices;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.world.Cell;
import java.nio.charset.StandardCharsets;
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

    static Template device(String id) {
        return Template.parse(new Gson().toJson(Devices.get(id, Map.of()).build()).getBytes(StandardCharsets.UTF_8), new Cell(0, 64, 0), 90, false);
    }

    static Template schematic(String name) {
        return Template.load(Golden.dir().toAbsolutePath().getParent().getParent().resolve("tests/fixtures/schematics/" + name + ".build.json"), new Cell(0, 0, 0), 0, false);
    }

    @ParameterizedTest
    @CsvSource({"repeater_clock, LIGHTS", "button_dispenser, DISPENSER", "iron_door, DOOR", "piston_door, DOOR", "item_sorter, SORTER", "sorting_system, SORTER", "sugar_cane_farm, FARM",
        "kelp_farm, FARM", "smelter, SMELTER", "combination_lock, DOOR", "push_button_door, DOOR", "item_elevator, MOVER", "piston_door_3x3, DOOR", "piston_door_5x5, DOOR", "piston_door_6x6, DOOR", "piston_door_8x8, DOOR"})
    void eachOfOurDevicesIsWhatItIs(String id, Purpose.Kind kind) {
        assertEquals(List.of(kind), read(device(id)).stream().map(Purpose::kind).toList(), read(device(id)).toString());
    }

    @Test
    void census() {
        for (String name : List.of("dome-base-only", "tower-large", "mansion-large")) {
            long t = System.nanoTime();
            var all = read(schematic(name));
            System.out.println("## " + name + " " + all.size() + " in " + (System.nanoTime() - t) / 1_000_000 + " ms");
            for (Purpose p : all) System.out.println(p.kind() + " | " + p.box().min().text() + " to " + p.box().max().text() + " | " + p.what() + " | " + p.because() + " | " + p.why());
        }
    }
}
