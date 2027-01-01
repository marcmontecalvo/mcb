package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.order.BuildOrder;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.Pool;
import com.vulpine.mcb.core.build.scaffold.Cleanup;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Where a phase's ready tasks come from. Structure and details share the order rules (details wait,
 * doors last, uses after breaks: all inside {@link BuildOrder#pool}); cleanup takes the job's scaffolds
 * back ({@link CleanupTasks}). Site prep, trees and materials add their own source here when their
 * pieces land, without touching the workers.
 */
@FunctionalInterface
public interface TaskSource {
    /**
     * @param aside         cells the job has set aside for now (a task on one is not work it can do)
     * @param towersPending scaffolding is still to go up for a cell no stance reaches, so what stands stays
     * @param towered       a cell an active tower of the crew holds (its scaffold is the tower's, no stray)
     */
    Pool tasks(Plan plan, BuildBoard board, Predicate<Cell> aside, boolean towersPending, Predicate<Cell> towered);

    /** The sources this piece ships: structure and details from the build order, cleanup of scaffolds. */
    static Map<Phase, TaskSource> standard() {
        Map<Phase, TaskSource> out = new EnumMap<>(Phase.class);
        CleanupTasks cleanup = new CleanupTasks();
        out.put(Phase.STRUCTURE, (plan, board, aside, towers, towered) -> towers ? structure(uncovered(BuildOrder.pool(plan, board.wide()), board), board.wide()) : uncovered(BuildOrder.pool(plan, board.wide()), board));
        out.put(Phase.DETAILS, (plan, board, aside, towers, towered) -> detailsThenCleanup(plan, board, aside, towers, towered, cleanup));
        out.put(Phase.CLEANUP, (plan, board, aside, towers, towered) -> with(uncovered(BuildOrder.pool(plan, board.wide()), board), cleanup.all(board)));
        return out;
    }

    /**
     * A job that gave the house up: its temporary blocks come down, and of the template only what has been taken out since
     * is work, not what was {@code unbuilt} by then.
     */
    static Pool cleanupOnly(Plan plan, BuildBoard board, Set<Cell> unbuilt) {
        List<BuildTask> holes = uncovered(BuildOrder.pool(plan, board.wide()), board).tasks().stream()
            .filter(t -> t.kind() == BuildTask.Kind.PLACE && !unbuilt.contains(t.cell())).toList();
        return with(new Pool(plan.version(), holes, new LinkedHashMap<>(), false),
            Cleanup.actions(board.template(), board.world(), board.scaffolds().keySet()));
    }

    static boolean temporary(BuildTask t) {
        return t.kind() == BuildTask.Kind.SCAFFOLD && !t.permanent();
    }

    /**
     * While a tower is still to go up for a structure cell the details wait as they do for any other cell of it, and no
     * cell gets a temporary block to be placed against: the tower's cell may be the block it goes against. On a wide site
     * there is always one to go up somewhere, and the details of the floors that are done are nothing to it, nor are the columns that the lamps of its
     * ceilings go in against: forty of them waited to the end for the last towers of the live tower (December 31).
     */
    private static Pool structure(Pool pool, boolean wide) {
        return new Pool(pool.version(), pool.tasks().stream().filter(t -> (wide || !t.detail()) && !t.door() && (wide || !temporary(t))).toList(), pool.needs(), pool.needScaffoldItem());
    }

    /**
     * Details from the build order, after the indoor strays are taken down (stances inside would be
     * crowded by them); the scaffolds come down once no other work is left and no tower is still to go up. A resumed stage's scaffolds
     * stood in four detail cells of house-large and the doors waited on those details, so waiting for
     * the plan to finish before cleanup would never end. Those nobody needs for the last few come down
     * before that ({@link LastWays}). A scaffold fallback is work (towers can be
     * raised for it) unless it is set aside.
     */
    private static Pool detailsThenCleanup(Plan plan, BuildBoard board, Predicate<Cell> aside, boolean towersPending,
                                           Predicate<Cell> towered, CleanupTasks cleanup) {
        Pool pool = uncovered(BuildOrder.pool(plan, board.wide()), board);
        if (board.scaffolds().isEmpty()) return pool;
        // on a wide site somebody is still up on them: LastWays says which may go
        List<Cell> breaks = board.wide() ? List.of() : new ArrayList<>(cleanup.indoorStrays(board, towered));
        if (towersPending) return with(pool, breaks); // a tower for the last cells needs the one standing
        if (left(pool, plan, aside).isEmpty()) return with(pool, cleanup.all(board));
        return with(pool, breaks);
    }

    /**
     * A shovel makes a path only of ground with nothing on it: a scaffold that stands there comes out first, and until then, or with anything else on
     * it, the ground waits. Bots went from path to path of the base and dug at each of them in vain (live, December 31).
     */
    private static Pool uncovered(Pool pool, BuildBoard board) {
        Predicate<BuildTask> covered = t -> t.tills() && !BlockState.isAir(String.valueOf(board.world().state(t.cell().offset(0, 1, 0))));
        if (pool.tasks().stream().noneMatch(covered)) return pool;
        List<Cell> off = pool.tasks().stream().filter(covered).map(t -> t.cell().offset(0, 1, 0)).filter(board.scaffolds()::containsKey).toList();
        return with(new Pool(pool.version(), pool.tasks().stream().filter(covered.negate()).toList(), pool.needs(), pool.needScaffoldItem()), off);
    }

    /** The cells of the pool somebody may still do: neither given up nor a scaffold set aside. */
    static List<Cell> left(Pool pool, Plan plan, Predicate<Cell> aside) {
        return pool.tasks().stream()
            .filter(t -> !plan.givenUp().contains(t.cell()) && !(t.kind() == BuildTask.Kind.SCAFFOLD && aside.test(t.cell())))
            .map(BuildTask::cell).toList();
    }

    static Pool with(Pool pool, List<Cell> breaks) {
        if (breaks.isEmpty()) return pool;
        List<BuildTask> tasks = new ArrayList<>(pool.tasks());
        int rank = -breaks.size();
        Set<Cell> there = new HashSet<>();
        for (BuildTask t : tasks) if (t.kind() == BuildTask.Kind.BREAK) there.add(t.cell());
        for (Cell c : breaks) {
            if (!there.add(c)) continue;
            tasks.add(new BuildTask(BuildTask.Kind.BREAK, c, null, null, Map.of(), null, false, rank++, false, false, false, false));
        }
        return new Pool(pool.version(), tasks, new LinkedHashMap<>(pool.needs()), pool.needScaffoldItem());
    }
}
