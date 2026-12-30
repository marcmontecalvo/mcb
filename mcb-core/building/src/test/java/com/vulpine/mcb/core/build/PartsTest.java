package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** "You take the roof": a body does what is ready of the part it was asked to take, and the house is finished all the same. */
class PartsTest {
    private static final String PLANKS = BuildSimTest.PLANKS;

    private static Map<Cell, String> house() {
        Map<Cell, String> cells = new LinkedHashMap<>(BuildSimTest.hut());
        cells.keySet().removeIf(c -> c.y() == 68);
        for (int x = 0; x <= 6; x++) for (int z = 0; z <= 6; z++) cells.put(new Cell(x, 68, z), PLANKS);
        return cells;
    }

    private static Parts parts() {
        return new Parts(BuildRig.template(house()));
    }

    @Test
    void theRoofIsWhatHasTheSkyOverIt() {
        Parts p = parts();
        assertTrue(p.contains(Parts.Part.ROOF, new Cell(3, 68, 3)));
        assertFalse(p.contains(Parts.Part.ROOF, new Cell(0, 67, 3)));
        assertTrue(p.contains(Parts.Part.NORTH, new Cell(3, 66, 0)));
        assertFalse(p.contains(Parts.Part.SOUTH, new Cell(3, 66, 0)));
        assertTrue(p.contains(Parts.Part.EAST, new Cell(6, 66, 3)));
        assertTrue(p.contains(Parts.Part.DOWNSTAIRS, new Cell(6, 65, 3)));
        assertThrows(IllegalArgumentException.class, () -> Parts.Part.of("cellar"));
    }

    @Test
    void aCellGoesToWhoAskedForItAndNobodyElseIsHeldTo() {
        Parts p = parts();
        p.wish("a", Parts.Part.of("north"));
        Cell north = new Cell(3, 66, 0), south = new Cell(3, 66, 6);
        Map<String, Parts.Part> live = p.live(List.of(north, south), Set.of("a", "b"));
        assertEquals("a", p.owner(north, "b", live));
        assertEquals("b", p.owner(south, "b", live));
        assertNull(p.owner(south, "a", live), "its ground, but it is wanted elsewhere");
        assertEquals(Map.of(), p.live(List.of(south), Set.of("a", "b")), "nothing of it is ready");
        assertEquals(Map.of(), p.live(List.of(north), Set.of("b")), "it is not there");
        p.wish("a", null);
        assertEquals(Map.of(), p.wishes());
    }

    @Test
    void aPartIsCalledByWhereItIs() {
        Parts p = parts();
        assertEquals("the north side", p.words(Map.of(new com.vulpine.mcb.core.build.site.Column(3, 0), 5)));
        assertEquals("the south-east corner", p.words(Map.of(new com.vulpine.mcb.core.build.site.Column(6, 6), 2)));
        assertEquals("the middle", p.words(Map.of(new com.vulpine.mcb.core.build.site.Column(3, 3), 1)));
        assertNull(p.words(Map.of()));
    }

    @ParameterizedTest
    @CsvSource({"north, 60", "south, 60", "east, 60", "west, 50", "roof, 25"}) // with the walls up the roof is all there is, and everybody helps
    void theBodyThatWasAskedDoesMostOfItsPart(String part, int percent) {
        // one start says little: where the three stand at first moves the share by a third either way
        double mean = java.util.stream.IntStream.range(0, STARTS).parallel().mapToDouble(start -> share(part, start)).average().orElseThrow();
        assertTrue(mean > percent, part + ": " + mean + " % on average");
    }

    private static final int STARTS = 10;

    /** How much of the part b2 did, in percent. */
    private static double share(String part, int start) {
        SimWorld w = BuildSimTest.floor();
        w.putContainer(BuildSimTest.CHEST, "minecraft:chest", Map.of(PLANKS, 640, "minecraft:oak_log", 64, "minecraft:scaffolding", 128));
        SimBuild b = new SimBuild(w, BuildRig.template(house()), BuildOptions.defaults(), List.of(BuildSimTest.CHEST));
        for (int i = 0; i < 3; i++) b.add("b" + i, new Cell(-6 + i - start % 5, 65, -2 - start / 5), Map.of());
        b.start();
        b.job.part("b2", part);
        Map<Cell, String> by = new HashMap<>();
        Map<String, Integer> placed = new HashMap<>();
        boolean[] told = {false};
        b.run(j -> {
            told[0] |= String.valueOf(j.snapshot().get("parts")).contains("b2=" + Parts.Part.of(part).words());
            // of the bodies that placed something this tick the nearest one placed the cell
            Set<String> now = new HashSet<>();
            j.stats().forEach((id, s) -> {
                Integer had = placed.put(id, s.placed);
                if (s.placed > (had == null ? 0 : had)) now.add(id);
            });
            for (Map.Entry<Cell, String> e : house().entrySet()) {
                Cell c = e.getKey();
                if (by.containsKey(c) || BlockState.isAir(e.getValue()) || !BlockState.canonical(e.getValue()).equals(w.state(c))) continue;
                b.sim.bodies().stream().filter(x -> now.contains(x.id())).min(Comparator.comparingInt(x -> Math.abs(x.feet().x() - c.x()) + Math.abs(x.feet().y() - c.y()) + Math.abs(x.feet().z() - c.z()))).ifPresent(x -> by.put(c, x.id()));
            }
            return false;
        }, 3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        Parts p = parts();
        List<Cell> its = house().keySet().stream().filter(c -> !BlockState.isAir(house().get(c)) && p.contains(Parts.Part.of(part), c)).toList();
        long own = its.stream().filter(c -> "b2".equals(by.get(c))).count();
        assertTrue(told[0], "it is said that b2 has " + part);
        return 100.0 * own / its.size();
    }
}
