package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceList;
import com.vulpine.mcb.core.build.order.PlaceStatus;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What each zone has left, worked out again only for the zones the plan changed in. */
final class ZoneKeeper {
    private static final Comparator<Zone> ORDER = Comparator.comparingInt(Zone::x).thenComparingInt(Zone::z);

    /** @param left null when the zone has nothing left that a body places */
    private record Kept(PlaceList.Group group, Crew.ZoneLeft left) {}

    private Map<Zone, Kept> kept = Map.of();
    private boolean keptAllSeen;

    /**
     * @param allSeen every chest has been looked in. A structure cell the job is short for is then not coming: it
     *                must not keep the zone's details from being fetched (one oak slab short of house-large kept a
     *                wing's anvil, stonecutter and pane in the chest while its body stood idle).
     */
    Map<Zone, Crew.ZoneLeft> of(Plan plan, boolean allSeen) {
        Map<Zone, Kept> next = new HashMap<>();
        Map<Zone, Kept> before = allSeen == keptAllSeen ? kept : Map.of();
        plan.placeList().groups().forEach((zone, group) -> {
            Kept k = before.get(zone);
            next.put(zone, k != null && k.group == group ? k : new Kept(group, left(group, plan.givenUp(), allSeen)));
        });
        kept = next;
        keptAllSeen = allSeen;

        Map<Zone, Crew.ZoneLeft> out = new LinkedHashMap<>();
        next.keySet().stream().sorted(ORDER).forEach(zone -> {
            Crew.ZoneLeft left = next.get(zone).left;
            if (left != null) out.put(zone, left);
        });
        return out;
    }

    private static Crew.ZoneLeft left(PlaceList.Group group, Set<Cell> givenUp, boolean allSeen) {
        List<PlaceCell> todo = new ArrayList<>();
        boolean structure = false;
        for (PlaceCell c : group.cells()) {
            if (c.fluid() || givenUp.contains(c.cell())) continue;
            todo.add(c);
            structure |= c.structure() && !(allSeen && c.status() == PlaceStatus.SHORT);
        }
        if (todo.isEmpty()) return null;
        Map<String, Integer> cost = new LinkedHashMap<>();
        Map<String, Integer> unit = new LinkedHashMap<>();
        List<Cell> cells = new ArrayList<>(todo.size());
        for (PlaceCell c : todo) {
            cells.add(c.cell());
            if (structure && !c.structure()) continue;
            c.cost().forEach((item, n) -> {
                cost.merge(item, n, Integer::sum);
                unit.merge(item, n, Math::max);
            });
        }
        return new Crew.ZoneLeft(group.zone(), cells, structure, cost, unit);
    }
}
