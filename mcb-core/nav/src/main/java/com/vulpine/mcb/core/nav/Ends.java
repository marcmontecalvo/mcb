package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Where one walk may end: every stand of its goal with its price, worked out anew on the live world for each plan, the
 * stand the route in hand ends on, and those the motor proved bad. A near goal has no stands: its region is the goal.
 */
final class Ends {
    /**
     * Ticks for ending on a stand another body has claimed. It is a price, so a claimed stand is still taken when it is
     * the only one, and a high one: the holder works there for seconds, and the search weighs a price against the way
     * there, so a claim worth a few steps would be walked into by whoever stands a few steps nearer.
     */
    static final double CLAIMED_COST = 200;

    private final Goal goal;
    private SortedMap<Cell, Double> prices = Collections.emptySortedMap();
    /** Stands the last plan priced as another body's. */
    private Set<Cell> claimed = Set.of();
    private final Set<Cell> dropped = new HashSet<>();
    /** Stands ever dropped: only the first time is news to the clocks, a stand a change gave back may be dropped again. */
    private final Set<Cell> everDropped = new HashSet<>();
    private final Map<Cell, Integer> centred = new HashMap<>();
    /** The stand the route in hand ends on; null while there is none. */
    private Cell aim;
    private Cell last;
    private Cell focus;

    Ends(Goal goal) {
        this.goal = goal;
    }

    /** Reads the stands on the world as it is now. False: there are none. */
    boolean read(Env env, Walk w, Frame f) {
        var found = new TreeMap<Cell, Double>();
        switch (goal) {
            case Goal.StandOn s -> s.cells().forEach(c -> found.put(c, 0.0));
            case Goal.Reach r -> reach(env, w, w.rules, f, found);
            case Goal.ReachAny any -> reach(env, w, w.rules, f, found);
            case Goal.Near n -> {
                focus = n.centre();
                return true;
            }
        }
        claimed = price(found, env, f);
        prices = found;
        focus = nearest(found, f).orElse(focus);
        return !found.isEmpty();
    }

    /**
     * The stands a reach goal would have if other jobs' cells could be cut, priced as {@link #read} prices them; empty for
     * any other goal. Nothing of this walk's own ends changes: it is what a walk with no stand asks before blaming them.
     */
    SortedMap<Cell, Double> withoutOthers(Env env, Walk w, Frame f) {
        var found = new TreeMap<Cell, Double>();
        if (claims()) reach(env, w, w.rules.withoutOthers(), f, found);
        price(found, env, f);
        return found;
    }

    /** The stand of these nearest the body; empty when there are none. */
    static Optional<Cell> nearest(SortedMap<Cell, Double> stands, Frame f) {
        return stands.keySet().stream().min(Comparator.comparingDouble((Cell c) -> f.pose.distanceTo(c)).thenComparing(c -> c));
    }

    /** Drops the stands that failed and prices the ones another body claimed; returns those. */
    private Set<Cell> price(Map<Cell, Double> found, Env env, Frame f) {
        found.keySet().removeAll(dropped);
        var theirs = new HashSet<>(Crowd.claims(env.ports.claims(), env.bodyId, f.tick));
        theirs.retainAll(found.keySet());
        theirs.forEach(c -> found.merge(c, CLAIMED_COST, Double::sum));
        return theirs;
    }

    private void reach(Env env, Walk w, WalkRules rules, Frame f, Map<Cell, Double> into) {
        var cuts = f.abilities().mayBreak() ? PlanRequests.cuts(env.live, rules, f.abilities(), w.kept()) : null;
        Predicate<Cell> placeable = PlanRequests.placeSupply(f.abilities()) > 0
            ? c -> !rules.protectedCells().contains(c) && !w.kept().contains(c) && !rules.others().test(c)
            : null;
        env.stances.stands(goal, f.crowd().occupied(), cuts, placeable).forEach((c, stand) -> into.put(c, stand.cost()));
    }

    /** Extra ticks by stand; empty for a near goal. */
    SortedMap<Cell, Double> prices() {
        return prices;
    }

    boolean anyDropped() {
        return !dropped.isEmpty();
    }

    /** The stand a route last ended on; null when none did. */
    Cell last() {
        return last;
    }

    /** What the walk heads for: the stand its route ends on, else the nearest one (a near goal's centre); null before the first plan. */
    Cell focus() {
        return aim != null ? aim : focus;
    }

    boolean claims() {
        return goal instanceof Goal.Reach || goal instanceof Goal.ReachAny;
    }

    /** Another body claimed this stand while the plan searched, so the plan did not know the price. */
    boolean lost(Cell stand, Env env, long tick) {
        return claims() && !claimed.contains(stand) && Crowd.claims(env.ports.claims(), env.bodyId, tick).contains(stand);
    }

    /** The route in hand ends here (null: on no stand). The claim moves along. */
    void aimAt(Cell stand, Env env, long tick) {
        if (aim != null && !aim.equals(stand)) release(env);
        aim = stand;
        if (stand != null) last = stand;
        renew(env, tick);
    }

    /**
     * Claims the stand in play, or renews the claim. A claim another body holds does not stop the
     * walk (claims are not truth): the price already steers other bodies away.
     */
    void renew(Env env, long tick) {
        if (aim == null || !claims()) return;
        ClaimKey key = ClaimKey.stand(aim);
        if (!env.ports.claims().renew(key, env.bodyId, tick)) env.ports.claims().claim(key, env.bodyId, tick);
    }

    /** A failed walk gives its stand back; an arrived one lets the claim run out. */
    void release(Env env) {
        if (aim != null && claims()) env.ports.claims().release(ClaimKey.stand(aim), env.bodyId);
    }

    /** True the first {@code times} times: a stand is centred on no more than that, then it works or it is dropped. */
    boolean centre(int times) {
        return centred.merge(focus(), 1, Integer::sum) <= times;
    }

    /** The stand in play does not work. True when that is news. */
    boolean drop(Env env) {
        release(env);
        boolean news = drop(aim);
        aim = null;
        return news;
    }

    /** Gives up the stands nobody has loaded; false when that is all of them, or none. */
    boolean dropUnloaded(Frame f) {
        var unloaded = new HashSet<Cell>();
        for (Cell c : prices.keySet()) if (f.facts.cell(c.x(), c.y(), c.z()) == null) unloaded.add(c);
        if (unloaded.isEmpty() || unloaded.size() == prices.size()) return false;
        unloaded.forEach(this::drop);
        return true;
    }

    private boolean drop(Cell stand) {
        dropped.add(stand);
        return everDropped.add(stand);
    }

    /** A change beside a dropped stand may be what made it fail: it is a stand again, as new. */
    /** Whether any stand was freed. */
    boolean lift(Cell changed) {
        return dropped.removeIf(stand -> {
            boolean near = Math.abs(changed.x() - stand.x()) <= 1 && Math.abs(changed.z() - stand.z()) <= 1
                && changed.y() >= stand.y() - 1 && changed.y() <= stand.y() + 2;
            if (near) centred.remove(stand);
            return near;
        });
    }
}
