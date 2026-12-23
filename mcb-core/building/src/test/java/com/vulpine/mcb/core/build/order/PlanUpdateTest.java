package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * One {@link PlaceRules} kept through a whole build answers every time what {@link FullReplan} works out from nothing:
 * blocks placed and broken anywhere, chunks loading unannounced, cells put off and taken up again, items coming and
 * going, scaffolds.
 */
class PlanUpdateTest {
    private static final int STEPS = 250;

    static List<String> files() {
        return GoldenSite.files();
    }

    /** The kept plan, once it is found to be the one made from nothing. */
    private static Plan check(GoldenSite s, String when) {
        Plan got = s.plan();
        same(new FullReplan(s.board).plan(s.stock(), Set.copyOf(s.deferred), Set.copyOf(s.scaffolds)), got, when);
        return got;
    }

    private static void same(Plan want, Plan got, String when) {
        assertEquals(want.places().size(), got.places().size(), when);
        for (int i = 0; i < want.places().size(); i++) {
            assertEquals(want.places().get(i), got.places().get(i), when + ", place " + i);
        }
        assertEquals(want, got, when);
        assertEquals(List.copyOf(want.remaining().keySet()), List.copyOf(got.remaining().keySet()), when);
        assertEquals(List.copyOf(want.shortfall().keySet()), List.copyOf(got.shortfall().keySet()), when);

        PlaceList anew = PlaceList.of(new ArrayList<>(want.places()));
        PlaceList list = got.placeList();
        assertEquals(anew.structureCount(), list.structureCount(), when);
        assertEquals(anew.openCount(), list.openCount(), when);
        for (int n = 0; n < anew.openCount(); n++) assertEquals(anew.openRank(n), list.openRank(n), when);
        for (PlaceCell c : want.places()) assertEquals(c, list.at(c.cell()), when);
        for (int rank = 0; rank < list.size(); rank++) {
            int row = list.rowAt(rank);
            assertEquals(row, list.row(list.get(rank).cell()), when);
            assertTrue(row >= 0 && row < list.rowCount(), when);
        }
        assertEquals(anew.groups().keySet(), list.groups().keySet(), when);
        anew.groups().forEach((zone, g) -> assertEquals(g.cells(), list.groups().get(zone).cells(), when));
    }

    @ParameterizedTest
    @MethodSource("files")
    void theKeptPlanIsTheOneMadeFromNothing(String file) {
        GoldenSite s = new GoldenSite(file);
        Random random = new Random(103);
        Plan plan = check(s, "at the start");
        for (int step = 0; step < STEPS; step++) {
            String did = s.step(random, plan);
            plan = check(s, file + " step " + step + ": " + did);
        }
    }

    @ParameterizedTest
    @MethodSource("files")
    void chunksThatLoadUnannouncedAreRead(String file) {
        GoldenSite s = new GoldenSite(file, c -> c.x() >= 4);
        check(s, "half the site unloaded");
        for (int x = 5; x < 60; x += 5) {
            int edge = x;
            s.unloaded = c -> c.x() >= edge;
            check(s, "loaded to x " + edge);
            List<Cell> now = new ArrayList<>();
            for (int i = 0; i < s.board.size(); i++) if (s.board.verdictAt(i) == Verdict.UNKNOWN) now.add(s.board.cell(i));
            s.board.recheck(now);
            check(s, "and read again to x " + edge);
        }
    }

    @Test
    void aReaderTooFarBehindReadsEverythingAgain() {
        GoldenSite s = new GoldenSite("order/house-large.json.gz");
        check(s, "at the start");
        Cell c = s.board.cell(0);
        long before = s.board.version();
        for (int n = 0; n < 5000; n++) s.world.set(c, n % 2 == 0 ? "minecraft:stone" : "minecraft:air");
        for (int i = 1; i < s.board.size(); i += 3) s.place(i);
        assertTrue(s.board.version() - before > 4096);
        assertTrue(!s.board.changedSince(before, x -> { }), "the changes since then are not all held");
        check(s, "after more changes than the board remembers");
    }

    @Test
    void whatDidNotChangeIsTheSameObject() {
        GoldenSite s = new GoldenSite("order/house-large.json.gz");
        Plan first = check(s, "at the start");
        assertSame(first.placeList(), check(s, "nothing changed").placeList());
        PlaceCell open = first.places().get(first.placeList().openRank(0));
        s.place(s.board.index(open.cell()));
        Plan next = check(s, "one placed");
        assertNotSame(first.placeList(), next.placeList());
        assertEquals(open, first.placeList().at(open.cell()), "an older plan keeps what it had");
        long kept = next.places().stream().filter(c -> first.placeList().at(c.cell()) == c).count();
        assertTrue(kept > next.places().size() * 9L / 10, kept + " of " + next.places().size() + " kept");
    }

    @Test
    void aSiblingRemembersItsOwnPlan() {
        GoldenSite s = new GoldenSite("order/house-large.json.gz");
        PlaceRules other = s.kept.sibling();
        Set<Cell> held = Set.of(s.board.cell(3), s.board.cell(40));
        for (int i = 0; i < 60; i += 7) {
            s.place(i);
            check(s, "the first at " + i);
            same(new FullReplan(s.board).plan(s.stock(), held, Set.of()), other.plan(s.stock(), held, Set.of()),
                "the sibling at " + i);
        }
    }
}
