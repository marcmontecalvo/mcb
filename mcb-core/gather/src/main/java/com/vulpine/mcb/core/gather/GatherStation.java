package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Places a held station on a free spot. A shared one is placed by one body at a time, and not at all
 * once the job has one; a body's own table ({@link #local}) is nobody else's business.
 */
final class GatherStation extends WorkTask {
    private final SupplyLedger supply;
    private final String item;
    private final ClaimKey kind;
    private final Supplier<Optional<Cell>> existing;
    private final WalkRules rules;
    private final Set<Cell> tried = new HashSet<>();
    private Cell placed;
    private boolean placing;

    private GatherStation(GatherOps ops, SupplyLedger supply, String item, ClaimKey kind,
                          Supplier<Optional<Cell>> existing, WalkRules rules) {
        super(ops);
        this.supply = supply;
        this.item = item;
        this.kind = kind;
        this.existing = existing;
        this.rules = rules;
    }

    static GatherStation shared(GatherOps ops, SupplyLedger supply, String item, Supplier<Optional<Cell>> existing, WalkRules rules) {
        return new GatherStation(ops, supply, item, ClaimKey.zone("gather-station:" + supply.jobId() + ":" + item), existing, rules);
    }

    static GatherStation local(GatherOps ops, SupplyLedger supply, String item, WalkRules rules) {
        return new GatherStation(ops, supply, item, null, Optional::empty, rules);
    }

    /** A free spot by the body that no other owner has claimed, now claimed by it. */
    static Optional<Cell> claimSpot(GatherOps ops, SupplyLedger supply, Set<Cell> tried, long tick) {
        Cell feet = ops.body.pose().cell();
        while (true) {
            Cell spot = supply.spots().near(feet, feet, tried).orElse(null);
            if (spot == null) return Optional.empty();
            if (!ops.board.busy(ClaimKey.cell(spot), tick) && ops.board.take(ClaimKey.station(spot), tick)) return Optional.of(spot);
            tried.add(spot);
        }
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
            if (result.ok() && ops.board.take(ClaimKey.station(placed), tick)) {
                placing = true;
                ops.start(tick, "place_station", placed, () -> ops.body.placeBlock(placed, item));
                return;
            }
            tried.add(placed);
            ops.board.release(ClaimKey.station(placed));
            placed = null;
            placing = false;
        }
        placed = existing.get().orElse(null);
        if (placed != null) {
            done();
            return;
        }
        if (kind != null && !ops.board.take(kind, tick)) {
            defer("station_claimed");
            return;
        }
        if (!ops.body.inventory().has(item, 1)) {
            fail("missing_station_item");
            return;
        }
        placed = claimSpot(ops, supply, tried, tick).orElse(null);
        if (placed == null) fail("no_free_spot");
        else ops.walk(tick, Goal.reachToPlace(placed, item), placed, rules);
    }
}
