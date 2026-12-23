package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.sim.GoldenWorlds;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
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
        return OrderGoldens.FILES;
    }

    /** A site, its board, and the plan that is kept up beside the one made from nothing. */
    private static final class Site {
        final SimWorld world;
        final Template template;
        final BuildBoard board;
        final PlaceRules kept;
        final Map<String, Integer> items = new HashMap<>();
        final Set<Cell> deferred = new HashSet<>();
        final Set<Cell> scaffolds = new HashSet<>();
        Predicate<Cell> unloaded = c -> false;

        Site(String file, Predicate<Cell> unloaded) {
            JsonObject golden = OrderGoldens.load(file);
            JsonArray snaps = golden.getAsJsonArray("snapshots_zones");
            JsonObject in = snaps.get(0).getAsJsonObject().getAsJsonObject("input");
            this.unloaded = unloaded;
            world = GoldenWorlds.fromJson(in.get("world"));
            template = OrderGoldens.template(golden);
            WorldView seen = c -> this.unloaded.test(c) ? null : world.state(c);
            board = new BuildBoard(template, Facts.vanilla(), seen, BuildBoard.watchBox(template, 1));
            world.watch(board.watch(), board);
            items.putAll(OrderGoldens.inventory(in.getAsJsonObject("inventory")));
            kept = new PlaceRules(board);
        }

        Plan check(String when) {
            Stock stock = Stock.of(Map.copyOf(items));
            Plan got = kept.plan(stock, Set.copyOf(deferred), Set.copyOf(scaffolds));
            same(new FullReplan(board).plan(stock, Set.copyOf(deferred), Set.copyOf(scaffolds)), got, when);
            return got;
        }

        void place(int i) {
            world.set(board.cell(i), board.target(i));
        }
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
        assertEquals(anew.groups().keySet(), list.groups().keySet(), when);
        anew.groups().forEach((zone, g) -> assertEquals(g.cells(), list.groups().get(zone).cells(), when));
    }

    @ParameterizedTest
    @MethodSource("files")
    void theKeptPlanIsTheOneMadeFromNothing(String file) {
        Site s = new Site(file, c -> false);
        Random random = new Random(103);
        List<String> kinds = new ArrayList<>(s.items.keySet());
        Plan plan = s.check("at the start");
        for (int step = 0; step < STEPS; step++) {
            int i = random.nextInt(s.board.size());
            Cell c = s.board.cell(i);
            String did;
            int what = random.nextInt(20);
            if (what < 9 && plan.placeList().openCount() > 0) {
                PlaceList list = plan.placeList();
                did = "placed what the plan has open";
                // A few at once: bodies place in the same tick.
                for (int n = random.nextInt(4); n >= 0; n--) {
                    s.place(s.board.index(list.get(list.openRank(random.nextInt(list.openCount()))).cell()));
                }
            } else if (what < 11) {
                did = "placed " + c;
                s.place(i);
            } else if (what < 14) {
                did = "broke " + c;
                s.world.set(c, "minecraft:air");
            } else if (what == 14) {
                did = "put stone by " + c;
                s.world.set(c.offset(random.nextInt(3) - 1, random.nextInt(3) - 1, random.nextInt(3) - 1), "minecraft:stone");
            } else if (what == 15) {
                did = "put off " + c;
                s.deferred.add(c);
            } else if (what == 16) {
                did = "took up what was put off";
                s.deferred.clear();
            } else if (what == 17 && !kinds.isEmpty()) {
                String item = kinds.get(random.nextInt(kinds.size()));
                did = "ran out of " + item;
                s.items.put(item, 0);
            } else if (what == 18 && !kinds.isEmpty()) {
                String item = kinds.get(random.nextInt(kinds.size()));
                did = "fetched " + item;
                s.items.put(item, 1 + random.nextInt(500));
            } else {
                Cell side = c.offset(random.nextInt(3) - 1, 0, random.nextInt(3) - 1);
                did = "scaffold at " + side;
                s.world.set(side, "minecraft:dirt");
                s.scaffolds.add(side);
            }
            plan = s.check(file + " step " + step + ": " + did);
        }
    }

    @ParameterizedTest
    @MethodSource("files")
    void chunksThatLoadUnannouncedAreRead(String file) {
        Site s = new Site(file, c -> c.x() >= 4);
        s.check("half the site unloaded");
        for (int x = 5; x < 60; x += 5) {
            int edge = x;
            s.unloaded = c -> c.x() >= edge;
            s.check("loaded to x " + edge);
            List<Cell> now = new ArrayList<>();
            for (int i = 0; i < s.board.size(); i++) if (s.board.verdictAt(i) == Verdict.UNKNOWN) now.add(s.board.cell(i));
            s.board.recheck(now);
            s.check("and read again to x " + edge);
        }
    }

    @Test
    void aReaderTooFarBehindReadsEverythingAgain() {
        Site s = new Site("order/house-large.json.gz", c -> false);
        s.check("at the start");
        Cell c = s.board.cell(0);
        long before = s.board.version();
        for (int n = 0; n < 5000; n++) s.world.set(c, n % 2 == 0 ? "minecraft:stone" : "minecraft:air");
        for (int i = 1; i < s.board.size(); i += 3) s.place(i);
        assertTrue(s.board.version() - before > 4096);
        assertTrue(!s.board.changedSince(before, x -> { }), "the changes since then are not all held");
        s.check("after more changes than the board remembers");
    }

    @Test
    void whatDidNotChangeIsTheSameObject() {
        Site s = new Site("order/house-large.json.gz", c -> false);
        Plan first = s.check("at the start");
        assertSame(first.placeList(), s.check("nothing changed").placeList());
        PlaceCell open = first.places().get(first.placeList().openRank(0));
        s.place(s.board.index(open.cell()));
        Plan next = s.check("one placed");
        assertNotSame(first.placeList(), next.placeList());
        assertEquals(open, first.placeList().at(open.cell()), "an older plan keeps what it had");
        long kept = next.places().stream().filter(c -> first.placeList().at(c.cell()) == c).count();
        assertTrue(kept > next.places().size() * 9L / 10, kept + " of " + next.places().size() + " kept");
    }

    @Test
    void aSiblingRemembersItsOwnPlan() {
        Site s = new Site("order/house-large.json.gz", c -> false);
        PlaceRules other = s.kept.sibling();
        Set<Cell> held = Set.of(s.board.cell(3), s.board.cell(40));
        Stock stock = Stock.of(Map.copyOf(s.items));
        for (int i = 0; i < 60; i += 7) {
            s.place(i);
            s.check("the first at " + i);
            same(new FullReplan(s.board).plan(stock, held, Set.of()), other.plan(stock, held, Set.of()), "the sibling at " + i);
        }
    }
}
