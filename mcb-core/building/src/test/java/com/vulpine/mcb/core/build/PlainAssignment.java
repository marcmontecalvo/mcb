package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The oracle of AssignmentSameTest: the first, plain form of {@link Assignment}, on maps.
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
 * What the chests give is never more than the cells use beyond what the bodies already carry, so the
 * bodies together never carry more than the job needs. Worked out anew from what is carried and stored
 * now; nothing is remembered, so a death, a thief or a person placing blocks only changes the next answer.
 */
final class PlainAssignment {
    /** A cell still to do and everything it costs; {@code later}: it cannot go in before others (a detail while structure is left). */
    record Want(Cell cell, Map<String, Integer> cost, boolean later) {
        Want {
            cost = new TreeMap<>(cost); // item order: costs are compared and summed the same on every run
        }

        Want(Cell cell, Map<String, Integer> cost) {
            this(cell, cost, false);
        }
    }

    enum How { CARRIED, FETCH, HANDOVER }

    record Due(String body, How how) {}

    private record Helped(String by, String owner) {}

    private final Map<Cell, Due> due = new HashMap<>();
    private final Map<String, List<Want>> carried = new HashMap<>();
    private final Map<String, List<Want>> fetches = new HashMap<>();
    private final Map<String, List<Want>> unpaid = new HashMap<>();
    private final Map<Helped, List<Want>> helping = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> gives = new HashMap<>();
    private final Map<String, Map<String, Integer>> purses = new LinkedHashMap<>();
    private final Map<String, Integer> store = new HashMap<>();

    private PlainAssignment() {}

    /**
     * @param wants    the cells still to do, in the order the build does them
     * @param purses   what each body carries or is on its way to fetch, in the bodies' order
     * @param owner    whose cell it is; null or an unknown id: nobody's
     * @param stored   what the chests hold beyond the fetches already on their way
     * @param unopened some chest has never been opened: it may hold anything
     */
    static PlainAssignment of(List<Want> wants, Map<String, Map<String, Integer>> purses, Function<Cell, String> owner,
                         Map<String, Integer> stored, boolean unopened) {
        PlainAssignment a = new PlainAssignment();
        purses.forEach((id, m) -> a.purses.put(id, new HashMap<>(m)));
        Map<String, Integer> need = new HashMap<>();
        for (Want w : wants) w.cost().forEach((item, n) -> need.merge(item, n, Integer::sum));
        need.forEach((item, n) -> {
            int held = 0;
            for (Map<String, Integer> p : a.purses.values()) held += p.getOrDefault(item, 0);
            int room = Math.max(0, n - held);
            a.store.put(item, unopened ? room : Math.min(room, stored.getOrDefault(item, 0)));
        });
        List<Want> rest = new ArrayList<>();
        for (Want w : wants) {
            String o = owner.apply(w.cell());
            if (!a.pays(o, w, How.CARRIED, o)) rest.add(w);
        }
        rest.removeIf(w -> a.pays(owner.apply(w.cell()), w, How.FETCH, owner.apply(w.cell())));
        rest.removeIf(w -> a.anyPays(w, How.CARRIED, owner.apply(w.cell())));
        rest.removeIf(w -> a.anyPays(w, How.FETCH, owner.apply(w.cell())));
        rest.removeIf(w -> a.handover(w, owner.apply(w.cell())));
        for (Want w : rest) a.unpaid.computeIfAbsent(String.valueOf(owner.apply(w.cell())), k -> new ArrayList<>()).add(w);
        return a;
    }

    /** Who is to do the cell and how it gets the items; null: nobody can pay it. */
    Due due(Cell c) {
        return due.get(c);
    }

    /** The cells body {@code id} has to fetch something for, in build order. */
    List<Want> fetches(String id) {
        return fetches.getOrDefault(id, List.of());
    }

    /** The cells of {@code id}'s part nobody can pay: only crafting or a person can help. */
    List<Want> unpaid(String id) {
        return unpaid.getOrDefault(id, List.of());
    }

    /** The cells of {@code owner}'s part that {@code id} carries the items for. */
    List<Want> helping(String id, String owner) {
        return helping.getOrDefault(new Helped(id, owner), List.of());
    }

    /**
     * After doing a cell that costs {@code cost} (another body's), the body still carries all of every
     * cell of several items it is to do: those only it can do, while a single item is as good in the
     * other body's hands.
     */
    boolean canSpare(String id, Map<String, Integer> cost, Map<String, Integer> held) {
        Map<String, Integer> whole = new HashMap<>(cost);
        for (Want w : carried.getOrDefault(id, List.of())) {
            if (w.cost().size() > 1) w.cost().forEach((item, n) -> whole.merge(item, n, Integer::sum));
        }
        return cost.keySet().stream().allMatch(item -> held.getOrDefault(item, 0) >= whole.get(item));
    }

    /**
     * The cells {@code id} is to do now, with what it carries or is to fetch: those that wait until later (a detail
     * while structure is left) are not in it. How long the body has still to work, in cells.
     */
    int queue(String id) {
        return (int) carried.getOrDefault(id, List.of()).stream().filter(w -> !w.later()).count()
            + (int) fetches(id).stream().filter(w -> !w.later()).count();
    }

    /**
     * What {@code id} holds (or is on its way to fetch) beyond every cell it is paying for: items no cell of its own uses,
     * which it puts into another body's cell as any idle body does ({@code Supplies.canTrade}) without being handed
     * anything. A copy; empty for a body the assignment does not know.
     */
    Map<String, Integer> spare(String id) {
        Map<String, Integer> out = new TreeMap<>();
        purses.getOrDefault(id, Map.of()).forEach((item, n) -> {
            if (n > 0) out.put(item, n);
        });
        return out;
    }

