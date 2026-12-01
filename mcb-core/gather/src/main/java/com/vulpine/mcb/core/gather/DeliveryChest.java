package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** The chest the job puts things into. One that is full or gone is given up and another near home chosen. */
final class DeliveryChest {
    private static final Set<String> CHESTS = Set.of("minecraft:chest", "minecraft:barrel", "minecraft:trapped_chest");
    private static final long REFUSE_TICKS = 1200;
    private static final long LOOK_TICKS = 100;

    private final String jobId;
    private final JobContext context;
    private final SupplyLedger supply;
    private final Map<Cell, Long> refused = new LinkedHashMap<>();
    private Cell chosen;
    private long nextLook;

    DeliveryChest(String jobId, JobContext context, SupplyLedger supply) {
        this.jobId = jobId;
        this.context = context;
        this.supply = supply;
    }

    Cell chosen() { return chosen; }

    void set(Cell cell) {
        chosen = cell;
        refused.remove(cell);
        supply.addContainer(cell);
    }

    /** The chest to use now, chosen near {@code home} when there is none; null when there is none to be had. */
    Cell current(Cell home, long tick) {
        if (chosen != null) {
            String state = context.world().state(chosen);
            if (state != null && BoxSlots.of(state) == 0) refuse(chosen, "not_a_container", tick);
        }
        if (chosen == null && tick >= nextLook) {
            refused.values().removeIf(until -> until <= tick);
            nextLook = tick + LOOK_TICKS;
            context.scan().find(new WorldScan.Query(CHESTS, home, 24, 6, 12, 16)).stream().map(WorldScan.Found::cell)
                .filter(cell -> !refused.containsKey(cell)).findFirst().ifPresent(this::set);
        }
        return chosen;
    }

    void refuse(Cell cell, String why, long tick) {
        refused.put(cell, tick + REFUSE_TICKS);
        if (!cell.equals(chosen)) return;
        chosen = null;
        nextLook = tick;
        context.hub().emit(jobId, "job_chest_given_up", Map.of("cell", cell.text(), "reason", why));
    }
}
