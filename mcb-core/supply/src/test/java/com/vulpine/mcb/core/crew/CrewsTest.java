package com.vulpine.mcb.core.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CrewsTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final String PLANKS = "minecraft:oak_planks";
    private static final Cell A = new Cell(0, 64, 0);

    private final Map<String, MemoryWorld> worlds = new HashMap<>();
    private Crews crews;

    private static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    private static ScriptedBody body(String id, Object... kv) {
        return new ScriptedBody(id).inventory(new Inventory(map(kv), 30));
    }

    @BeforeEach
    void setUp() {
        worlds.put(OVERWORLD, new MemoryWorld().set(A, "minecraft:chest"));
        worlds.put(NETHER, new MemoryWorld().set(A, "minecraft:barrel"));
        crews = new Crews(worlds::get);
    }

    @Test
    void everyBodyIsInAllUntilAssigned() {
        assertEquals(Crews.DEFAULT, crews.crewOf("ann"));
        assertEquals("all", Crews.DEFAULT);
        crews.assign("ann", "red");
        assertEquals("red", crews.crewOf("ann"));
        crews.assign("ann", Crews.DEFAULT);
        assertEquals("all", crews.crewOf("ann"));
        assertThrows(IllegalArgumentException.class, () -> crews.assign("ann", " "));
        assertThrows(IllegalArgumentException.class, () -> crews.assign("ann", null));
    }

    @Test
    void aStockIsMadeOnceAndSharedAndSeesItsDimensionsWorld() {
        CrewStock stock = crews.stock("all", OVERWORLD);
        assertSame(stock, crews.stock("all", OVERWORLD));
        assertSame(worlds.get(OVERWORLD), stock.world());
        assertSame(worlds.get(NETHER), crews.stock("all", NETHER).world());
        assertTrue(stock != crews.stock("red", OVERWORLD));
    }

    @Test
    void twoCrewsSeeNothingOfEachOther() {
        crews.assign("ann", "red");
        crews.attach(body("ann"), OVERWORLD);
        crews.attach(body("bob"), OVERWORLD);
        crews.stockOf("ann").orElseThrow().observe(A, map(PLANKS, 5), 1, "ann");
        crews.stockOf("ann").orElseThrow().reserve("ann", A, map(PLANKS, 5), 1);
        CrewStock all = crews.stockOf("bob").orElseThrow();
        assertTrue(all.containers().isEmpty());
        assertTrue(all.reservations(1).isEmpty());
        assertEquals(5, crews.stock("red", OVERWORLD).stored().get(PLANKS));
    }

    @Test
    void membersAreTheAttachedBodiesOfACrewInADimensionReadLive() {
        var ann = body("ann", PLANKS, 3);
        crews.attach(ann, OVERWORLD);
        crews.attach(body("bob"), NETHER);
        crews.attach(body("cid"), OVERWORLD);
        crews.assign("cid", "red");
        assertEquals(List.of("ann"), crews.members("all", OVERWORLD).stream().map(b -> b.id()).toList());
        assertEquals(List.of("bob"), crews.members("all", NETHER).stream().map(b -> b.id()).toList());
        assertEquals(List.of("cid"), crews.members("red", OVERWORLD).stream().map(b -> b.id()).toList());
        ann.inventory(new Inventory(map(PLANKS, 9), 30));
        assertEquals(9, crews.members("all", OVERWORLD).getFirst().inventory().count(PLANKS));
        assertEquals(OVERWORLD, crews.dimensionOf("ann").orElseThrow());
    }

    @Test
    void aDimensionChangeReattachesAndDetachLetsTheBodyGo() {
        var ann = body("ann");
        crews.attach(ann, OVERWORLD);
        crews.stockOf("ann").orElseThrow().reserve("ann", A, map(PLANKS, 1), 0);
        crews.attach(ann, NETHER);
        assertTrue(crews.members("all", OVERWORLD).isEmpty());
        assertEquals(1, crews.members("all", NETHER).size());
        assertTrue(crews.stock("all", OVERWORLD).reservations(0).isEmpty());
        assertSame(crews.stock("all", NETHER), crews.stockOf("ann").orElseThrow());
        crews.stockOf("ann").orElseThrow().reserve("ann", A, map(PLANKS, 1), 0);
        crews.detach("ann");
        assertTrue(crews.members("all", NETHER).isEmpty());
        assertTrue(crews.stock("all", NETHER).reservations(0).isEmpty());
        assertTrue(crews.stockOf("ann").isEmpty());
        assertTrue(crews.dimensionOf("ann").isEmpty());
        crews.detach("nobody");
    }

    @Test
    void aBodyMovedToItsOwnCrewNeitherReadsNorWritesAll() {
        crews.attach(body("ann"), OVERWORLD);
        crews.attach(body("bob"), OVERWORLD);
        crews.stockOf("bob").orElseThrow().observe(A, map(PLANKS, 5), 1, "bob");
        crews.stockOf("ann").orElseThrow().reserve("ann", A, map(PLANKS, 2), 1);
        crews.assign("ann", "ann");
        assertTrue(crews.stock("all", OVERWORLD).reservations(1).isEmpty());
        CrewStock own = crews.stockOf("ann").orElseThrow();
        assertTrue(own.containers().isEmpty());
        own.observe(A, map(PLANKS, 1), 2, "ann");
        assertEquals(5, crews.stock("all", OVERWORLD).stored().get(PLANKS));
        assertEquals(List.of("bob"), crews.members("all", OVERWORLD).stream().map(b -> b.id()).toList());
    }

    @Test
    void saveAndLoadKeepKnownContainersOfEveryCrewAndDimension() {
        crews.stock("all", OVERWORLD).observe(A, map(PLANKS, 5), 100, "ann");
        crews.stock("all", OVERWORLD).addContainer(new Cell(9, 64, 9));
        crews.stock("all", OVERWORLD).reserve("ann", A, map(PLANKS, 5), 100);
        crews.stock("red", NETHER).observe(A, map("minecraft:gold_ingot", 2), 50, "cid");
        Map<String, Object> saved = crews.save();

        var again = new Crews(worlds::get);
        again.load(saved);
        var box = again.stock("all", OVERWORLD).container(A).orElseThrow();
        assertEquals(map(PLANKS, 5), box.contents());
        assertEquals(0, box.seenTick());
        assertEquals("ann", box.seenBy());
        assertEquals(1, again.stock("all", OVERWORLD).containers().size());
        assertTrue(again.stock("all", OVERWORLD).reservations(100).isEmpty());
        assertEquals(2, again.stock("red", NETHER).stored().get("minecraft:gold_ingot"));
        assertTrue(again.stock("red", OVERWORLD).containers().isEmpty());
        assertEquals(saved, again.save());
    }

    @Test
    void aDimensionThatIsNotThereIsRememberedWithoutAWorld() {
        crews.stock("all", OVERWORLD).observe(A, map(PLANKS, 5), 100, "ann");
        crews.stock("all", "mod:gone").observe(A, map(PLANKS, 2), 100, "ann");
        Map<String, Object> saved = crews.save();

        // The server refuses a dimension it does not have, as the live server does.
        var again = new Crews(dimension -> {
            if (!worlds.containsKey(dimension)) throw new IllegalArgumentException("unknown_dimension: " + dimension);
            return worlds.get(dimension);
        });
        again.load(saved);
        assertEquals(5, again.stock("all", OVERWORLD).stored().get(PLANKS));
        CrewStock gone = again.stock("all", "mod:gone");
        assertEquals(null, gone.world());
        assertEquals(2, gone.stored().get(PLANKS));
        assertEquals(saved, again.save(), "a save after the load keeps it");
    }

    @Test
    void aMalformedSaveIsRefusedWhole() {
        crews.stock("all", OVERWORLD).observe(A, map(PLANKS, 5), 100, "ann");
        assertThrows(IllegalArgumentException.class, () -> crews.load(Map.of("crews", "nope")));
        assertThrows(IllegalArgumentException.class, () -> crews.load(Map.of("crews",
            Map.of("all", Map.of(OVERWORLD, List.of(Map.of("cell", "1,2", "contents", Map.of())))))));
        assertThrows(IllegalArgumentException.class, () -> crews.load(Map.of("crews",
            Map.of("all", Map.of(OVERWORLD, List.of(Map.of("cell", "1,2,3", "contents", Map.of(PLANKS, "x"))))))));
        assertThrows(IllegalArgumentException.class, () -> crews.load(Map.of()));
        assertEquals(5, crews.stock("all", OVERWORLD).stored().get(PLANKS));
        crews.load(Map.of("crews", Map.of()));
        assertTrue(crews.stock("all", OVERWORLD).containers().isEmpty());
    }

    @Test
    void snapshotListsEachCrewAndDimensionWithContainersMembersAndReservations() {
        crews.attach(body("ann", PLANKS, 2), OVERWORLD);
        crews.stock("all", OVERWORLD).observe(A, map(PLANKS, 5), 7, "ann");
        crews.stock("all", OVERWORLD).reserve("ann", A, map(PLANKS, 1), 7);
        crews.stock("red", NETHER);
        List<Map<String, Object>> snap = crews.snapshot(7);
        assertEquals(2, snap.size());
        var all = snap.getFirst();
        assertEquals("all", all.get("crew"));
        assertEquals(OVERWORLD, all.get("dimension"));
        assertEquals(List.of(Map.of("cell", "0,64,0", "contents", Map.of(PLANKS, 5), "seen_by", "ann", "seen_tick", 7L)),
            all.get("containers"));
        assertEquals(Map.of("ann", Map.of(PLANKS, 2)), all.get("members"));
        assertEquals(List.of(Map.of("body", "ann", "cell", "0,64,0", "item", PLANKS, "count", 1,
            "expires", 7 + CrewStock.RESERVE_TTL)), all.get("reservations"));
        assertEquals("red", snap.get(1).get("crew"));
    }

    @Test
    void seenAsASingleChestAndTheOtherHalfSurviveASaveAndLoad() {
        Cell l = new Cell(10, 64, 0);
        Cell r = new Cell(11, 64, 0);
        var overworld = worlds.get(OVERWORLD);
        overworld.set(l, "minecraft:chest[facing=north,type=single]").set(r, "minecraft:chest[facing=north,type=single]");
        crews.stock("all", OVERWORLD).observe(l, map(PLANKS, 3), 5, "ann");
        crews.stock("all", OVERWORLD).observe(new Cell(20, 64, 0), map(PLANKS, 1), 5, "ann");
        overworld.set(new Cell(20, 64, 0), "minecraft:chest[facing=north,type=left]")
            .set(new Cell(21, 64, 0), "minecraft:chest[facing=north,type=right]");
        crews.stock("all", OVERWORLD).observe(new Cell(20, 64, 0), map(PLANKS, 7), 6, "ann");
        Map<String, Object> saved = crews.save();

        // The two singles joined while the server was down: the record seen as a single is half a look.
        overworld.set(l, "minecraft:chest[facing=north,type=left]").set(r, "minecraft:chest[facing=north,type=right]");
        var again = new Crews(worlds::get);
        again.load(saved);
        assertTrue(!again.stock("all", OVERWORLD).container(l).orElseThrow().known());
        assertEquals(7, again.stock("all", OVERWORLD).container(new Cell(20, 64, 0)).orElseThrow().contents().get(PLANKS));

        // A double whose smaller half was broken while the server was down keeps its other half.
        var broken = new Crews(worlds::get);
        broken.load(saved);
        overworld.set(new Cell(20, 64, 0), "minecraft:air").set(new Cell(21, 64, 0), "minecraft:chest[facing=north,type=single]");
        var kept = broken.stock("all", OVERWORLD).container(new Cell(21, 64, 0)).orElseThrow();
        assertEquals(new Cell(21, 64, 0), kept.cell());
        assertTrue(!kept.known());
    }

    @Test
    void aStockMadeWithoutAWorldTakesTheDimensionsWorldWhenItIsKnown() {
        crews.stock("all", OVERWORLD).observe(A, map(PLANKS, 5), 100, "ann");
        crews.stock("all", "mod:back").observe(A, map(PLANKS, 2), 100, "ann");
        Map<String, Object> saved = crews.save();

        var late = new HashMap<String, MemoryWorld>(worlds);
        var again = new Crews(dimension -> {
            if (!late.containsKey(dimension)) throw new IllegalArgumentException("unknown_dimension: " + dimension);
            return late.get(dimension);
        });
        again.load(saved);
        CrewStock stock = again.stock("all", "mod:back");
        assertEquals(null, stock.world());
        var back = new MemoryWorld().set(A, "minecraft:chest");
        late.put("mod:back", back);
        assertSame(stock, again.stock("all", "mod:back"), "the same object, as a job may hold it");
        assertSame(back, stock.world());
        back.set(A, "minecraft:air");
        assertTrue(stock.containers().isEmpty(), "what it knows is judged by the world now");
    }

    @Test
    void whatWasSeenInTheWildIsSavedForEachCrewAndShown() {
        worlds.get(OVERWORLD).unload(new Cell(90, 64, 0)).unload(new Cell(1, 64, 0));
        crews.stock("red", OVERWORLD).sightings().note(List.of(new com.vulpine.mcb.core.world.WorldScan.Found(new Cell(90, 64, 0), "minecraft:oak_log")), 40);
        Map<String, Object> saved = crews.save();
        var again = new Crews(worlds::get);
        again.stock("all", OVERWORLD).sightings().note(List.of(new com.vulpine.mcb.core.world.WorldScan.Found(new Cell(1, 64, 0), "minecraft:sand")), 40);
        again.load(saved);
        assertTrue(again.stock("all", OVERWORLD).sightings().all().isEmpty(), "what is loaded replaces what was known");
        assertEquals(new Cell(90, 64, 0), again.stock("red", OVERWORLD).sightings().all().getFirst().cell());
        assertEquals(saved, again.save());
        var shown = again.snapshot(0).stream().filter(c -> c.get("crew").equals("red")).findFirst().orElseThrow();
        assertEquals(List.of(Map.of("block", "minecraft:oak_log", "cell", "90,64,0", "count", 1, "seen_tick", 0L)), shown.get("sightings"));
        assertThrows(IllegalArgumentException.class, () -> again.load(Map.of("crews", Map.of(), "sightings", "nope")));
        assertEquals(saved, again.save(), "a file that cannot be read changes nothing");
    }
}
