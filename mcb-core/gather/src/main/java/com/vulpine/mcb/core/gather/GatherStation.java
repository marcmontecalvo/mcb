package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Places a held station on a free spot. A shared one is placed by one body at a time, and not at all
 * once the job has one; a body's own table ({@link #local}) is nobody else's business.
 */
final class GatherStation extends WorkTask {
    /** From here the places round where it belongs are in sight. */
    private static final int NEAR = 12;
    private final SupplyLedger supply;
    private final GamePack pack;
    private final String item;
    private final ClaimKey kind;
    private final Supplier<Optional<Cell>> existing;
    private final WalkRules rules;
    private final Set<Cell> tried = new HashSet<>();
    private Cell placed;
    private boolean placing;
    private boolean digging;
    /** Where it belongs, when that is not where the body is, and the places there; null for by the body. */
    private Cell by;
    private Function<Set<Cell>, Optional<Cell>> places;
    private boolean coming;

    private GatherStation(GatherOps ops, SupplyLedger supply, GamePack pack, String item, ClaimKey kind,
                          Supplier<Optional<Cell>> existing, WalkRules rules) {
        super(ops);
        this.supply = supply;
        this.pack = pack;
        this.item = item;
        this.kind = kind;
        this.existing = existing;
        this.rules = rules;
    }

    static GatherStation shared(GatherOps ops, SupplyLedger supply, GamePack pack, String item, Supplier<Optional<Cell>> existing,
                                WalkRules rules) {
        return new GatherStation(ops, supply, pack, item, ClaimKey.zone("gather-station:" + supply.jobId() + ":" + item), existing, rules);
    }

    static GatherStation local(GatherOps ops, SupplyLedger supply, GamePack pack, String item, WalkRules rules) {
        return new GatherStation(ops, supply, pack, item, null, Optional::empty, rules);
    }

    /** It belongs there, on one of these places; where that cannot be come to or has no place, the body puts it down by itself. */
    void by(Cell there, Function<Set<Cell>, Optional<Cell>> places) {
        by = there;
        this.places = places;
    }

    /** A free spot by the body that no other owner has claimed, now claimed by it. */
    static Optional<Cell> claimSpot(GatherOps ops, SupplyLedger supply, Set<Cell> tried, long tick) {
        Cell feet = ops.body.pose().cell();
        return claimSpot(ops, supply, taken -> supply.spots().near(feet, feet, taken), tried, tick);
    }

    private static Optional<Cell> claimSpot(GatherOps ops, SupplyLedger supply, Function<Set<Cell>, Optional<Cell>> places,
                                            Set<Cell> tried, long tick) {
        while (true) {
            Cell spot = places.apply(tried).orElse(null);
            if (spot == null) return Optional.empty();
            if (!supply.isProtected(spot) && !ops.board.busy(ClaimKey.cell(spot), tick)
                && ops.board.take(ClaimKey.station(spot), tick)) return Optional.of(spot);
            tried.add(spot);
        }
    }

    Cell cell() { return placed; }

    /**
     * On the way to a spot it stops. Digging a niche and placing are finishing at the clean point: a niche half dug is
     * a hole, and a station placed is the job's to use. A shared station's claims are freed when the worker lets go.
     */
    @Override void wrapUp() {
        if (placing || digging) return;
        ops.cancel();
        stopShort();
    }

    @Override void advance(long tick) {
        if (ops.active()) {
            var result = ops.poll(tick);
            if (result == null || (coming ? !came(result) : !settled(result, tick))) return;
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
        if (by != null && ops.body.pose().distanceTo(by) > NEAR) {
            coming = true;
            ops.walk(tick, Goal.near(by, 4, 4), by, rules.withPurpose(WalkPurpose.STATION));
            return;
        }
        placed = by == null ? null : claimSpot(ops, supply, places, tried, tick).orElse(null);
        if (placed != null) {
            ops.walk(tick, Goal.reachToPlace(placed, item), placed, rules.withPurpose(WalkPurpose.STATION));
            return;
        }
        placed = claimSpot(ops, supply, tried, tick).orElse(null);
        // In a shaft or a tunnel the wall is nearer than any open place on another level.
        if ((placed == null || placed.y() != ops.body.pose().cell().y()) && dig(tick, () -> Niche.beside(ops, supply, pack, item, tried, ops.needed()))) return;
        if (placed != null) ops.walk(tick, Goal.reachToPlace(placed, item), placed, rules.withPurpose(WalkPurpose.STATION));
        // With no open place and no wall that spares them, a spared tool is worn: the station cannot be done without.
        // The last uses of a tool the plan makes anew are worth more than the seconds a hand takes, and with no tool left
        // at all the wall is dug by hand too.
        else if (!dig(tick, () -> Niche.beside(ops, supply, pack, item, tried, ops.replaced))
            && !dig(tick, () -> Niche.byHand(ops, supply, pack, item, tried))) fail("no_free_spot");
    }

    /** The walk to where it belongs ended; false when it is to be asked again. */
    private boolean came(GatherOps.Result result) {
        coming = false;
        if (!result.ok() && Action.hindered(result.reason())) {
            defer(result.reason());
            return false;
        }
        if (!result.ok()) by = null;
        return true;
    }

    /** What was done at the spot ended; true when another spot is to be chosen. */
    private boolean settled(GatherOps.Result result, long tick) {
        if (result.ok() && placing) {
            done();
            return false;
        }
        if (result.ok() && digging) {
            digging = false;
            place(tick);
            return false;
        }
        if (result.ok() && ops.board.take(ClaimKey.station(placed), tick)) {
            place(tick);
            return false;
        }
        boolean hindered = !result.ok() && !placing && !digging && Action.hindered(result.reason());
        // A walk another body, another job's cells or the clock cut short says nothing of the spot: it is asked again.
        if (!hindered) tried.add(placed);
        ops.board.release(ClaimKey.station(placed));
        placed = null;
        placing = false;
        digging = false;
        if (hindered) defer(result.reason());
        return !hindered;
    }

    private boolean dig(long tick, Supplier<Optional<Niche>> wall) {
        var niche = wall.get().orElse(null);
        // A wall cell another body holds is passed over like a spot it holds: the next wall may be free.
        while (niche != null && !ops.board.take(ClaimKey.station(niche.cell()), tick)) {
            tried.add(niche.cell());
            niche = wall.get().orElse(null);
        }
        if (niche == null) return false;
        if (placed != null) ops.board.release(ClaimKey.station(placed));
        placed = niche.cell();
        digging = true;
        var tool = niche.tool();
        ops.start(tick, "dig_station_niche", placed, () -> ops.body.breakBlock(placed, tool));
        return true;
    }

    private void place(long tick) {
        placing = true;
        ops.start(tick, "place_station", placed, () -> ops.body.placeBlock(placed, item));
    }
}
