package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.*;

import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Going to what the crew remembers, with the real navigator, motors and tools. */
class RememberedInTheWildsTest {
    private static final String LOG = "minecraft:oak_log", IRON = "minecraft:iron_ore", RAW = "minecraft:raw_iron",
        PICK = "minecraft:stone_pickaxe", BREAD = "minecraft:bread", CHEST = "minecraft:chest";
    private final Wilds wilds = new Wilds();

    /** A look from {@code from}, as another body of the crew had it earlier. */
    private void looked(Cell from, String block) {
        wilds.stock = new CrewStock(wilds.world);
        wilds.stock.sightings().note(wilds.world.scan().find(new WorldScan.Query(java.util.Set.of(block), from, 32, 48, 48, 256)), 0);
        assertFalse(wilds.stock.sightings().all().isEmpty());
    }

    private void start(String item, int count, Object... more) {
        var payload = new java.util.HashMap<String, Object>(Map.of("want", Map.of(item, count), "starter_tools", false, "spare_pickaxes", 0,
            "carry_logs", 0, "finish_deposits", false));
        for (int i = 0; i < more.length; i += 2) payload.put((String) more[i], more[i + 1]);
        wilds.start(payload);
    }

    @Test
    void aGroveFarOffIsWalkedToStraightAway() {
        wilds.tree(100, 0, 5).tree(104, 3, 5);
        looked(new Cell(96, 64, 0), LOG);
        var body = wilds.body("a", 0, 0);
        start(LOG, 4);
        wilds.run(3_000).print("remembered grove").done();
        assertTrue(wilds.sim.tick() < 1_500, "there and felled: " + wilds.sim.tick());
        assertTrue(body.items().count(LOG) >= 4);
    }

    @Test
    void aVeinDeepDownIsDugToWithAPickaxeThatLasts() {
        wilds.fill(50, 20, 0, 51, 21, 1, IRON);
        looked(new Cell(50, 24, 0), IRON);
        wilds.body("a", 0, 0, PICK, 2, BREAD, 8);
        start(RAW, 4);
        wilds.run(9_000).print("remembered vein").done();
        assertEquals(4, wilds.held(RAW));
        assertTrue(wilds.broken.get("a").stream().allMatch(c -> c.y() >= 16), "it did not look elsewhere: " + wilds.broken.get("a"));
    }

    /** The whole of it: logs from a grove that is remembered, into a base whose first chest is full. */
    @Test
    void theHaulFromFarOffFillsTheBaseAndANewChestStandsInTheRow() {
        wilds.tree(60, 0, 6).tree(64, 3, 6).tree(60, 6, 6);
        looked(new Cell(56, 64, 0), LOG);
        Cell full = new Cell(2, 64, -3);
        wilds.put(2, 64, -3, "minecraft:chest[facing=south,type=single]");
        wilds.stock.observe(full, Map.of("minecraft:stone_axe", 27), 0, "earlier");
        wilds.body("a", 0, 0, "minecraft:oak_planks", 8, "minecraft:crafting_table", 1);
        start(LOG, 8, "deliver", Map.of("base", List.of(0, 64, 0)));
        wilds.run(6_000).print("haul to the base").done();
        var chests = wilds.world.scan().find(new WorldScan.Query(java.util.Set.of(CHEST), new Cell(0, 64, 0), 24, 6, 6, 16));
        assertEquals(2, chests.size(), chests.toString());
        Cell made = chests.stream().map(WorldScan.Found::cell).filter(c -> !c.equals(full)).findFirst().orElseThrow();
        assertEquals(full.z(), made.z(), made.text());
        assertEquals(1, Math.abs(full.x() - made.x()), made.text());
    }
}
