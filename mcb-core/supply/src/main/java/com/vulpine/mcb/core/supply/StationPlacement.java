package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Gets the job its one crafting table (see API.md): DONE as soon as {@code ledger.station} has
 * one, whoever placed it. If another body holds the placement it waits (RUNNING); otherwise it
 * takes a spot from {@code ledger.spots()}, claims it while it walks and places there. A spot
 * that cannot be used (protected, claimed, blocked, unreachable) is added to {@code taken} and
 * another is asked for, up to {@link #SPOT_TRIES} placements, then FAILED {@code no_free_spot}.
 */
final class StationPlacement implements Task {
    static final int SPOT_TRIES = 4;
    static final String NO_TABLE = "no_table";
    private static final int MAX_ASKS = 32;
    private static final long CLAIM_TTL = 20;
    private static final Recipe.Station KIND = Recipe.Station.CRAFTING_TABLE;

    private enum Phase { CHOOSE, WALK, PLACE }

    private final SupplyLedger ledger;
    private final Body body;
    private final Set<Cell> taken = new TreeSet<>();
    private Status status = Status.RUNNING;
    private String reason = "";
    private Phase phase = Phase.CHOOSE;
    private Cell spot;
    private Action action;
    private int tries;

    StationPlacement(SupplyLedger ledger, Body body) {
        this.ledger = ledger;
        this.body = body;
    }

    @Override
    public Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        for (int i = 0; i < 4 && status == Status.RUNNING; i++) {
            if (action == null && ledger.station(KIND).isPresent()) {
                release();
                status = Status.DONE;
            } else if (spot == null) {
                if (!choose(tick)) return status;
            } else if (!holdSpot(ledger, body, spot, tick)) {
                spotFailed(); // the claim lapsed and someone else took the spot
            } else if (!proceed(tick)) {
                return status;
            }
        }
        return status;
    }

    @Override
    public String reason() {
        return reason;
    }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        if (action != null && action.status() == Action.Status.RUNNING) body.cancel();
        release();
        fail("cancelled");
    }

    /** Picks and claims a spot; false when the tick must stop (waiting for another body, or ended). */
    private boolean choose(long tick) {
        if (ledger.placing(KIND, body.id(), tick).isPresent()) return false; // another body is placing it
        if (Crafting.spareTable(ledger, body.id()) == 0) return fail(NO_TABLE);
        if (tries >= SPOT_TRIES) return fail(Crafting.NO_SPOT);
        Optional<Cell> found = claimSpot(ledger, body, taken, tick);
        if (found.isEmpty()) return fail(Crafting.NO_SPOT);
        spot = found.get();
        ledger.markPlacing(KIND, spot);
        phase = Phase.WALK;
        return true;
    }

    /**
     * A spot from {@code ledger.spots()} by the job's chests, claimed ({@code ClaimKey.station}) for {@code body} while it
     * walks there and places; the caller renews the claim each tick with {@link #holdSpot}. A protected or claimed
     * spot is added to {@code taken} and another is asked for. Empty when none is left.
     */
    static Optional<Cell> claimSpot(SupplyLedger ledger, Body body, Set<Cell> taken, long tick) {
        for (int asks = 0; asks < MAX_ASKS; asks++) {
            Optional<Cell> found = ledger.spots().near(center(ledger, body), body.pose().cell(), taken);
            if (found.isEmpty()) return found;
            Cell c = found.get();
            if (!ledger.isProtected(c) && holdSpot(ledger, body, c, tick)) return found;
            taken.add(c);
        }
        return Optional.empty();
    }

    /** Keeps {@code body}'s claim on the spot; false when it lapsed and someone else took it. */
    static boolean holdSpot(SupplyLedger ledger, Body body, Cell spot, long tick) {
        return ledger.claims().claim(ClaimKey.station(spot), body.id(), tick, CLAIM_TTL);
    }

    static void releaseSpot(SupplyLedger ledger, Body body, Cell spot) {
        ledger.claims().release(ClaimKey.station(spot), body.id());
    }

    /** Walks, then places; false while an action runs. */
    private boolean proceed(long tick) {
        if (action == null) {
            action = phase == Phase.WALK ? body.goTo(Goal.reachToPlace(spot, KIND.block()), ledger.walkRules().withPurpose(WalkPurpose.STATION))
                : body.placeBlock(spot, KIND.block());
        }
        if (action.status() == Action.Status.RUNNING) return false;
        Action done = action;
        action = null;
        if (done.status() == Action.Status.FAILED) {
            // Busy, or a walk another body, another job's cells or the clock cut short says nothing of the spot: the
            // same spot is asked again next tick.
            if (done.reason().equals("busy") || Action.hindered(done.reason())) return false;
            spotFailed();
            return true;
        }
        if (phase == Phase.WALK) {
            phase = Phase.PLACE;
            return true;
        }
        ledger.noteStation(KIND, spot);
        release();
        status = Status.DONE;
        return true;
    }

    private void spotFailed() {
        taken.add(spot);
        tries++;
        release();
        phase = Phase.CHOOSE;
    }

    /** Frees the claim and the pending marker of the spot in hand. */
    private void release() {
        if (spot == null) return;
        ledger.clearPlacing(KIND, spot);
        releaseSpot(ledger, body, spot);
        spot = null;
    }

    private boolean fail(String why) {
        status = Status.FAILED;
        reason = why;
        return false;
    }

    /** The nearest known container (stations go by the supply chests), else where the body stands. */
    private static Cell center(SupplyLedger ledger, Body body) {
        return ledger.containers().stream()
            .min(Comparator.comparingDouble((CrewStock.Container c) -> body.pose().distanceTo(c.cell()))
                .thenComparing(CrewStock.Container::cell))
            .map(CrewStock.Container::cell).orElse(body.pose().cell());
    }
}
