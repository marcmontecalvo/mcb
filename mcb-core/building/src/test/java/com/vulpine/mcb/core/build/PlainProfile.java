package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.Pool;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What {@link WantKeeper} keeps, worked out from nothing each time: the plain way its answers are checked against. */
record PlainProfile(List<Assignment.Want> wants, Map<Column, Integer> left) {
    static PlainProfile of(Plan plan, Pool pool, Phase phase) {
        Map<Cell, Assignment.Want> wants = new LinkedHashMap<>();
        Map<Column, Integer> left = new LinkedHashMap<>();
        for (BuildTask task : pool.tasks()) {
            left.merge(Column.of(task.cell()), 1, Integer::sum);
            if (task.kind() != BuildTask.Kind.SCAFFOLD && !task.cost().isEmpty()) {
                wants.put(task.cell(), new Assignment.Want(task.cell(), task.cost()));
            }
        }
        if (phase != Phase.SITE) {
            for (PlaceCell cell : plan.places()) {
                if (cell.fluid() || plan.givenUp().contains(cell.cell()) || wants.containsKey(cell.cell())) continue;
                boolean later = phase == Phase.STRUCTURE && !cell.structure();
                wants.put(cell.cell(), new Assignment.Want(cell.cell(), cell.cost(), later));
                if (!later) left.merge(Column.of(cell.cell()), 1, Integer::sum);
            }
            for (var use : plan.uses()) {
                if (use.item() != null && !wants.containsKey(use.cell()) && !use.item().endsWith("_hoe")
                    && !use.item().endsWith("_shovel")) {
                    wants.put(use.cell(), new Assignment.Want(use.cell(), Map.of(use.item(), 1)));
                }
            }
        }
        return new PlainProfile(List.copyOf(wants.values()), Map.copyOf(left));
    }
}
