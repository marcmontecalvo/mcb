package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What a fetch does when chests cannot give an item but a recipe can make it (see API.md): carry
 * the plan's raw inputs (a nested {@link Fetch}, so trips, reservations and room making are
 * reused), get the job's shared crafting table when a step needs one ({@link StationPlacement}),
 * then run the steps in plan order. The pool a plan may use is what the body carries plus the
 * stock it may take, minus what the job still has to place, so crafting never eats the job's
 * own materials. Only hands and the table are used here: smelting takes minutes and a fire to tend,
 * which is the gather unit's work, not a step of a fetch. Ends DONE after the last step; FAILED when
 * a step fails (the fetch re-plans) or {@link #NO_PLAN}/{@link #NO_SPOT} say it is pointless.
 */
final class Crafting implements Task {
    static final String NO_PLAN = "no_plan";
    static final String NO_SPOT = "no_free_spot";
    private static final Set<Station> USABLE = EnumSet.of(Station.INVENTORY, Station.CRAFTING_TABLE);
    private static final int MAX_DECISIONS = 16;

    private enum Phase { INPUTS, STATION, STEPS }

    private final SupplyLedger ledger;
    private final Body body;
    private final Map<String, Integer> remaining;
    private final Set<String> held;
    private final Set<String> keep;
    private CraftPlan plan;
    private Status status = Status.RUNNING;
    private String reason = "";
    private Phase phase = Phase.INPUTS;
    private Fetch inputs;
    private StationPlacement placement;
    private Action action;
    private int index;
    private boolean walked;

    private Crafting(SupplyLedger ledger, Body body, Map<String, Integer> remaining, Set<String> held,
                     Set<String> keep, CraftPlan plan) {
        this.ledger = ledger;
        this.body = body;
        this.remaining = remaining;
        this.held = held;
        this.keep = keep;
        this.plan = plan;
    }

    // ---- planning (also what cannotGet and unobtainable judge by) ----

    /** What the pool leaves after the job's need is kept back (counts that reach zero are dropped). */
    static Map<String, Integer> spare(Map<String, Integer> pool, Map<String, Integer> need) {
        Map<String, Integer> out = new TreeMap<>();
        pool.forEach((item, n) -> {
            int left = n - need.getOrDefault(item, 0);
            if (left > 0) out.put(item, left);
        });
        return out;
    }

    /**
     * Carried plus (when {@code stock}) takeable stock, without the {@code held} items, minus the need.
     * {@code brought} is what the body fetched for a plan: that much of an item is usable even
     * though the need covers it, since the plan itself judged it spare.
     */
    private static Map<String, Integer> pool(SupplyLedger ledger, String bodyId, Collection<String> held,
                                             boolean stock, Map<String, Integer> brought, long tick) {
        Map<String, Integer> carried = ledger.carried(bodyId).counts();
        Map<String, Integer> pool = new TreeMap<>(carried);
        if (stock) {
            for (CrewStock.Container c : ledger.containers()) {
                for (String item : c.contents().keySet()) {
                    int n = ledger.available(c.cell(), item, bodyId, tick);
                    if (n > 0) pool.merge(item, n, Integer::sum);
                }
            }
        }
        held.forEach(pool::remove);
        Map<String, Integer> out = spare(pool, ledger.need());
        brought.forEach((item, n) -> {
            int usable = Math.min(carried.getOrDefault(item, 0), n);
            if (pool.containsKey(item) && usable > out.getOrDefault(item, 0)) out.put(item, usable);
        });
        return out;
    }

    /** Tables the body carries beyond what the job places: the one it may put down as the station. */
    static int spareTable(SupplyLedger ledger, String bodyId) {
        return Math.max(0, ledger.carried(bodyId).count(ItemIds.CRAFTING_TABLE)
            - ledger.need().getOrDefault(ItemIds.CRAFTING_TABLE, 0));
    }

    /**
     * The plan for {@code want} out of {@code pool}. When it needs a table and none stands, none
     * is being placed and the body has none to spare, a table is planned first (planks in the 2x2
     * grid, or one from stock); a table that cannot be had shows up in {@code missing}.
     */
    static CraftPlan plan(SupplyLedger ledger, String bodyId, Map<String, Integer> want, Map<String, Integer> pool,
                          long tick) {
        CraftPlan plan = ledger.recipes().plan(want, pool, USABLE);
        if (!plan.stations().contains(Station.CRAFTING_TABLE) || want.containsKey(ItemIds.CRAFTING_TABLE)
            || ledger.station(Station.CRAFTING_TABLE).isPresent()
            || ledger.placing(Station.CRAFTING_TABLE, bodyId, tick).isPresent()
            || spareTable(ledger, bodyId) > 0) {
            return plan;
        }
        Map<String, Integer> withTable = new LinkedHashMap<>();
        withTable.put(ItemIds.CRAFTING_TABLE, 1);
        withTable.putAll(want);
        return ledger.recipes().plan(withTable, pool, USABLE);
    }

    /** What of {@code want} cannot be made from {@code pool}: all of it when the table it needs cannot be had. */
    static Map<String, Integer> missing(SupplyLedger ledger, String bodyId, Map<String, Integer> want,
                                        Map<String, Integer> pool, long tick) {
        CraftPlan plan = plan(ledger, bodyId, want, pool, tick);
        return noTable(plan, want) ? new LinkedHashMap<>(want) : plan.missing();
    }

    private static boolean noTable(CraftPlan plan, Map<String, Integer> want) {
        return plan.missing().containsKey(ItemIds.CRAFTING_TABLE) && !want.containsKey(ItemIds.CRAFTING_TABLE);
    }

    private static boolean worthRunning(CraftPlan plan, Map<String, Integer> want) {
        return !plan.steps().isEmpty() && !noTable(plan, want);
    }

    /**
     * Crafting for {@code remaining} (item -> count short), or null when no recipe can make any of it now.
     * {@code held} are the items the fetch wants to carry: never used up as inputs. {@code keep} are
     * never deposited to make room for the inputs.
     */
    static Crafting start(SupplyLedger ledger, Body body, Map<String, Integer> remaining, Set<String> held,
                          Set<String> keep, long tick) {
        Map<String, Integer> pool = pool(ledger, body.id(), held, true, Map.of(), tick);
        CraftPlan plan = plan(ledger, body.id(), remaining, pool, tick);
        return worthRunning(plan, remaining) ? new Crafting(ledger, body, remaining, held, keep, plan) : null;
    }

    // ---- running ----

    @Override
    public Status tick(long tick) {
        for (int i = 0; i < MAX_DECISIONS && status == Status.RUNNING; i++) {
            boolean more = switch (phase) {
                case INPUTS -> inputs(tick);
                case STATION -> station(tick);
                case STEPS -> steps();
            };
            if (!more) break;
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
        if (inputs != null) inputs.cancel();
        if (placement != null) placement.cancel();
        end(Status.FAILED, "cancelled");
    }

    /** Carries the plan's inputs, then plans again from what the body really carries. */
    private boolean inputs(long tick) {
        if (inputs == null) inputs = new Fetch(ledger, body, fromStock()).withoutCrafting().keep(keep);
        if (inputs.tick(tick) == Status.RUNNING) return false;
        inputs = null;
        // Stock that did not come is out of the plan now: make what the body can with what it has.
        plan = plan(ledger, body.id(), remaining, pool(ledger, body.id(), held, false, plan.inputs(), tick), tick);
        if (!worthRunning(plan, remaining)) return end(Status.FAILED, NO_PLAN);
        phase = Phase.STEPS;
        return true;
    }

    /** Carry totals for the inputs the body does not already carry spare: what it holds plus the rest. */
    private Map<String, Integer> fromStock() {
        Map<String, Integer> have = spare(ledger.carried(body.id()).counts(), ledger.need());
        Map<String, Integer> out = new LinkedHashMap<>();
        plan.inputs().forEach((item, n) -> {
            int extra = n - have.getOrDefault(item, 0);
            if (extra > 0) out.put(item, body.inventory().count(item) + extra);
        });
        return out;
    }

    private boolean station(long tick) {
        Status s = placement.tick(tick);
        if (s == Status.RUNNING) return false;
        if (s == Status.FAILED) return end(Status.FAILED, placement.reason());
        placement = null;
        phase = Phase.STEPS;
        return true;
    }

    /** One step at a time: inventory steps at once, table steps after a walk to the table. */
    private boolean steps() {
        if (action == null) {
            if (index >= plan.steps().size()) return end(Status.DONE, "");
            CraftPlan.Step step = plan.steps().get(index);
            String id = step.recipe().id();
            if (step.recipe().station() == Station.INVENTORY) {
                action = body.craft(id, step.times(), null);
            } else {
                Cell table = ledger.station(Station.CRAFTING_TABLE).orElse(null);
                if (table == null) {
                    placement = new StationPlacement(ledger, body);
                    phase = Phase.STATION;
                    return true;
                }
                action = walked ? body.craft(id, step.times(), table)
                    : body.goTo(Goal.reachToUse(table), ledger.walkRules());
            }
        }
        if (action.status() == Action.Status.RUNNING) return false;
        Action done = action;
        action = null;
        if (done.status() == Action.Status.FAILED) {
            // Busy, or a walk another body, another job's cells or the clock cut short: asked again next tick.
            return done.reason().equals("busy") || Action.hindered(done.reason()) ? false : end(Status.FAILED, done.reason());
        }
        if (plan.steps().get(index).recipe().station() != Station.INVENTORY && !walked) {
            walked = true;
        } else {
            walked = false;
            index++;
        }
        return true;
    }

    /** Always false: the tick loop stops when the task ended. */
    private boolean end(Status to, String why) {
        status = to;
        reason = why;
        return false;
    }
}
