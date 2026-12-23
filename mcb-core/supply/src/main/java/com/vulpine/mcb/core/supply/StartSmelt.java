package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.supply.SmeltPlan.Load;
import com.vulpine.mcb.core.supply.SmeltPlan.Order;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Starts an {@link Order} and walks away, as a player does: one trip to the chests for the input, the fuel and the
 * furnaces to place (made from cobblestone at the table when there are none), then each load into a free furnace of
 * the crew's, or one it places at a free spot ({@link StationPlacement#claimSpot}). A loaded furnace is a batch of the
 * job's ({@link Furnaces}) that cooks on while the build goes on; {@link FinishSmelt} comes back for it.
 *
 * <p>DONE once every load it could make is in; a load it cannot make after one went in ends it DONE too (what is
 * loaded cooks). FAILED with {@link #NO_INPUT} when nothing to load came, {@link #NO_FURNACE} (or
 * {@code furnace_occupied}) when no furnace could be had, {@link Crafting#NO_SPOT} when none could be placed.
 */
public final class StartSmelt implements Task {
    public static final String NO_INPUT = "missing_smelting_input";
    public static final String NO_FURNACE = "no_furnace";
    public static final String OCCUPIED = "furnace_occupied";
    private static final int MAX_DECISIONS = 16;

    private enum Phase { CRAFT, FETCH, CHOOSE, TO_SPOT, PLACE, TO_FURNACE, PEEK, LOAD, FUEL }

    private final SupplyLedger ledger;
    private final Body body;
    private final Order order;
    private final int cookTicks;
    private final Set<Cell> taken = new TreeSet<>();
    private Status status = Status.RUNNING;
    private String reason = "";
    private Phase phase = Phase.CRAFT;
    private Crafting crafting;
    private Fetch fetch;
    private Action action;
    private int next;
    private int started;
    private int tries;
    /** Why the next load found no furnace: none, or the one it walked to held someone else's work. */
    private String noFurnace = NO_FURNACE;
    private Cell spot;
    private Batch batch;
    private int loading;
    private int fueling;
    private FurnaceState lastState;
    private String lastReason = "";

    public StartSmelt(SupplyLedger ledger, Body body, Order order) {
        this.ledger = ledger;
        this.body = body;
        this.order = order;
        this.cookTicks = Math.max(1, order.recipe().cookTicks() / Station.FURNACE.cookSpeed());
    }

    @Override
    public Status tick(long tick) {
        for (int i = 0; i < MAX_DECISIONS && status == Status.RUNNING; i++) {
            if (!step(tick)) break;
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
        action = null;
        if (fetch != null) fetch.cancel();
        if (crafting != null) crafting.cancel();
        end(Status.FAILED, "cancelled");
    }

    private boolean step(long tick) {
        if (spot != null && !StationPlacement.holdSpot(ledger, body, spot, tick)) return spotFailed();
        if (batch != null && !ledger.furnaces().hold(batch, tick)) return lost(NO_FURNACE);
        return switch (phase) {
            case CRAFT -> craft(tick);
            case FETCH -> fetch(tick);
            case CHOOSE -> choose(tick);
            case TO_SPOT -> act(() -> body.goTo(Goal.reachToPlace(spot, SmeltPlan.FURNACE), ledger.walkRules().withPurpose(WalkPurpose.SMELT)),
                this::spotFailed, () -> phase = Phase.PLACE);
            case PLACE -> act(() -> body.placeBlock(spot, SmeltPlan.FURNACE), this::spotFailed, () -> placed(tick));
            case TO_FURNACE -> act(() -> body.goTo(Goal.reachToUse(batch.cell), ledger.walkRules().withPurpose(WalkPurpose.SMELT)),
                () -> lost(lastReason), () -> phase = Phase.PEEK);
            case PEEK -> act(() -> body.furnace(batch.cell, FurnaceOrder.peek()), () -> lost(lastReason),
                () -> peeked(tick));
            case LOAD -> act(() -> body.furnace(batch.cell, FurnaceOrder.load(order.ingredient(), loading)),
                () -> lost(lastReason), () -> phase = fueling > 0 ? Phase.FUEL : finishLoad(tick));
            case FUEL -> act(() -> body.furnace(batch.cell, FurnaceOrder.fuel(order.fuel(), fueling)),
                () -> lost(lastReason), () -> phase = finishLoad(tick));
        };
    }

    // ---- the furnaces, then the trip to the chests ----

    /**
     * Makes the furnaces still to place that no spare one carried or in the chests covers, from cobblestone at the
     * table, before the trip: the job's own furnaces are never the ones taken. Ends FAILED when none can be had.
     */
    private boolean craft(long tick) {
        if (crafting == null) {
            int need = Math.max(0, order.place() - spareFurnaces());
            int fromChests = spareFurnacesInChests(need);
            int toCraft = Math.max(0, need - fromChests);
            if (toCraft == 0) {
                phase = Phase.FETCH;
                return true;
            }
            Map<String, Integer> hold = new LinkedHashMap<>();
            hold.merge(order.ingredient(), order.count(), Integer::sum);
            hold.merge(order.fuel(), order.fuelCount(), Integer::sum);
            crafting = Crafting.start(ledger, body, Map.of(SmeltPlan.FURNACE, toCraft), hold,
                Set.copyOf(List.of(order.ingredient(), order.fuel(), SmeltPlan.FURNACE)), tick);
            if (crafting == null) {
                if (ledger.furnaces().free(tick).isEmpty() && spareFurnaces() == 0 && fromChests == 0) {
                    return end(Status.FAILED, NO_FURNACE);
                }
                phase = Phase.FETCH;
                return true;
            }
        }
        Status s = crafting.tick(tick);
        if (s == Status.RUNNING) return false;
        String why = crafting.reason();
        crafting = null;
        if (s == Status.FAILED && ledger.furnaces().free(tick).isEmpty() && spareFurnaces() == 0
            && spareFurnacesInChests(order.place()) == 0) {
            return end(Status.FAILED, Crafting.NO_SPOT.equals(why) ? Crafting.NO_SPOT : NO_FURNACE);
        }
        phase = Phase.FETCH;
        return true;
    }

    /** Carries the spare furnaces from the chests, the input and the fuel in one trip. */
    private boolean fetch(long tick) {
        if (fetch == null) {
            Map<String, Integer> carry = new LinkedHashMap<>();
            int stocked = spareFurnacesInChests(Math.max(0, order.place() - spareFurnaces()));
            if (stocked > 0) carry.put(SmeltPlan.FURNACE, body.inventory().count(SmeltPlan.FURNACE) + stocked);
            carry.merge(order.ingredient(), order.count(), Integer::sum);
            carry.merge(order.fuel(), order.fuelCount(), Integer::sum);
            fetch = new Fetch(ledger, body, Map.of()).withoutCrafting().spare(t -> carry)
                .keep(List.of(order.ingredient(), order.fuel(), SmeltPlan.FURNACE));
        }
        Status s = fetch.tick(tick);
        if (s == Status.RUNNING) return false;
        String why = fetch.reason();
        fetch = null;
        if (body.inventory().count(order.ingredient()) == 0) return end(Status.FAILED, s == Status.FAILED ? why : NO_INPUT);
        phase = Phase.CHOOSE;
        return true;
    }

    /** Furnaces the body carries beyond what the job places (what the chests and the crew's others hold covers it first). */
    private int spareFurnaces() {
        return Crafting.spareCarried(ledger, body.id(), SmeltPlan.FURNACE);
    }

    /** Up to {@code need} of the furnaces in the chests that the crew holds beyond what the job places. */
    private int spareFurnacesInChests(int need) {
        int stored = ledger.stored().getOrDefault(SmeltPlan.FURNACE, 0);
        int all = stored;
        for (String b : ledger.bodies()) all += ledger.carried(b).count(SmeltPlan.FURNACE);
        int totalSpare = Math.max(0, all - ledger.need().getOrDefault(SmeltPlan.FURNACE, 0));
        int moreSpare = Math.max(0, totalSpare - spareFurnaces());
        return Math.min(need, Math.min(stored, moreSpare));
    }

    // ---- one load ----

    /** The next load's furnace: a free one of the crew's, else a spot for one the body carries. */
    private boolean choose(long tick) {
        if (next >= order.loads().size()) return end(Status.DONE, "");
        if (body.inventory().count(order.ingredient()) == 0) return over(NO_INPUT);
        Optional<Cell> free = ledger.furnaces().free(body.pose().cell(), tick);
        if (free.isPresent()) return open(free.get(), tick);
        if (spareFurnaces() == 0) return over(noFurnace);
        if (tries >= StationPlacement.SPOT_TRIES) return over(Crafting.NO_SPOT);
        Optional<Cell> found = StationPlacement.claimSpot(ledger, body, taken, tick);
        if (found.isEmpty()) return over(Crafting.NO_SPOT);
        spot = found.get();
        phase = Phase.TO_SPOT;
        return true;
    }

    private boolean placed(long tick) {
        Cell at = spot;
        releaseSpot();
        taken.add(at);
        ledger.furnaces().note(at);
        return open(at, tick);
    }

    /** A spot that cannot take the furnace is left for the next one. */
    private boolean spotFailed() {
        taken.add(spot);
        tries++;
        releaseSpot();
        phase = Phase.CHOOSE;
        return true;
    }

    private void releaseSpot() {
        if (spot == null) return;
        StationPlacement.releaseSpot(ledger, body, spot);
        spot = null;
    }

    private boolean open(Cell cell, long tick) {
        batch = ledger.furnaces().open(cell, order.recipe(), order.ingredient(), order.fuel(), body.id(), tick);
        phase = Phase.TO_FURNACE;
        return true;
    }

    /** Someone else's work in the furnace: left alone, and the load goes to another one. */
    private boolean peeked(long tick) {
        FurnaceState state = lastState;
        if (state == null || !state.input().empty() || !state.output().empty()) {
            ledger.furnaces().occupied(batch.cell, tick);
            batch = null;
            noFurnace = OCCUPIED;
            phase = Phase.CHOOSE;
            return true;
        }
        Load load = order.loads().get(next);
        ItemFacts facts = ledger.facts();
        String fuel = order.fuel();
        int perFuel = facts.fuelTicks(fuel);
        FurnaceState.Slot slot = state.fuel();
        boolean ours = slot.empty() || fuel.equals(slot.item());
        int inSlot = slot.empty() ? 0 : facts.fuelTicks(slot.item()) * slot.count();
        int room = facts.stackSize(fuel) - (slot.empty() ? 0 : slot.count());
        int have = body.inventory().count(order.ingredient());
        int fuelHave = body.inventory().count(fuel);
        boolean same = fuel.equals(order.ingredient());
        for (int n = Math.min(load.count(), have); n > 0; n--) {
            int need = Math.max(0, Math.ceilDiv(n * cookTicks - inSlot, perFuel));
            if (need > 0 && (!ours || need > room)) continue;
            if (same ? n + need > have : need > fuelHave) continue;
            loading = n;
            fueling = need;
            phase = Phase.LOAD;
            return true;
        }
        if (!ours) {
            // Someone else's fuel that cannot cook the load, and nothing of ours goes in with it: left alone as occupied.
            ledger.furnaces().occupied(batch.cell, tick);
            batch = null;
            noFurnace = OCCUPIED;
            phase = Phase.CHOOSE;
            return true;
        }
        return over(NO_INPUT); // no fuel that burns long enough came: the batch goes with the end
    }

    /** The load is in and burning: the batch cooks on its own from here. */
    private Phase finishLoad(long tick) {
        FurnaceState state = lastState;
        batch.count = state == null || state.input().empty() ? loading : state.input().count();
        batch.readyTick = tick + (long) batch.count * cookTicks;
        batch.busy = false;
        batch = null;
        started++;
        next++;
        return Phase.CHOOSE;
    }

    /** The batch in hand cannot be loaded: it is dropped ({@link #end}) and the task fails with {@code why}. */
    private boolean lost(String why) {
        return end(Status.FAILED, why);
    }

    /** No more loads can be made: DONE when one went in (it cooks), else FAILED with {@code why}. */
    private boolean over(String why) {
        return started > 0 ? end(Status.DONE, "") : end(Status.FAILED, why);
    }

    // ---- running body actions ----

    /**
     * Runs the body action {@code start} makes: false while it runs. A busy or hindered body is asked again next
     * tick; a failure runs {@code failed} (its reason in {@link #lastReason}), a success {@code done} (the furnace
     * it saw in {@link #lastState}).
     */
    private boolean act(Supplier<Action> start, BooleanSupplier failed, Runnable done) {
        if (action == null) action = start.get();
        if (action.status() == Action.Status.RUNNING) return false;
        Action ended = action;
        action = null;
        if (ended.status() == Action.Status.FAILED) {
            if (ended.reason().equals("busy") || Action.hindered(ended.reason())) return false;
            lastReason = ended.reason();
            return failed.getAsBoolean();
        }
        lastState = ended.furnace().orElse(null);
        done.run();
        return true;
    }

    /** Always false: the tick loop stops when the task ended. Nothing is left claimed or half-loaded. */
    private boolean end(Status to, String why) {
        // A batch still in hand is not loaded yet (a loaded one is let go at once): it goes.
        if (batch != null) ledger.furnaces().close(batch.cell);
        batch = null;
        releaseSpot();
        status = to;
        reason = why;
        return false;
    }
}