    /**
     * The cells {@code id} carries every item of and can place now, in build order: what it can hand to another body.
     * (A cell it is to finish with what others hand over through a chest is not: part of it is not in its bag.)
     */
    List<Want> placeable(String id) {
        return carried.getOrDefault(id, List.of()).stream()
            .filter(w -> !w.later() && due.get(w.cell()).how() == How.CARRIED).toList();
    }

    /** What {@code id} carries of cells that another body, carrying more of them, is to do. */
    Map<String, Integer> gives(String id) {
        return gives.getOrDefault(id, Map.of());
    }

    /**
     * What {@code id} is to carry when it comes back from the chests, as totals: the cells it can pay now
     * and then, in order, each cell it fetches for while the load fits (the first always); empty when it has
     * nothing to fetch. {@code ahead} false: cells that cannot go in yet are left for a later load. Nor are they
     * worth a trip of their own to a body that carries things for some of them: a body with nothing to do went for
     * one item at a time, as the cells changed hands.
     */
    Map<String, Integer> load(String id, boolean ahead, Predicate<Map<String, Integer>> fits) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Want w : carried.getOrDefault(id, List.of())) w.cost().forEach((item, n) -> out.merge(item, n, Integer::sum));
        if (carriesLater(id) && fetches(id).stream().allMatch(Want::later)) return Map.of();
        boolean any = false;
        for (Want w : fetches(id)) {
            if (w.later() && !ahead) continue;
            Map<String, Integer> with = new LinkedHashMap<>(out);
            w.cost().forEach((item, n) -> with.merge(item, n, Integer::sum));
            if (any && !fits.test(with)) continue;
            w.cost().forEach((item, n) -> out.merge(item, n, Integer::sum));
            any = true;
        }
        return any ? out : Map.of();
    }

    /** It holds the items of cells that cannot go in yet. */
    boolean carriesLater(String id) {
        return carried.getOrDefault(id, List.of()).stream().anyMatch(Want::later);
    }

    private boolean anyPays(Want w, How how, String owner) {
        String best = null;
        int most = 0;
        for (String id : purses.keySet()) {
            int has = held(id, w);
            if (has > most) {
                best = id;
                most = has;
            }
        }
        return best != null && pays(best, w, how, owner);
    }

    /** How many of the cell's items the body has left. */
    private int held(String id, Want w) {
        int n = 0;
        for (Map.Entry<String, Integer> e : w.cost().entrySet()) n += Math.min(e.getValue(), purses.get(id).getOrDefault(e.getKey(), 0));
        return n;
    }

    /** Gives the cell to the body if it can pay: all from its purse, or (FETCH) what it lacks from the chests. */
    private boolean pays(String id, Want w, How how, String owner) {
        Map<String, Integer> purse = id == null ? null : purses.get(id);
        if (purse == null) return false;
        for (Map.Entry<String, Integer> e : w.cost().entrySet()) {
            int lacks = e.getValue() - purse.getOrDefault(e.getKey(), 0);
            if (lacks > (how == How.FETCH ? store.getOrDefault(e.getKey(), 0) : 0)) return false;
        }
        w.cost().forEach((item, n) -> {
            int own = Math.min(n, purse.getOrDefault(item, 0));
            if (own > 0) purse.merge(item, -own, Integer::sum);
            if (n > own) store.merge(item, own - n, Integer::sum);
        });
        due.put(w.cell(), new Due(id, how));
        (how == How.CARRIED ? carried : fetches).computeIfAbsent(id, k -> new ArrayList<>()).add(w);
        if (owner != null && !owner.equals(id)) helping.computeIfAbsent(new Helped(id, owner), k -> new ArrayList<>()).add(w);
        return true;
    }

    /** The bodies and chests hold the cell between them: it is the body's that has most of it, the others give. */
    private boolean handover(Want w, String owner) {
        String to = null;
        int most = 0;
        for (String id : purses.keySet()) {
            int has = held(id, w);
            if (has > most || has == most && has > 0 && id.equals(owner)) {
                to = id;
                most = has;
            }
        }
        if (to == null) return false;
        for (Map.Entry<String, Integer> e : w.cost().entrySet()) {
            int have = store.getOrDefault(e.getKey(), 0);
            for (Map<String, Integer> p : purses.values()) have += p.getOrDefault(e.getKey(), 0);
            if (have < e.getValue()) return false;
        }
        String receiver = to;
        w.cost().forEach((item, n) -> {
            int left = n - take(receiver, item, n);
            for (String id : purses.keySet()) {
                int got = id.equals(receiver) ? 0 : take(id, item, left);
                if (got > 0) gives.computeIfAbsent(id, k -> new TreeMap<>()).merge(item, got, Integer::sum);
                left -= got;
            }
            if (left > 0) store.merge(item, -left, Integer::sum);
        });
        due.put(w.cell(), new Due(receiver, How.HANDOVER));
        carried.computeIfAbsent(receiver, k -> new ArrayList<>()).add(w); // it keeps its part of the cell
        return true;
    }

    private int take(String id, String item, int n) {
        int got = Math.min(n, purses.get(id).getOrDefault(item, 0));
        if (got > 0) purses.get(id).merge(item, -got, Integer::sum);
        return got;
    }
}
