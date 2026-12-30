package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

class LivestockTest {
    private static final String COW = "minecraft:cow", SHEEP = "minecraft:sheep", RED = "minecraft:red_dye";
    private static final Cell HERE = new Cell(1, 64, 1), THERE = new Cell(5, 64, 1);

    private final List<Entity> living = new ArrayList<>();
    private final EntityView view = (x, y, z, radius) -> living.stream()
        .filter(e -> Math.hypot(e.x() - x, e.z() - z) <= radius).toList();
    private final Map<Cell, CellData> data = new HashMap<>();

    private void wants(String type, Cell c, String item) {
        data.put(c, CellData.with(data.get(c), new Animal(type, c, item)));
    }

    private Entity lives(String id, String type, double x, String... traits) {
        Entity e = new Entity(id, type, x, 64, 1.5, .9, 1.4, null, false, false, Set.of(traits));
        living.add(e);
        return e;
    }

    /** The two of the giant base went 45 blocks from home, and ten bots swept up behind them for good (December 30). */
    @Test
    void theSnowOfAGolemIsLeftWhereverItWent() {
        String snow = "minecraft:snow[layers=1]";
        assertFalse(new Livestock(data).trail(snow));
        wants(Animal.SNOW_GOLEM, HERE, null);
        Livestock all = new Livestock(data);
        assertTrue(all.trail(snow));
        assertFalse(all.trail("minecraft:snow[layers=2]"));
        assertFalse(all.trail("minecraft:dirt"));
        assertFalse(all.trail(null));
    }

    @Test
    void eachLivingOneCountsOnceAndOnlyInItsPen() {
        wants(COW, HERE, null);
        wants(COW, HERE, null);
        wants(COW, THERE, null);
        lives("a", COW, 2);
        lives("b", COW, 6);
        lives("wild", COW, 12);
        lives("pig", "minecraft:pig", 1);
        Livestock stock = new Livestock(data);
        assertEquals(3, stock.lacking().size());
        assertEquals(List.of(HERE), stock.look(view, (want, at) -> at.x() < 10));
        assertEquals(2, stock.there());
        assertTrue(stock.done(HERE));
        assertFalse(stock.done(THERE));
        assertEquals(List.of(), stock.look(view, (want, at) -> at.x() < 10));
        assertFalse(stock.counted(living.get(2)));
        living.clear();
        assertTrue(stock.done(HERE), "one that was there is done for good");
    }

    @Test
    void aSheepCountsInItsColorAndAPetTamed() {
        wants(SHEEP, HERE, RED);
        wants("minecraft:wolf", THERE, "minecraft:bone");
        lives("white", SHEEP, 1, "minecraft:white_dye");
        lives("wild", "minecraft:wolf", 5);
        Livestock stock = new Livestock(data);
        assertEquals(List.of(), stock.look(view, (want, at) -> true));
        lives("red", SHEEP, 1, RED);
        lives("pet", "minecraft:wolf", 5, Entity.TAMED);
        assertEquals(List.of(HERE, THERE), stock.look(view, (want, at) -> true));
    }

    @Test
    void oneThatCameUntreatedIsNamed() {
        wants(SHEEP, HERE, RED);
        lives("white", SHEEP, 1);
        Livestock stock = new Livestock(data);
        stock.came(stock.lacking(HERE), view, HERE);
        assertEquals(List.of(Map.of("type", SHEEP, "cell", HERE.text(), "reason", "not_treated")), stock.left());
        assertTrue(stock.done(HERE));
    }

    @Test
    void oneThatWasBroughtIsThereEvenIfItIsOutOfSightAndOneLeftIsNamed() {
        wants(COW, HERE, null);
        wants(COW, THERE, null);
        Livestock stock = new Livestock(data);
        stock.came(stock.lacking(HERE), view, HERE);
        stock.leave(stock.lacking(THERE), "no_lead");
        assertEquals(1, stock.there());
        assertEquals("no_lead", stock.left().getFirst().get("reason"));
        assertEquals(List.of(), stock.lacking());
        assertNull(stock.lacking(HERE));
    }

    @Test
    void aSavedOneGoesOnWhereItWas() {
        wants(COW, HERE, null);
        wants(COW, HERE, null);
        lives("a", COW, 2);
        Livestock stock = new Livestock(data);
        stock.look(view, (want, at) -> true);
        Livestock again = new Livestock(data);
        again.restore(stock.save());
        assertEquals(1, again.there());
        assertTrue(again.counted(living.getFirst()));
        assertEquals(List.of(), again.look(view, (want, at) -> true), "the same cow does not count again");
        assertThrows(IllegalArgumentException.class, () -> again.restore(Map.of("there", Map.of("x", List.of(0)), "counted", List.of())));
        assertTrue(new Livestock(Map.of()).none());
    }

    @Test
    void aRowOfTheBuildFileSaysWhoItIs() {
        var row = JsonParser.parseString("{\"type\":\"minecraft:sheep\",\"cell\":3,\"alive\":true,\"item\":0}").getAsJsonObject();
        assertTrue(CellData.alive(row));
        assertFalse(CellData.alive(JsonParser.parseString("{\"type\":\"minecraft:painting\"}").getAsJsonObject()));
        assertEquals(new Animal(SHEEP, HERE, RED), CellData.animal(row, HERE, List.of(RED)));
        CellData both = CellData.with(CellData.with(null, new Animal(COW, HERE, null)),
            new Fixture("minecraft:item_frame", HERE, "up", null, 0, null, 0, Map.of(), List.of()));
        assertEquals(1, both.animals().size());
        assertEquals(1, both.named(k -> k).animals().size());
    }

    @Test
    void whatEachKindTakes() {
        assertEquals("minecraft:cow_spawn_egg", new Animal(COW, HERE, null).egg());
        assertEquals(Animal.Moves.WALKS, new Animal(COW, HERE, null).moves());
        assertEquals(Animal.Moves.FLIES, new Animal("minecraft:bee", HERE, null).moves());
        assertEquals(Animal.Moves.SWIMS, new Animal("minecraft:squid", HERE, null).moves());
        assertTrue(new Animal("minecraft:horse", HERE, null).led());
        assertFalse(new Animal("minecraft:skeleton_horse", HERE, null).led());
        assertEquals(List.of("minecraft:wheat"), new Animal(COW, HERE, null).feed());
        assertEquals(List.of(), new Animal("minecraft:horse", HERE, null).feed());
        assertEquals(3, new Animal(Animal.SNOW_GOLEM, HERE, null).blocks(HERE, 0, 1).size());
        var iron = new ArrayList<>(new Animal(Animal.IRON_GOLEM, HERE, null).blocks(HERE, 1, 0).values());
        assertEquals(5, iron.size());
        assertTrue(iron.getLast().startsWith("minecraft:carved_pumpkin"), "the pumpkin goes on last");
        assertEquals(Map.of(), new Animal(COW, HERE, null).blocks(HERE, 1, 0));
        assertFalse(new Animal(COW, HERE, null).built());
    }
}
