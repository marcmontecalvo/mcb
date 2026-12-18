package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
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
    private final Map<String, Integer> hold;
    private final Set<String> keep;
    private final Set<String> softKeep;
    private CraftPlan plan;
    private Status status = Status.RUNNING;
    private String reason = "";
    private Phase phase = Phase.INPUTS;
    private Fetch inputs;
    private StationPlacement placement;
    private Action action;
    private int index;
    private boolean walked;

    private Crafting(SupplyLedger ledger, Body body, Map<String, Integer> remaining, Map<String, Integer> hold,
                     Set<String> keep, Set<String> softKeep, CraftPlan plan) {
        this.ledger = ledger;
        this.body = body;
        this.remaining = remaining;
        this.hold = hold;
        this.keep = keep;
        this.softKeep = Set.copyOf(softKeep);
        this.plan = plan;
    }

    private static Map<String, Integer> holdAll(Collection<String> items) {
        if (items.isEmpty()) return Map.of();
        Map<String, Integer> out = new TreeMap<>();
        for (String item : items) out.put(item, Integer.MAX_VALUE);
        return out;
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
     * What the crafting plan may spend: this body's own spare items plus (when {@code stock}) spare stock in reachable
     * chests, less what {@code held} sets aside. The job's need is covered in a fixed order — chests first, then bodies
     * by id — so two bodies planning at once never count the same surplus twice. {@code brought} is what the body just
     * fetched for a plan: usable even when need covers it, up to what {@code held} does not claim.
     */
    static Map<String, Integer> pool(SupplyLedger ledger, String bodyId, Collection<String> held,
                                     boolean stock, Map<String, Integer> brought, long tick) {
        return pool(ledger, bodyId, holdAll(held), stock, brought, tick);
    }

    /** Quantity-aware {@link #pool(SupplyLedger, String, Collection, boolean, Map, long)}: holds back counts per item. */
    static Map<String, Integer> pool(SupplyLedger ledger, String bodyId, Map<String, Integer> hold,
                                     boolean stock, Map<String, Integer> brought, long tick) {
        Map<String, Integer> carried = ledger.carried(bodyId).counts();
        Map<String, Integer> out = new TreeMap<>();
        carried.forEach((item, n) -> {
            int ownSpare = spareCarried(ledger, bodyId, item);
            if (ownSpare > 0) out.put(item, ownSpare);
        });
        if (stock) {
            Map<String, Integer> stored = ledger.stored();
            Map<String, Integer> avail = new TreeMap<>();
            for (CrewStock.Container c : ledger.containers()) {
                for (String item : c.contents().keySet()) {
                    int n = ledger.available(c.cell(), item, bodyId, tick);
                    if (n > 0) avail.merge(item, n, Integer::sum);
                }
            }
            avail.forEach((item, av) -> {
                int keepInChests = Math.min(stored.getOrDefault(item, 0), ledger.need().getOrDefault(item, 0));
                int chestSpare = av - keepInChests;
                if (chestSpare > 0) out.merge(item, chestSpare, Integer::sum);
            });
        }
        hold.forEach((item, n) -> {
            int reduce = stock ? n : holdOnBody(ledger, hold, item);
            if (reduce > 0) out.computeIfPresent(item, (k, have) -> have > reduce ? have - reduce : null);
        });
        brought.forEach((item, n) -> {
            int keep = stock ? hold.getOrDefault(item, 0) : holdOnBody(ledger, hold, item);
            int free = Math.max(0, carried.getOrDefault(item, 0) - keep);
            int usable = Math.min(free, n);
            if (usable > out.getOrDefault(item, 0)) out.put(item, usable);
        });
        return out;
    }

    /** Amount of a held reserve that the body itself must hold back because chests do not cover it above need. */
    private static int holdOnBody(SupplyLedger ledger, Map<String, Integer> hold, String item) {
        int want = hold.getOrDefault(item, 0);
        if (want <= 0) return 0;
        int chestSurplus = Math.max(0,
            ledger.stored().getOrDefault(item, 0) - ledger.need().getOrDefault(item, 0));
        return Math.max(0, want - chestSurplus);
    }

    /**
     * What the body carries of {@code item} beyond what the job places: the need is covered first by what the
     * chests hold and then by the bodies ordered before {@code bodyId}, so the crew's spare never sums past its surplus.
     */
    static int spareCarried(SupplyLedger ledger, String bodyId, String item) {
        int own = ledger.carried(bodyId).count(item);
        if (own == 0) return 0;
        int need = ledger.need().getOrDefault(item, 0);
        if (need == 0) return own;
        int before = ledger.stored().getOrDefault(item, 0);
        for (String other : ledger.bodies()) {
            if (other.equals(bodyId)) break;
            before += ledger.carried(other).count(item);
        }
        int keepOwn = Math.max(0, need - before);
        return Math.max(0, own - keepOwn);
    }

    /** Tables the body carries beyond what the job places: the one it may put down as the station. */
    static int spareTable(SupplyLedger ledger, String bodyId) {
        return spareCarried(ledger, bodyId, ItemIds.CRAFTING_TABLE);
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
        return start(ledger, body, remaining, held, keep, Set.of(), tick);
    }

    static Crafting start(SupplyLedger ledger, Body body, Map<String, Integer> remaining, Set<String> held,
                          Set<String> keep, Set<String> softKeep, long tick) {
        return start(ledger, body, remaining, holdAll(held), keep, softKeep, tick);
    }

    /**
     * Quantity-aware {@link #start(SupplyLedger, Body, Map, Set, Set, long)}: {@code hold} reserves that many of each
     * named item from crafting inputs (for instance a batch's own smelting input or fuel).
     */
    static Crafting start(SupplyLedger ledger, Body body, Map<String, Integer> remaining, Map<String, Integer> hold,
                          Set<String> keep, long tick) {
        return start(ledger, body, remaining, hold, keep, Set.of(), tick);
    }

    private static Crafting start(SupplyLedger ledger, Body body, Map<String, Integer> remaining, Map<String, Integer> hold,
                                  Set<String> keep, Set<String> softKeep, long tick) {
        Map<String, Integer> holdMap = new TreeMap<>();
        hold.forEach((item, n) -> { if (n > 0) holdMap.put(item, n); });
        Map<String, Integer> pool = pool(ledger, body.id(), holdMap, true, Map.of(), tick);
        CraftPlan plan = plan(ledger, body.id(), remaining, pool, tick);
        return worthRunning(plan, remaining) ? new Crafting(ledger, body, remaining, holdMap, keep, softKeep, plan) : null;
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

    /** Carries the plan's inputs (and frees enough peak intermediate slots), then plans again from what the body really carries. */
    private boolean inputs(long tick) {
        if (inputs == null) {
            Map<String, Integer> incoming = fromStock();
            int extra = extraSlotsNeeded(plan, body.inventory(), incoming, ledger.facts());
            inputs = new Fetch(ledger, body, incoming).withoutCrafting().uncapped()
                .keep(keepForInputs(incoming, extra)).freeSlots(extra);
        }
        if (inputs.tick(tick) == Status.RUNNING) return false;
        inputs = null;
        // Stock that did not come is out of the plan now: make what the body can with what it has.
        plan = plan(ledger, body.id(), remaining, pool(ledger, body.id(), hold, false, plan.inputs(), tick), tick);
        if (!worthRunning(plan, remaining)) return end(Status.FAILED, NO_PLAN);
        phase = Phase.STEPS;
        return true;
    }

    /** Additional inventory slots needed above the post-withdraw inventory at the peak intermediate step of {@code plan}. */
    static int extraSlotsNeeded(CraftPlan plan, Inventory inv, Map<String, Integer> incoming, ItemFacts facts) {
        Map<String, Integer> sim = new TreeMap<>(inv.counts());
        incoming.forEach((item, n) -> { if (n > 0) sim.merge(item, n, Math::max); });
        int base = facts.slots(sim);
        int peak = base;
        for (CraftPlan.Step step : plan.steps()) {
            for (int i = 0; i < step.times(); i++) {
                Map<String, Integer> taken = step.recipe().consume(sim, 1);
                if (taken == null) break;
                taken.forEach((item, n) -> sim.computeIfPresent(item, (k, have) -> have > n ? have - n : null));
                sim.merge(step.recipe().output(), step.recipe().count(), Integer::sum);
                peak = Math.max(peak, facts.slots(sim));
            }
        }
        return Math.max(0, peak - base);
    }

    private Set<String> keepForInputs(Map<String, Integer> incoming, int extra) {
        Set<String> hard = new LinkedHashSet<>(keep);
        hard.addAll(hold.keySet());
        hard.addAll(plan.inputs().keySet());
        if (plan.stations().contains(Station.CRAFTING_TABLE) && ledger.station(Station.CRAFTING_TABLE).isEmpty()) {
            hard.add(ItemIds.CRAFTING_TABLE);
        }
        Set<String> soft = new LinkedHashSet<>(softKeep);
        soft.removeAll(hard);
        ItemFacts facts = ledger.facts();
        Map<String, Integer> invCounts = body.inventory().counts();
        Map<String, Integer> locked = new TreeMap<>();
        invCounts.forEach((item, n) -> {
            if (n > 0 && (hard.contains(item) || soft.contains(item) || Items.essential(item, facts))) {
                locked.put(item, n);
            }
        });
        incoming.forEach((item, n) -> { if (n > 0) locked.merge(item, n, Math::max); });
        int lost = Math.max(0, SupplyRules.INVENTORY_SLOTS - body.inventory().freeSlots() - facts.slots(invCounts));
        int limit = SupplyRules.INVENTORY_SLOTS - extra;
        if (facts.slots(locked) + lost > limit) {
            List<String> shed = soft.stream().filter(locked::containsKey)
                .sorted(Comparator.comparing((String i) -> !Items.isDetail(i))
                    .thenComparingInt(i -> -facts.slots(Map.of(i, locked.get(i))))
                    .thenComparing(Comparator.naturalOrder()))
                .toList();
            for (String item : shed) {
                if (facts.slots(locked) + lost <= limit) break;
                locked.remove(item);
                soft.remove(item);
            }
        }
        Set<String> out = new LinkedHashSet<>(hard);
        out.addAll(soft);
        return out;
    }

    /** Carry totals for the inputs the body does not already carry spare: what it holds plus the rest. */
    private Map<String, Integer> fromStock() {
        Map<String, Integer> out = new LinkedHashMap<>();
        plan.inputs().forEach((item, n) -> {
            int usable = Math.max(0, spareCarried(ledger, body.id(), item) - holdOnBody(ledger, hold, item));
            int extra = n - usable;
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
                action = body.craft(id, step.times(), null, step.uses());
            } else {
                Cell table = ledger.station(Station.CRAFTING_TABLE).orElse(null);
                if (table == null) {
                    placement = new StationPlacement(ledger, body);
                    phase = Phase.STATION;
                    return true;
                }
                action = walked ? body.craft(id, step.times(), table, step.uses())
                    : body.goTo(Goal.reachToUse(table), ledger.walkRules().withPurpose(WalkPurpose.CRAFT));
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
