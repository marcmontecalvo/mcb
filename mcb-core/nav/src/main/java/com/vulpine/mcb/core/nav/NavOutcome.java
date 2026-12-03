package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The structured end of one walk, for callers and logs. reason is "" when it arrived (else a
 * {@link GoToAction} code). spot: the standing spot reached or last walked to (null if none).
 * targets: what a reach goal's body can work from where it arrived (empty when it failed, or
 * arrived because nothing was left to do).
 * placed: footholds this walk placed (the job cleans them up or adopts them as scaffolds);
 * broken: cells it broke with the state they had. boxedIn: the body is shut in: the start of the
 * last plan has no footing, or the plan tried every move there was and none led more than 9 blocks
 * from the start. lastPlan: the last planner
 * status; motorReason: the last motor reason that forced a replan; damage: hit points the body
 * lost while the walk ran (falls, mobs, hunger); noSpotWhy: for no_spot, the reach unit's refusal
 * counts such as {@code no_line_of_sight=27 out_of_reach=40} ("" otherwise); othersCells: for {@code others_cells},
 * the other jobs' cells the relaxed route would edit (empty otherwise).
 */
public record NavOutcome(String reason, Pose end, Cell spot, long ticks, int plans, int replans, String lastPlan,
                         String motorReason, boolean boxedIn, List<Cell> placed, Map<Cell, String> broken,
                         double damage, String noSpotWhy, SortedSet<Cell> targets, SortedSet<Cell> othersCells) {
    /** An outcome that names no other job's cells. */
    public NavOutcome(String reason, Pose end, Cell spot, long ticks, int plans, int replans, String lastPlan,
                      String motorReason, boolean boxedIn, List<Cell> placed, Map<Cell, String> broken,
                      double damage, String noSpotWhy, SortedSet<Cell> targets) {
        this(reason, end, spot, ticks, plans, replans, lastPlan, motorReason, boxedIn, placed, broken, damage, noSpotWhy,
            targets, new TreeSet<>());
    }

    public NavOutcome {
        othersCells = Collections.unmodifiableSortedSet(new TreeSet<>(othersCells));
        targets =Collections.unmodifiableSortedSet(new TreeSet<>(targets));
        placed = List.copyOf(placed);
        broken = Collections.unmodifiableMap(new TreeMap<>(broken));
    }

    public boolean arrived() {
        return reason.isEmpty();
    }

    /** One line for logs: {@code end=1.50,64.00,2.50 spot=1,64,2 ticks=40 plans=1 ...}. */
    public String text() {
        StringBuilder b = new StringBuilder();
        if (end != null) b.append(String.format(java.util.Locale.ROOT, "end=%.2f,%.2f,%.2f ", end.x(), end.y(), end.z()));
        if (spot != null) b.append("spot=").append(spot.text()).append(' ');
        if (!targets.isEmpty()) b.append("targets=").append(targets.size()).append(' ');
        b.append("ticks=").append(ticks).append(" plans=").append(plans).append(" replans=").append(replans);
        if (!lastPlan.isEmpty()) b.append(" last_plan=").append(lastPlan);
        if (!motorReason.isEmpty()) b.append(" motor=").append(motorReason);
        if (boxedIn) b.append(" boxed_in");
        if (!placed.isEmpty()) b.append(" placed=").append(placed.size());
        if (!broken.isEmpty()) b.append(" broken=").append(broken.size());
        if (damage > 0) b.append(" damage=").append(damage);
        if (!noSpotWhy.isEmpty()) b.append(" refusals=").append(noSpotWhy);
        if (!othersCells.isEmpty()) b.append(" others=").append(othersCells.size());
        return b.toString();
    }
}
