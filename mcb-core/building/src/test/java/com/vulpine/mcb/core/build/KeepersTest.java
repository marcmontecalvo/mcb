package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.vulpine.mcb.core.build.order.BuildOrder;
import com.vulpine.mcb.core.build.order.GoldenSite;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceStatus;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.Pool;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** What the crew keeps from one plan to the next is what it would work out from nothing, all through a build. */
class KeepersTest {
    private static final int STEPS = 250;

    static List<String> files() {
        return GoldenSite.files();
    }

    @ParameterizedTest
    @MethodSource("files")
    void theKeptWantsAndZonesAreTheOnesMadeFromNothing(String file) {
        GoldenSite s = new GoldenSite(file);
        Random random = new Random(1031);
        WantKeeper wants = new WantKeeper();
        ZoneKeeper zones = new ZoneKeeper();
        Plan plan = s.plan();
        check(plan, wants, zones, true, file + " at the start");
        for (int step = 0; step < STEPS; step++) {
            String did = s.step(random, plan);
            plan = s.plan();
            // Chests are looked in once and a new one turns up now and then; mostly the answer stays.
            check(plan, wants, zones, step / 20 % 2 == 0, file + " step " + step + ": " + did);
        }
    }

    @Test
    void aKeeperGivenThePlansOfTwoRulesMixesNothingUp() {
        GoldenSite a = new GoldenSite(files().get(0));
        GoldenSite b = new GoldenSite(files().get(1));
        WantKeeper wants = new WantKeeper();
        for (Phase phase : List.of(Phase.STRUCTURE, Phase.DETAILS, Phase.STRUCTURE)) {
            for (GoldenSite s : List.of(a, b, a)) checkWants(s.plan(), wants, phase, "two rules");
        }
    }

    @Test
    void aZoneNothingChangedInIsTheSameObject() {
        GoldenSite s = new GoldenSite("order/house-large.json.gz");
        ZoneKeeper zones = new ZoneKeeper();
        Plan plan = s.plan();
        Map<Zone, Crew.ZoneLeft> before = zones.of(plan, false);
        PlaceCell open = plan.placeList().get(plan.placeList().openRank(0));
        s.place(s.board.index(open.cell()));
        Map<Zone, Crew.ZoneLeft> after = zones.of(s.plan(), false);
        Zone changed = zoneOf(plan, open);
        long same = after.keySet().stream().filter(z -> !z.equals(changed) && after.get(z) == before.get(z)).count();
        assertEquals(before.size() - 1, same, "only the zone it was placed in is worked out again");
        assertSame(after.get(before.keySet().stream().filter(z -> !z.equals(changed)).findFirst().orElseThrow()),
            before.get(before.keySet().stream().filter(z -> !z.equals(changed)).findFirst().orElseThrow()));
    }

    private static void check(Plan plan, WantKeeper wants, ZoneKeeper zones, boolean allSeen, String when) {
        for (Phase phase : Phase.values()) checkWants(plan, wants, phase, when + ", " + phase);
        Map<Zone, Crew.ZoneLeft> want = zones(plan, allSeen);
        Map<Zone, Crew.ZoneLeft> got = zones.of(plan, allSeen);
        assertEquals(want, got, when);
        assertEquals(List.copyOf(want.keySet()), List.copyOf(got.keySet()), when + ": the order of the zones");
    }

    private static void checkWants(Plan plan, WantKeeper keeper, Phase phase, String when) {
        Pool pool = BuildOrder.pool(plan);
        PlainProfile want = PlainProfile.of(plan, pool, phase);
        WantKeeper.Profile got = keeper.of(plan, pool, phase);
        assertEquals(want.wants().size(), got.wants().size(), when);
        for (int i = 0; i < want.wants().size(); i++) {
            assertEquals(want.wants().get(i), got.wants().get(i), when + ", want " + i);
            assertEquals(i, got.wants().position(want.wants().get(i).cell()), when);
        }
        assertEquals(-1, got.wants().position(new Cell(9999, 0, 9999)), when);
        assertEquals(want.left(), got.left(), when);
    }

    private static Zone zoneOf(Plan plan, PlaceCell cell) {
        return plan.placeList().groups().entrySet().stream().filter(e -> e.getValue().cells().contains(cell))
            .findFirst().orElseThrow().getKey();
    }

    /** What {@link ZoneKeeper} keeps, worked out from nothing. */
    private static Map<Zone, Crew.ZoneLeft> zones(Plan plan, boolean allSeen) {
        Map<Zone, List<PlaceCell>> todo = new TreeMap<>(Comparator.comparingInt(Zone::x).thenComparingInt(Zone::z));
        plan.placeList().groups().forEach((zone, group) -> {
            for (PlaceCell c : group.cells()) {
                if (c.fluid() || plan.givenUp().contains(c.cell())) continue;
                todo.computeIfAbsent(zone, z -> new ArrayList<>()).add(c);
            }
        });
        Map<Zone, Crew.ZoneLeft> out = new LinkedHashMap<>();
        todo.forEach((zone, list) -> {
            boolean structure = list.stream()
                .anyMatch(c -> c.structure() && !(allSeen && c.status() == PlaceStatus.SHORT));
            Map<String, Integer> cost = new LinkedHashMap<>();
            Map<String, Integer> unit = new LinkedHashMap<>();
            for (PlaceCell c : list) {
                if (structure && !c.structure()) continue;
                c.cost().forEach((item, n) -> {
                    cost.merge(item, n, Integer::sum);
                    unit.merge(item, n, Math::max);
                });
            }
            out.put(zone, new Crew.ZoneLeft(zone, list.stream().map(PlaceCell::cell).toList(), structure, cost, unit));
        });
        return out;
    }
}
