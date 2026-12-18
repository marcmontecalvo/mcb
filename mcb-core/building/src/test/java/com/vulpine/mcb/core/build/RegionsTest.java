package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** The work left is split into one contiguous part per body, and split again only when that is worth something. */
class RegionsTest {
    private final Regions regions = new Regions();

    private static Map<Column, Integer> field(int w, int d) {
        Map<Column, Integer> out = new LinkedHashMap<>();
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) out.put(new Column(x, z), 2);
        return out;
    }

    private static Map<String, Cell> at(Object... idAndX) {
        Map<String, Cell> out = new LinkedHashMap<>();
        for (int i = 0; i < idAndX.length; i += 2) out.put((String) idAndX[i], new Cell((int) idAndX[i + 1], 65, 5));
        return out;
    }

    private Map<String, Integer> weights(Map<Column, Integer> left) {
        Map<String, Integer> out = new TreeMap<>();
        left.forEach((c, n) -> out.merge(regions.owner(c), n, Integer::sum));
        return out;
    }

    @Test
    void nobodyOwnsAnythingBeforeTheFirstSplit() {
        assertNull(regions.owner(new Column(0, 0)));
    }

    @Test
    void oneBodyOwnsEverythingEvenWhatTheSplitNeverSaw() {
        regions.update(at("a", 0), field(4, 4), Phase.SITE, 1);
        assertEquals("a", regions.owner(new Column(99, -99)));
    }

    @Test
    void threeBodiesGetEqualContiguousPartsNearestTheirFeet() {
        Map<Column, Integer> field = field(30, 10);
        regions.update(at("b", 29, "a", 0, "c", 15), field, Phase.SITE, 1);
        assertEquals(Map.of("a", 200, "b", 200, "c", 200), weights(field));
        assertEquals("a", regions.owner(new Column(0, 0)));
        assertEquals("c", regions.owner(new Column(15, 9)));
        assertEquals("b", regions.owner(new Column(29, 3)));
        // strips along the long side: one column's whole depth is one body's
        for (int x = 0; x < 30; x++) for (int z = 1; z < 10; z++) assertEquals(regions.owner(new Column(x, 0)), regions.owner(new Column(x, z)));
    }

    @Test
    void theSplitFollowsTheWorkNotTheArea() {
        Map<Column, Integer> field = field(20, 4);
        for (int z = 0; z < 4; z++) field.put(new Column(0, z), 40);
        regions.update(at("a", 0, "b", 19), field, Phase.SITE, 1);
        Map<String, Integer> w = weights(field);
        assertTrue(Math.abs(w.get("a") - w.get("b")) <= 16, w.toString());
    }

    @Test
    void aSplitStandsWhileEveryBodyHasWork() {
        Map<Column, Integer> field = field(30, 10);
        assertTrue(regions.update(at("a", 0, "b", 29), field, Phase.SITE, 1));
        field.keySet().removeIf(c -> c.x() < 8);
        assertFalse(regions.update(at("a", 25, "b", 3), field, Phase.SITE, 500), "a still has a fair part left; where it stands does not matter");
        assertEquals("a", regions.owner(new Column(10, 0)));
    }

    @Test
    void aBodyWithLittleLeftGetsPartOfTheRestButKeepsWhatItHas() {
        Map<Column, Integer> field = field(30, 10);
        regions.update(at("a", 0, "b", 29), field, Phase.SITE, 1);
        field.keySet().removeIf(c -> c.x() < 14);
        assertTrue(regions.update(at("a", 14, "b", 20), field, Phase.SITE, 500));
        assertEquals("a", regions.owner(new Column(14, 0)));
        Map<String, Integer> w = weights(field);
        assertTrue(Math.abs(w.get("a") - w.get("b")) <= 20, w.toString());
    }

    /**
     * Site bench, three bodies, leaves: the west tree's last five leaves were one body's, five cells from it, when it ran
     * low and the ground was cut again. The cut put them in the slab of a body that had more work there (the middle of the
     * site), sent the one beside them to a part 15 away, and they were left until all three were done in the east and
     * walked 46 ticks back for five breaks.
     */
    @Test
    void aBodyWithLittleLeftKeepsTheCellsBesideItWhenTheGroundIsCutAgain() {
        Map<Column, Integer> field = field(30, 10);
        regions.update(at("a", 0, "b", 29, "c", 15), field, Phase.SITE, 1);
        assertEquals("a", regions.owner(new Column(1, 0)));
        field.keySet().removeIf(c -> c.x() != 1 && c.x() < 10);
        assertTrue(regions.update(at("a", 4, "b", 25, "c", 15), field, Phase.SITE, 500));
        for (int z = 0; z < 10; z++) assertEquals("a", regions.owner(new Column(1, z)), "its last cells, a few steps off");
        // the rest is still cut in three
        assertEquals(java.util.Set.of("a", "b", "c"), weights(field).keySet());
    }

    @Test
    void cellsFarFromABodyWithLittleLeftAreCutAmongAllAsBefore() {
        Map<Column, Integer> field = field(60, 10);
        regions.update(at("a", 0, "b", 59, "c", 30), field, Phase.SITE, 1);
        field.keySet().removeIf(c -> c.x() != 1 && c.x() < 20);
        // a stands 40 columns from its last cells and walks no sooner to them than any other would
        assertTrue(regions.update(at("a", 41, "b", 59, "c", 30), field, Phase.SITE, 500));
        Map<String, Integer> w = weights(field);
        assertTrue(w.values().stream().allMatch(n -> n > 0), w.toString());
        assertEquals(regions.owner(new Column(20, 0)), regions.owner(new Column(1, 0)), "one slab with its neighbours, not held for a body far off");
    }

    @Test
    void inTheStructurePhaseTheNearCellsAreCutAmongAllAsBefore() {
        Map<Column, Integer> field = field(30, 10);
        regions.update(at("a", 0, "b", 29, "c", 15), field, Phase.STRUCTURE, 1);
        field.keySet().removeIf(c -> c.x() != 1 && c.x() < 10);
        assertTrue(regions.update(at("a", 4, "b", 25, "c", 15), field, Phase.STRUCTURE, 500));
        assertEquals(regions.owner(new Column(10, 0)), regions.owner(new Column(1, 0)), "its layer's cells may wait on others: no pin");
    }

    @Test
    void theTailIsNotSplitOverAndOver() {
        Map<Column, Integer> field = field(4, 1);
        regions.update(at("a", 0, "b", 3), field, Phase.SITE, 1);
        field.keySet().removeIf(c -> c.x() < 2);
        assertFalse(regions.update(at("a", 0, "b", 3), field, Phase.SITE, 2), "four cells are not worth a new split");
    }

    @Test
    void aMemberComingOrGoingOrANewPhaseSplitsAgain() {
        Map<Column, Integer> field = field(30, 10);
        regions.update(at("a", 0, "b", 29), field, Phase.SITE, 1);
        assertTrue(regions.update(at("a", 0, "b", 29, "c", 15), field, Phase.SITE, 2));
        assertEquals(3, weights(field).size());
        assertTrue(regions.update(at("a", 0, "c", 15), field, Phase.SITE, 3));
        assertEquals(java.util.Set.of("a", "c"), weights(field).keySet());
        assertTrue(regions.update(at("a", 0, "c", 15), field, Phase.STRUCTURE, 4));
        assertFalse(regions.update(at("a", 0, "c", 15), field, Phase.STRUCTURE, 5));
    }

    @Test
    void moreBodiesThanColumnsStillOwnDistinctParts() {
        Map<Column, Integer> field = field(2, 1);
        regions.update(at("a", 0, "b", 1, "c", 2), field, Phase.SITE, 1);
        assertEquals(2, weights(field).size());
    }

    @Test
    void nothingLeftIsNoSplit() {
        assertFalse(regions.update(at("a", 0), Map.of(), Phase.SITE, 1));
        assertFalse(regions.update(Map.of(), field(2, 2), Phase.SITE, 1));
    }
}
