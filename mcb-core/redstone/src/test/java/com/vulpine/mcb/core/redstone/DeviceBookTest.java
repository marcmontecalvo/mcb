package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DeviceBookTest {
    private static final String HERE = "minecraft:overworld";
    private final DeviceBook book = new DeviceBook();

    private static Standing at(String id, int x) {
        return new Standing(Devices.get(id), new Cell(x, 64, 0), 0, false);
    }

    @Test
    void theNearestOfThatKindInThisDimensionIsMeant() {
        book.add(HERE, at("repeater_clock", 0));
        book.add(HERE, at("repeater_clock", 100));
        book.add(HERE, at("iron_door", 60));
        book.add("minecraft:the_nether", at("repeater_clock", 70));
        assertEquals(100, book.nearest(HERE, "repeater_clock", new Cell(70, 64, 0)).origin().x());
        assertEquals(0, book.nearest(HERE, "repeater_clock", new Cell(30, 64, 0)).origin().x());
        assertNull(book.nearest(HERE, "kelp_farm", new Cell(0, 64, 0)));
        assertEquals("I know of no kelp_farm here; I know repeater_clock at 0,64,0, iron_door at 60,64,0, repeater_clock at 100,64,0", book.unknown(HERE, "kelp_farm"));
        assertEquals("I know of no kelp_farm here; I know none at all", book.unknown("minecraft:the_end", "kelp_farm"));
    }

    @Test
    void whatIsBuiltInTheSamePlaceTakesTheOldOnesEntry() {
        book.add(HERE, at("repeater_clock", 0));
        book.add(HERE, at("iron_door", 2));
        assertNull(book.nearest(HERE, "repeater_clock", new Cell(0, 64, 0)));
        book.remove(HERE, at("iron_door", 2));
        assertNull(book.nearest(HERE, "iron_door", new Cell(0, 64, 0)));
    }

    @Test
    void itIsTheSameAfterARestart() {
        int[] changes = {0};
        book.onChange(() -> changes[0]++);
        Standing gold = new Standing(Devices.get("item_sorter", Map.of("item", "gold_ingot")), new Cell(5, 70, -9), 270, true);
        book.add(HERE, gold);
        assertEquals(1, changes[0]);
        DeviceBook again = new DeviceBook();
        again.load(new Gson().fromJson(new Gson().toJson(book.save()), Map.class));
        assertEquals(gold, again.nearest(HERE, "item_sorter", new Cell(0, 64, 0)));
    }

    @Test
    void itKnowsWhereAFarmsHarvestWasTakenAlsoAfterARestart() {
        Standing farm = at("kelp_farm", 0);
        book.add(HERE, farm);
        book.add(HERE, at("smelter", 100));
        assertEquals(List.of(farm), book.farms(HERE, new Cell(0, 64, 0)));
        assertNull(book.into(HERE, farm));
        Cell chest = new Cell(3, 64, 30);
        book.takenTo(HERE, farm, chest);
        book.takenTo(HERE, at("iron_door", 50), chest); // nobody wrote that one down
        DeviceBook again = new DeviceBook();
        again.load(new Gson().fromJson(new Gson().toJson(book.save()), Map.class));
        assertEquals(chest, again.into(HERE, farm));
        again.remove(HERE, farm);
        assertNull(again.into(HERE, farm));
    }

    @Test
    void anEntryItCannotReadIsLeftOut() {
        book.load(Map.of("devices", List.of("x", Map.of("dimension", HERE), Map.of("dimension", HERE, "device", "warp_core", "origin", List.of(0, 0, 0)),
                Map.of("dimension", HERE, "device", "iron_door", "origin", List.of(0, 64, 0)))));
        assertEquals(1, ((List<?>) book.save().get("devices")).size());
        book.load(Map.of());
        assertTrue(book.unknown(HERE, "x").contains("iron_door"));
    }
}
