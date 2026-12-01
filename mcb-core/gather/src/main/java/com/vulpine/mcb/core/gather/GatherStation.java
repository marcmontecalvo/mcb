package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.Set;

final class GatherStation extends WorkTask {
    private final SupplyLedger supply;
    private final String item;
    private final ClaimKey kind;
    private final WalkRules rules;
    private final Set<Cell> tried = new HashSet<>();
    private Cell placed;
    private boolean placing;

    GatherStation(GatherOps ops, SupplyLedger supply, String item, WalkRules rules) {
        super(ops);
        this.supply = supply;
        this.item = item;
        this.rules = rules;
        this.kind = ClaimKey.zone("gather-station:" + supply.jobId() + ":" + item);
    }

    Cell cell() { return placed; }

    @Override void advance(long tick) {
        if (ops.active()) {
            var result = ops.poll(tick);
            if (result == null) return;
            if (result.ok() && placing) {
                done();
                return;
            }
            if (result.ok() && ops.board.owns(ClaimKey.station(placed), tick)) {
                placing = true;
                ops.start(tick, "place_station", placed, () -> ops.body.placeBlock(placed, item));
                return;
            }
            tried.add(placed);
            ops.board.release(ClaimKey.station(placed));
            placed = null;
            placing = false;
        }
        if (!ops.board.take(kind, tick)) {
            ops.idle(tick, "station_claimed", false);
            return;
        }
        if (!ops.body.inventory().has(item, 1)) {
            fail("missing_station_item");
            return;
        }
        Cell feet = ops.body.pose().cell();
        while (true) {
            Cell candidate = supply.spots().near(feet, feet, tried).orElse(null);
            if (candidate == null) {
                fail("no_free_spot");
                return;
            }
            if (!ops.board.take(ClaimKey.station(candidate), tick)) {
                tried.add(candidate);
                continue;
            }
            placed = candidate;
            ops.walk(tick, Goal.reachToPlace(candidate, item), candidate, rules);
            return;
        }
    }
}
