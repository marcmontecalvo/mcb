package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Who pays for which cell. Every cell goes whole to one body, with everything it costs: loads used to
 * be split item by item, so one body held the pots and another their plants, and both waited for ever.
 * In order of the cells, each is given to
 * <ol>
 * <li>its owner (the body whose part of the ground it is in) if that carries all of it;</li>
 * <li>its owner, to fetch what it lacks from the chests;</li>
 * <li>another body that carries all of it, left over from its own cells;</li>
 * <li>another body that carries some of it and can fetch the rest;</li>
 * <li>the body that carries most of it, when the bodies (and chests) hold it all between them: the others
 *     hand the rest over through a chest ({@link #gives}).</li>
 * </ol>
 * On a tall site the cells of the floor a body is at go first, all five steps of them: who has the ground has every floor
 * over it too, and paid for a block fifty below before those beside it.
 *
 * <p>What the chests give is never more than the cells use beyond what the bodies already carry, so the
 * bodies together never carry more than the job needs. Worked out anew from what is carried and stored
 * now; nothing is remembered, so a death, a thief or a person placing blocks only changes the next answer.
 *
 * <p>It is worked out whenever a body picks up or places something, over every cell left of the build, so it counts in
 * arrays by the items' numbers ({@link Bill}).
 */
final class Assignment {
    /** A cell still to do and everything it costs; {@code later}: it cannot go in before others (a detail while structure is left). */
    record Want(Cell cell, Bill bill, boolean later) {
        Want(Cell cell, Map<String, Integer> cost, boolean later) {
            this(cell, Bill.of(cost), later);
        }

        Want(Cell cell, Map<String, Integer> cost) {
            this(cell, cost, false);
        }

        Map<String, Integer> cost() {
            return bill.cost();
        }
    }

    enum How { CARRIED, FETCH, HANDOVER }

    record Due(String body, How how) {}

    /** One body: what is left of the items it carries, and the cells it is to do. */
    private static final class Payer {
        final String id;
        /** The items it came with, by name and by number. */
        final String[] names;
        final int[] numbers;
        /** What it has left of every item, by the item's number. */
        final int[] purse;
        final Due[] dues = new Due[How.values().length];
        final List<Want> carried = new ArrayList<>();
        final List<Want> fetches = new ArrayList<>();
        private Map<String, Integer> kept;
        int carriedLater;
        int fetchesLater;
        /** It fetches for a cell of the floor it is at that can go in. */
        boolean fetchesBeside;
        /** The cells of another's part it does, by the owner. */
        final Map<String, List<Want>> helping = new HashMap<>();
        final Map<String, Integer> gives = new TreeMap<>();

        Payer(String id, String[] names, int[] numbers, int[] purse) {
            this.id = id;
            this.names = names;
            this.numbers = numbers;
            this.purse = purse;
            for (How how : How.values()) dues[how.ordinal()] = new Due(id, how);
        }

        /** The items of the cells of several items it carries: summed when first asked for, when the assignment is made. */
        Map<String, Integer> kept() {
            if (kept == null) {
                kept = new HashMap<>();
                for (Want w : carried) {
                    if (w.bill().items.length > 1) w.cost().forEach((item, n) -> kept.merge(item, n, Integer::sum));
                }
            }
            return kept;
        }

        void add(Want w, How how) {
            (how == How.FETCH ? fetches : carried).add(w);
            if (!w.later()) return;
            if (how == How.FETCH) fetchesLater++;
            else carriedLater++;
        }

        /** How many of the cell's items it has left. */
        int held(Bill bill) {
            int n = 0;
            for (int i = 0; i < bill.items.length; i++) n += Math.min(bill.counts[i], purse[bill.items[i]]);
            return n;
        }

        int take(int item, int n) {
            int got = Math.min(n, purse[item]);
            purse[item] -= got;
            return got;
        }
    }

    private final WantList wants;
    private final Due[] due;
    /** The places of the cells in {@link #wants} in the order they were given out. */
    private int[] order;
    private final Map<String, Payer> byId = new HashMap<>();
    private final Payer[] payers;
    private final int[] store;
    private final boolean[] collected;
    private final Map<String, List<Want>> unpaid = new HashMap<>();

    private Assignment(WantList wants, Map<String, Map<String, Integer>> purses) {
        this.wants = wants;
        due = new Due[wants.size()];
        purses.values().forEach(m -> m.keySet().forEach(Bill::number)); // the arrays have a place for every item
        int items = Bill.numbers();
        store = new int[items];
        collected = new boolean[items];
        payers = new Payer[purses.size()];
        int n = 0;
        for (Map.Entry<String, Map<String, Integer>> e : purses.entrySet()) {
            String[] names = e.getValue().keySet().toArray(new String[0]);
            int[] numbers = new int[names.length];
            int[] purse = new int[items];
            for (int i = 0; i < names.length; i++) {
                numbers[i] = Bill.number(names[i]);
                purse[numbers[i]] = e.getValue().get(names[i]);
            }
            payers[n] = new Payer(e.getKey(), names, numbers, purse);
            byId.put(e.getKey(), payers[n++]);
        }
    }

    /**
     * @param wants    the cells still to do, in the order the build does them
     * @param purses   what each body carries or is on its way to fetch, in the bodies' order
     * @param owner    whose cell it is; null or an unknown id: nobody's
     * @param stored   what the chests hold beyond the fetches already on their way
     * @param unopened some chest has never been opened: it may hold anything
     */
    static Assignment of(List<Want> wants, Map<String, Map<String, Integer>> purses, Function<Cell, String> owner,
                         Map<String, Integer> stored, boolean unopened) {
        return of(wants, purses, owner, stored, unopened, null);
    }

    /** @param beside whether the cell is on the floor the body is at; null: the site has but one */
    static Assignment of(List<Want> wants, Map<String, Map<String, Integer>> purses, Function<Cell, String> owner,
                         Map<String, Integer> stored, boolean unopened, BiPredicate<String, Cell> beside) {
        Assignment a = new Assignment(WantList.of(wants), purses);
        a.fillStore(stored, unopened);
        a.assign(owner, beside);
        return a;
    }

    /** What the chests can give: no more than the cells use beyond what the bodies hold. */
    private void fillStore(Map<String, Integer> stored, boolean unopened) {
        for (Want w : wants) {
            Bill bill = w.bill();
            for (int i = 0; i < bill.items.length; i++) store[bill.items[i]] += bill.counts[i];
        }
        for (Payer p : payers) {
            for (int item : p.numbers) store[item] -= p.purse[item];
        }
        int[] inChests = new int[unopened ? 0 : store.length];
        if (!unopened) {
            stored.forEach((name, n) -> {
                int item = Bill.number(name);
                if (item < inChests.length) inChests[item] = n; // a later number is of an item no cell uses
            });
        }
        for (int item = 0; item < store.length; item++) {
            int room = Math.max(0, store[item]);
            store[item] = unopened ? room : Math.min(room, inChests[item]);
        }
    }

    private void assign(Function<Cell, String> owner, BiPredicate<String, Cell> beside) {
        int size = wants.size();
        String[] owners = new String[size];
        Payer[] owning = new Payer[size];
        for (int i = 0; i < size; i++) {
            owners[i] = owner.apply(wants.get(i).cell());
            // neighbours in the order are mostly one body's
            owning[i] = i > 0 && owners[i] != null && owners[i].equals(owners[i - 1]) ? owning[i - 1] : byId.get(owners[i]);
        }
        order = new int[size];
        int first = 0;
        if (beside != null) {
            boolean[] near = new boolean[size];
            for (int i = 0; i < size; i++) {
                for (Payer p : payers) near[i] |= beside.test(p.id, wants.get(i).cell());
                if (near[i]) order[first++] = i;
            }
            int n = first;
            for (int i = 0; i < size; i++) if (!near[i]) order[n++] = i;
            give(order, first, owners, owning, beside);
        } else for (int i = 0; i < size; i++) order[i] = i;
        int[] rest = new int[size]; // the cells nobody has yet, by their place in the list
        int left = 0;
        for (int i : order) if (due[i] == null) rest[left++] = i;
        give(rest, left, owners, owning, null);
        for (int i : order) if (due[i] == null) unpaid.computeIfAbsent(String.valueOf(owners[i]), k -> new ArrayList<>()).add(wants.get(i));
    }

    /** The five steps, for the first {@code n} of {@code cells}; with {@code beside} only to bodies the cell is on the floor of, and nothing is handed over. */
    private void give(int[] cells, int n, String[] owners, Payer[] owning, BiPredicate<String, Cell> beside) {
        int[] rest = new int[n];
        int left = 0;
        for (int k = 0; k < n; k++) if (!pays(there(owning[cells[k]], cells[k], beside), cells[k], How.CARRIED, owners[cells[k]], beside != null)) rest[left++] = cells[k];
        for (int step = 0; step < (beside == null ? 4 : 3) && left > 0; step++) {
            int kept = 0;
            for (int r = 0; r < left; r++) {
                int i = rest[r];
                boolean paid = switch (step) {
                    case 0 -> pays(there(owning[i], i, beside), i, How.FETCH, owners[i], beside != null);
                    case 1 -> pays(most(i, beside), i, How.CARRIED, owners[i], beside != null);
                    case 2 -> pays(most(i, beside), i, How.FETCH, owners[i], beside != null);
                    default -> handover(i, owning[i]);
                };
                if (!paid) rest[kept++] = i;
            }
            left = kept;
        }
    }

    private Payer there(Payer p, int i, BiPredicate<String, Cell> beside) {
        return p == null || beside == null || beside.test(p.id, wants.get(i).cell()) ? p : null;
    }

    /** Who is to do the cell and how it gets the items; null: nobody can pay it. */
    Due due(Cell c) {
        int i = wants.position(c);
        return i < 0 ? null : due[i];
    }

    /** The cells body {@code id} has to fetch something for, in build order. */
    List<Want> fetches(String id) {
        Payer p = byId.get(id);
        return p == null ? List.of() : p.fetches;
    }

    /** The chests have something for {@code id} to place on the floor it is at. */
    boolean fetchesBeside(String id) {
        Payer p = byId.get(id);
        return p != null && p.fetchesBeside;
    }

    /** The cells of {@code id}'s part nobody can pay: only crafting or a person can help. */
    List<Want> unpaid(String id) {
        return unpaid.getOrDefault(id, List.of());
    }

    /** The cells of {@code owner}'s part that {@code id} carries the items for. */
    List<Want> helping(String id, String owner) {
        Payer p = byId.get(id);
        return p == null ? List.of() : p.helping.getOrDefault(owner, List.of());
    }

    /**
     * After doing a cell that costs {@code cost} (another body's), the body still carries all of every
     * cell of several items it is to do: those only it can do, while a single item is as good in the
     * other body's hands.
     */
    boolean canSpare(String id, Map<String, Integer> cost, Map<String, Integer> held) {
        Payer p = byId.get(id);
        Map<String, Integer> kept = p == null ? Map.of() : p.kept();
        for (Map.Entry<String, Integer> e : cost.entrySet()) {
            if (held.getOrDefault(e.getKey(), 0) < e.getValue() + kept.getOrDefault(e.getKey(), 0)) return false;
        }
        return true;
    }

    /**
     * The cells {@code id} is to do now, with what it carries or is to fetch: those that wait until later (a detail
     * while structure is left) are not in it. How long the body has still to work, in cells.
     */
    int queue(String id) {
        Payer p = byId.get(id);
        return p == null ? 0 : p.carried.size() - p.carriedLater + p.fetches.size() - p.fetchesLater;
    }

    /**
     * What {@code id} holds (or is on its way to fetch) beyond every cell it is paying for: items no cell of its own uses,
     * which it puts into another body's cell as any idle body does ({@code Supplies.canTrade}) without being handed
     * anything. A copy; empty for a body the assignment does not know.
     */
    Map<String, Integer> spare(String id) {
        Map<String, Integer> out = new TreeMap<>();
        Payer p = byId.get(id);
        if (p == null) return out;
        for (int i = 0; i < p.names.length; i++) {
            int n = p.purse[p.numbers[i]];
            if (n > 0) out.put(p.names[i], n);
        }
        return out;
    }

    /**
     * The cells {@code id} carries every item of and can place now, in build order: what it can hand to another body.
     * (A cell it is to finish with what others hand over through a chest is not: part of it is not in its bag.)
     */
    List<Want> placeable(String id) {
        return carried(id).stream().filter(w -> !w.later() && due(w.cell()).how() == How.CARRIED).toList();
    }

    /** What {@code id} carries of cells that another body, carrying more of them, is to do. */
    Map<String, Integer> gives(String id) {
        Payer p = byId.get(id);
        return p == null ? Map.of() : p.gives;
    }

    /**
     * A cell takes many of this item at once (a chest to fill) and the body that does it has not got them together: they
     * come from the chests or from another body.
     */
    boolean collected(String item) {
        int i = Bill.number(item);
        return i < collected.length && collected[i];
    }

    /**
     * What {@code id} is to carry when it comes back from the chests, as totals: the cells it can pay now
     * and then, in order, each cell it fetches for while the load fits (the first always); empty when it has
     * nothing to fetch. {@code ahead} false: cells that cannot go in yet are left for a later load. Nor are they
     * worth a trip of their own to a body that carries things for some of them: a body with nothing to do went for
     * one item at a time, as the cells changed hands.
     *
     * @param fits whether a load does; one that does not never does with more in it. It must not keep the map
     */
    Map<String, Integer> load(String id, boolean ahead, Predicate<Map<String, Integer>> fits) {
        Payer p = byId.get(id);
        if (p == null || p.carriedLater > 0 && p.fetchesLater == p.fetches.size()) return Map.of();
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Want w : p.carried) w.cost().forEach((item, n) -> out.merge(item, n, Integer::sum));
        Set<Bill> tooMuch = new HashSet<>();
        boolean any = false;
        for (Want w : p.fetches) {
            if (w.later() && !ahead || tooMuch.contains(w.bill())) continue;
            w.cost().forEach((item, n) -> out.merge(item, n, Integer::sum));
            if (any && !fits.test(out)) {
                w.cost().forEach((item, n) -> out.computeIfPresent(item, (k, sum) -> sum.equals(n) ? null : sum - n));
                tooMuch.add(w.bill());
                continue;
            }
            any = true;
        }
        return any ? out : Map.of();
    }

    /**
     * {@link #load} for a bag packed anew: the cells {@code id} does with what it carries and those it fetches for, in the
     * order the build does them, while the load fits. What it carries for cells far on is not in it and goes back into a box.
     */
    Map<String, Integer> refill(String id, Predicate<Map<String, Integer>> fits) {
        Map<String, Integer> out = new LinkedHashMap<>();
        Set<Bill> tooMuch = new HashSet<>();
        for (int i : order) {
            Due d = due[i];
            if (d == null || d.how() == How.HANDOVER || !d.body().equals(id)) continue;
            Want w = wants.get(i);
            if (w.later() || tooMuch.contains(w.bill())) continue;
            w.cost().forEach((item, n) -> out.merge(item, n, Integer::sum));
            if (fits.test(out)) continue;
            w.cost().forEach((item, n) -> out.computeIfPresent(item, (k, sum) -> sum.equals(n) ? null : sum - n));
            tooMuch.add(w.bill());
        }
        return out;
    }

    /** It holds the items of cells that cannot go in yet. */
    boolean carriesLater(String id) {
        Payer p = byId.get(id);
        return p != null && p.carriedLater > 0;
    }

    private List<Want> carried(String id) {
        Payer p = byId.get(id);
        return p == null ? List.of() : p.carried;
    }

    /** The body that has most of the cell's items left (the first of equals); null: none has any. */
    private Payer most(int i, BiPredicate<String, Cell> beside) {
        Bill bill = wants.get(i).bill();
        Payer best = null;
        int most = 0;
        for (Payer p : payers) {
            int has = p.held(bill);
            if (has > most && there(p, i, beside) != null) {
                best = p;
                most = has;
            }
        }
        return best;
    }

    /** Gives the cell to the body if it can pay: all from its purse, or (FETCH) what it lacks from the chests. */
    private boolean pays(Payer p, int i, How how, String owner, boolean beside) {
        if (p == null) return false;
        Want w = wants.get(i);
        Bill bill = w.bill();
        for (int k = 0; k < bill.items.length; k++) {
            int item = bill.items[k];
            if (bill.counts[k] - p.purse[item] > (how == How.FETCH ? store[item] : 0)) return false;
        }
        for (int k = 0; k < bill.items.length; k++) {
            int lacks = bill.counts[k] - p.take(bill.items[k], bill.counts[k]);
            store[bill.items[k]] -= lacks;
            collected[bill.items[k]] |= lacks > 0 && bill.counts[k] > 1;
        }
        due[i] = p.dues[how.ordinal()];
        p.add(w, how);
        p.fetchesBeside |= beside && how == How.FETCH && !w.later();
        if (owner != null && !owner.equals(p.id)) p.helping.computeIfAbsent(owner, k -> new ArrayList<>()).add(w);
        return true;
    }

    /** The bodies and chests hold the cell between them: it is the body's that has most of it, the others give. */
    private boolean handover(int i, Payer owner) {
        Want w = wants.get(i);
        Bill bill = w.bill();
        Payer to = most(i, null);
        if (to == null) return false;
        if (owner != null && owner.held(bill) == to.held(bill)) to = owner;
        for (int k = 0; k < bill.items.length; k++) {
            int have = store[bill.items[k]];
            for (Payer p : payers) have += p.purse[bill.items[k]];
            if (have < bill.counts[k]) return false;
        }
        for (int k = 0; k < bill.items.length; k++) {
            int item = bill.items[k];
            int left = bill.counts[k] - to.take(item, bill.counts[k]);
            collected[item] |= left > 0 && bill.counts[k] > 1;
            for (Payer p : payers) {
                int got = p == to ? 0 : p.take(item, left);
                if (got > 0) p.gives.merge(bill.names[k], got, Integer::sum);
                left -= got;
            }
            store[item] -= left;
        }
        due[i] = to.dues[How.HANDOVER.ordinal()];
        to.add(w, How.HANDOVER); // it keeps its part of the cell
        return true;
    }
}
