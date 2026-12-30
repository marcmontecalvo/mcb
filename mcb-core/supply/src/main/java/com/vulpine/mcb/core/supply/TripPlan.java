package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.crew.CrewStock.Container;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntBiFunction;
import java.util.function.ToIntFunction;

/**
 * The pure choice of a fetch's next container op, from what the body carries and what the
 * ledger knows. No state: the fetch asks again after every op, so a changed chest, another
 * body's reservation or a failed op simply gives a different answer.
 */
final class TripPlan {
    /** Next op: {@code op} null ends the fetch (nothing more can be had). */
    record Step(Cell cell, ContainerOp op, Map<String, Integer> items) {
        static final Step END = new Step(null, null, Map.of());

        boolean end() {
            return op == null;
        }
    }

    private TripPlan() {}

    /** Positive gaps between the target and what is carried. */
    static Map<String, Integer> remaining(Map<String, Integer> target, Inventory inv) {
        Map<String, Integer> out = new LinkedHashMap<>();
        target.forEach((item, n) -> {
            if (n > inv.count(item)) out.put(item, n - inv.count(item));
        });
        return out;
    }

    /**
     * @param far         how far off a container is
     * @param boxes       containers this fetch may still use (skipped ones already left out)
     * @param noDeposit   containers found full for deposits during this fetch
     * @param room        free slots of a container
     * @param available   stock of an item at a cell as this body may take it (others' reservations out)
     */
    static Step next(Map<String, Integer> target, Inventory inv, ToDoubleFunction<Cell> far, List<Container> boxes, Set<Cell> noDeposit,
                     Collection<String> first, Set<String> keep, int freeSlots, ItemFacts facts,
                     ToIntFunction<Container> room, ToIntBiFunction<Cell, String> available) {
        Comparator<Container> nearest = Comparator
            .comparingDouble((Container c) -> far.applyAsDouble(c.cell())).thenComparing(Container::cell);
        List<Container> known = new ArrayList<>(), unknown = new ArrayList<>();
        for (Container c : boxes) (c.known() ? known : unknown).add(c);
        known.sort(nearest);
        unknown.sort(nearest);

        Map<Cell, Map<String, Integer>> stock = new LinkedHashMap<>();
        Map<String, Integer> totals = new LinkedHashMap<>();
        for (Container c : known) {
            Map<String, Integer> here = new LinkedHashMap<>();
            for (String item : target.keySet()) {
                int n = available.applyAsInt(c.cell(), item);
                if (n <= 0) continue;
                here.put(item, n);
                totals.merge(item, n, Integer::sum);
            }
            if (!here.isEmpty()) stock.put(c.cell(), here);
        }

        Map<String, Integer> load = SupplyRules.load(target, inv, totals, first, facts);
        SupplyRules.Visit visit = null;
        if (!load.isEmpty() || freeSlots > inv.freeSlots()) {
            // Held wanted items stay too: depositing one to fit another would be undone next trip.
            Set<String> kept = new HashSet<>(keep);
            kept.addAll(target.keySet());
            Map<String, Integer> deposit = SupplyRules.makeRoom(load, kept, inv, target.keySet(), freeSlots, facts);
            Step put = deposit.isEmpty() ? null : depositStep(known, noDeposit, deposit, facts, room);
            if (put != null) return put;
            if (!load.isEmpty()) {
                List<SupplyRules.Visit> visits = SupplyRules.withdrawPlan(load, inv, stock, true);
                if (!visits.isEmpty()) visit = visits.getFirst();
            }
        }

        // Peeking is the cheapest way to learn: when known stock falls short, or a chest nearer
        // than the next visit has never been opened, look before committing to a long walk.
        boolean uncovered = remaining(target, inv).entrySet().stream()
            .anyMatch(e -> totals.getOrDefault(e.getKey(), 0) < e.getValue());
        if (!unknown.isEmpty()) {
            Cell u = unknown.getFirst().cell();
            if (visit == null ? uncovered
                : uncovered || far.applyAsDouble(u) < far.applyAsDouble(visit.cell())) {
                return new Step(u, ContainerOp.PEEK, Map.of());
            }
        }
        if (visit == null) return Step.END;
        Map<String, Integer> take = SupplyRules.fitFree(visit.items(), inv, facts);
        return take.isEmpty() ? Step.END : new Step(visit.cell(), ContainerOp.WITHDRAW, take);
    }

    /**
     * The nearest chest with room for the whole deposit; else the roomiest, given only what fits
     * there (the next plan sends the rest to another chest); null when no known chest has a free
     * slot. Python's fallback, the emptiest chest by item count, asked a chest for more than it
     * could hold: 36 slots of one junk item never fit in a 27-slot chest and nothing moved.
     */
    private static Step depositStep(List<Container> known, Set<Cell> noDeposit, Map<String, Integer> deposit,
                                    ItemFacts facts, ToIntFunction<Container> room) {
        int needed = facts.slots(deposit);
        Container roomiest = null;
        int most = 0;
        for (Container c : known) {
            if (noDeposit.contains(c.cell())) continue;
            int free = room.applyAsInt(c);
            if (free >= needed) return new Step(c.cell(), ContainerOp.DEPOSIT, deposit);
            if (free > most) {
                most = free;
                roomiest = c;
            }
        }
        if (roomiest == null) return null;
        return new Step(roomiest.cell(), ContainerOp.DEPOSIT, SupplyRules.fitSlots(deposit, most, facts));
    }

}
