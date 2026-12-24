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
    void aWrongDrawingSaysWhatIsWrong() {
        assertThrows(IllegalArgumentException.class, () -> Devices.get("perpetual_motion"));
        for (String[] wrong : new String[][] {{"\"L \"", "\"Q \""}, {"\"L \"", "\"L\""}, {"[0, 1, 0]", "[0, 9, 0]"},
                {"\"use\": \"switch\"", "\"use\": \"knob\""}, {"\"part\": \"switch\"", "\"part\": \"knob\""}, {", \"ends\": \"true\"", ""},
                {"\"ticks\"", "\"put\": {\"switch\": []}, \"ticks\""}}) {
            assertThrows(IllegalArgumentException.class, () -> Device.parse("small", SMALL.replace(wrong[0], wrong[1])), wrong[1]);
        }
    }
}
