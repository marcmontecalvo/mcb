package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DevicesTest {
    private static final String SMALL = """
        {"title": "T", "about": "a", "key": {"#": "minecraft:stone", "L": "minecraft:lever[face=floor,facing=north,powered=false]"},
         "layers": [["##"], ["L "]], "parts": {"switch": [0, 1, 0]},
         "trial": [{"say": "s", "use": "switch", "ticks": 5, "expect": [{"part": "switch", "shows": "powered", "ends": "true"}]}]}""";

    private static Template template(Device device, Cell origin, int rotation) {
        return Template.parse(new Gson().toJson(device.build()).getBytes(StandardCharsets.UTF_8), origin, rotation, false);
    }

    @Test
    void everyDeviceIsABuildFileOfKnownBlocksWithItsPartsWhereTheyAreDrawn() {
        BlockFacts facts = GamePack.vanilla().blocks();
        assertTrue(Devices.ids().contains("repeater_clock"));
        for (String id : Devices.ids()) {
            Device device = Devices.get(id);
            assertFalse(device.trial().isEmpty(), id);
            for (int rotation : new int[] {0, 90, 180, 270}) {
                Template template = template(device, new Cell(10, 64, -20), rotation);
                for (Cell c : template.blocks()) assertTrue(facts.has(BlockState.name(template.cells().get(c))), id);
                for (Device.Step step : device.trial()) {
                    if (step.use() == null) continue;
                    String used = template.cells().get(device.at(new Cell(10, 64, -20), rotation, false).apply(step.use()));
                    assertTrue(used.contains("lever") || used.contains("button"), id + " uses " + used);
                }
            }
        }
    }

    @Test
    void aSpaceIsLeftAsItIsAndADotIsAir() {
        Template template = template(Device.parse("small", SMALL), new Cell(0, 0, 0), 0);
        assertEquals(3, template.cells().size());
        assertEquals("minecraft:stone", template.cells().get(new Cell(1, 0, 0)));
    }

    @Test
    void whatABlockHoldsGoesIntoTheBuildFile() {
        Template template = template(Devices.get("button_dispenser"), new Cell(0, 0, 0), 0);
        var slots = template.data().get(new Cell(2, 1, 1)).slots();
        assertEquals("minecraft:bread", slots.getFirst().key());
        assertEquals(16, slots.getFirst().count());
    }

    @Test
    void aSorterIsMadeForTheItemThatIsAsked() {
        Device gold = Devices.get("item_sorter", Map.of("item", "gold_ingot"));
        assertEquals("minecraft:gold_ingot", gold.holds().get("filter").getFirst().key());
        assertEquals(Map.of("minecraft:gold_ingot", 17), gold.trial().get(1).expect().getFirst().holds());
        assertEquals("minecraft:iron_ingot", Devices.get("item_sorter").holds().get("filter").getFirst().key());
        for (Map<String, String> wrong : List.of(Map.of("item", "ender_pearl"), Map.of("item", "minecraft:iron_sword"), Map.of("thing", "minecraft:dirt"))) {
            assertThrows(IllegalArgumentException.class, () -> Devices.get("item_sorter", wrong), wrong.toString());
        }
        assertThrows(IllegalArgumentException.class, () -> Devices.get("sorting_system", Map.of("first", "gold_ingot")), "gold is the second already");
    }

    @Test
    void aJobAsksForADeviceAndItsItems() {
        assertEquals("minecraft:coal", Devices.asked(Map.of("device", "item_sorter", "with", Map.of("item", "coal"))).with().get("item"));
        assertThrows(IllegalArgumentException.class, () -> Devices.asked(Map.of("device", "item_sorter", "with", "coal")));
        assertThrows(IllegalArgumentException.class, () -> Devices.asked(Map.of("device", "flux_capacitor")));
    }

    @Test
    void everyDeviceSaysHowItIsRun() {
        for (String id : Devices.ids()) {
            Device device = Devices.get(id);
            Device.Controls c = device.controls();
            assertFalse(c.does().isEmpty(), id);
            for (String part : c.switches()) assertTrue(device.block(part).contains("powered=false"), id + " " + device.block(part));
            for (String part : c.outputs()) assertTrue(device.block(part).startsWith("minecraft:chest["), id);
        }
        assertEquals(List.of("on", "off"), Devices.get("repeater_clock").controls().does());
        assertEquals(List.of("on", "open"), Devices.get("iron_door").controls().does());
        assertEquals(List.of("on", "off", "open", "shut"), Devices.get("piston_door").controls().does());
        assertEquals(List.of("on", "load"), Devices.get("button_dispenser").controls().does());
        assertEquals(List.of("load", "empty"), Devices.get("item_sorter").controls().does());
        assertEquals(List.of("empty"), Devices.get("kelp_farm").controls().does());
        assertEquals(List.of("on", "off", "open", "shut"), Devices.get("push_button_door").controls().does()); // its bulb tells how it stands
        assertEquals(List.of("on", "off", "open", "shut"), Devices.get("combination_lock").controls().does());
    }

    @Test
    void aWrongDrawingSaysWhatIsWrong() {
        assertThrows(IllegalArgumentException.class, () -> Devices.get("perpetual_motion"));
        for (String[] wrong : new String[][] {{"\"L \"", "\"Q \""}, {"\"L \"", "\"L\""}, {"[0, 1, 0]", "[0, 9, 0]"},
                {"\"use\": \"switch\"", "\"use\": \"knob\""}, {"\"part\": \"switch\"", "\"part\": \"knob\""}, {"\"trial\"", "\"controls\": {\"input\": \"knob\"}, \"trial\""}, {", \"ends\": \"true\"", ""},
                {"\"ticks\"", "\"put\": {\"switch\": []}, \"ticks\""}}) {
            assertThrows(IllegalArgumentException.class, () -> Device.parse("small", SMALL.replace(wrong[0], wrong[1])), wrong[1]);
        }
    }
}
