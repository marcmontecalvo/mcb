package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Effort;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.SpotRequest;
import com.vulpine.mcb.core.reach.Verdict;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.reach.Walks;
import com.vulpine.mcb.core.reach.Work;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.scaffold.Footing;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;
import java.util.function.ToIntFunction;

/**
 * The production {@link WorkReach}: the reach unit's rules (what the executor accepts) over the live
 * world. A body that stands where {@link #spots} says is a body whose {@link #check} passes, because
 * both ask the same {@code ReachCheck} on the same cells.
 *
 * <p>One {@link ReachWorld} per question, or per decision ({@link #inOneWorld}): it caches what it reads and must not
 * outlive the tick.
 *
 * <p>What a caller must know:
 * <ul>
 * <li>{@link #spots} is a {@code Batch} plan, so each task is named by the one stand the batch gives it
 *     (best first: most work per step walked), not by every stand that reaches it. The worker has fewer
 *     alternatives when claims or pairings rule a stand out; it asks again next tick.</li>
 * <li>A wall sign or banner hangs on any "legacy solid" block (a bed, a bottom slab), a ladder or torch
 *     needs a sturdy face, a plant needs a solid block: the executor's rules.</li>
 * <li>Walk costs are the flood's steps (level 1, up 2, drops up to {@link #MAX_DROP}, doors, scaffolding
 *     columns), not blocks.</li>
 * <li>No search box around the tasks: the flood is bounded by its cell limit, and a search that hit it
 *     is {@code complete == false}.</li>
 * </ul>
 */
public final class ReachWork implements WorkReach {
    /** The longest fall a walk makes (the flood's and the navigator's default). */
    public static final int MAX_DROP = SpotRequest.DEFAULT_DROP;
    /**
     * Stands one question plans. Each takes a pass over every candidate cell around every task left,
     * so the cap bounds the decision; a search that stops here with tasks left is not complete.
     */
    static final int SPOTS = 8;

    /** A scaffold as it stands on the ground or hangs from its tower; a body walks on and in either the same way. */
    static final String SCAFFOLD ="minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private final WorldView world;
    private final BlockShapes shapes;
    private final BlockTable blocks;
    private final int spotLimit;
    private final boolean flying;
    /** One count for this port and every one made from it. */
    private final Effort effort;
    /** What {@link #inOneWorld} reads now, and the walks found in it; null outside of it. */
    private ReachWorld held;
    private Batch heldBatch;

    public ReachWork(WorldView world, BlockShapes shapes, BlockTable blocks) {
        this(world, shapes, blocks, SPOTS);
    }

    ReachWork(WorldView world, BlockShapes shapes, BlockTable blocks, int spotLimit) {
        this(world, shapes, blocks, spotLimit, false, new Effort());
    }

    private ReachWork(WorldView world, BlockShapes shapes, BlockTable blocks, int spotLimit, boolean flying, Effort effort) {
        this.effort = effort;
        this.flying = flying;
        this.world = world;
        this.shapes = shapes;
        this.blocks = blocks;
        this.spotLimit = spotLimit;
    }

    @Override
    public WalkFlood inside(Cell from, Box within, int limit) {
        return WalkFlood.inside(reachWorld(), from, within, MAX_DROP, limit);
    }

    @Override
    public WalkFlood around(Cell from, int cells) {
        return (heldBatch != null ? heldBatch : new Batch(reachWorld())).flood(from, MAX_DROP, cells);
    }

    @Override
    public <T> T inOneWorld(ToIntBiFunction<Cell, Cell> shared, Supplier<T> decision) {
        if (held != null) return decision.get();
        held = reachWorld();
        heldBatch = Batch.sharing(held, shared);
        try {
            return decision.get();
        } finally {
            held = null;
            heldBatch = null;
        }
    }

    private ReachWorld reachWorld() {
        if (held != null) return held;
        ReachWorld plain = new ReachWorld(world, shapes, blocks, effort);
        return flying ? plain.flying() : plain;
    }

    @Override
    public WorkReach flying() {
        return flying ? this : new ReachWork(world, shapes, blocks, spotLimit, true, effort);
    }

    @Override
    public Effort effort() {
        return effort;
    }

    @Override
    public ReachWorld world() {
        return reachWorld();
    }

    /**
     * A scaffold is a place of its item; a place carries its state. The state of a scaffold task is its
     * item id, which is a block id too (scaffolding, dirt). A light struck in an open cell, or a bucket used on air or on a fluid, has no
     * face there to click: it is reached as a place is, against what stands beside the cell, or by the surface of the source.
     */
    static Work workOf(ReachWorld world, BuildTask t) {
        return switch (t.kind()) {
            case BREAK -> Work.breakAt(t.cell());
            case USE -> t.strikes() ? Work.place(t.cell(), "minecraft:fire[age=0]") : t.bucket() && world.blocks().replaceable(world.state(t.cell()))
                ? Work.place(t.cell(), t.leaves()) : t.tills() ? Work.till(t.cell()) : Work.use(t.cell());
            case PLACE, SCAFFOLD -> Work.place(t.cell(), t.state());
            // a shelf's slot is filled by a click on its own part of the front; words go on the side they are for; what a sign says is read from either
            case FILL -> t.fixture() != null ? hang(world, t.fixture()) : !t.slots().isEmpty() ? Work.fill(t.cell(), t.slots().stream().map(SlotItem::slot).toList())
                : t.sign() == null || t.sign().text() == null ? Work.use(t.cell())
                : Work.useSide(t.cell(), t.sign().front());
        };
    }

    private static Work hang(ReachWorld world, Fixture f) {
        return Work.hang(f.mount(world.opensToFloor(f.cell())), f.side());
    }

    /** Arrival as the executor sees it: the real eye, not crowding a place target. */
    @Override
    public String check(Cell feet, BuildTask task) {
        return drops(feet, task) ? OWN_FOOTING : check(reachWorld().at(feet), task);
    }

    @Override
    public String check(Pose body, BuildTask task) {
        if (drops(body.cell(), task)) return OWN_FOOTING;
        ReachWorld w = reachWorld();
        Verdict v = new com.vulpine.mcb.core.reach.Spots(w).arrived(body, workOf(w, task).goal(), Set.of());
        return v.ok() ? null : v.reason();
    }

    @Override
    public WorkReach.Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken) {
        return spots(from, tasks, taken, spotLimit);
    }

    @Override
    public WorkReach.Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken, int most) {
        WorkReach.Spots found = plan(from, tasks, taken, most);
        Set<Cell> avoid = new HashSet<>(taken);
        List<Spot> safe = new ArrayList<>();
        boolean complete = true;
        for (int again = 0; ; again++) {
            List<BuildTask> left = new ArrayList<>();
            for (Spot s : found.spots()) {
                List<BuildTask> falls = s.covers().stream().filter(t -> drops(s.stand(), t)).toList();
                if (falls.isEmpty()) {
                    safe.add(s);
                    continue;
                }
                avoid.add(s.stand());
                left.addAll(falls);
                List<BuildTask> rest = s.covers().stream().filter(t -> !falls.contains(t)).toList();
                if (!rest.isEmpty()) safe.add(new Spot(s.stand(), s.walk(), rest));
            }
            complete &= found.complete();
            if (left.isEmpty() && again == 0) return found;
            if (left.isEmpty() || again == OTHER_STANDS) return new WorkReach.Spots(safe, complete && left.isEmpty(), complete ? found.only() : null);
            found = plan(from, left, avoid, most);
        }
    }

    /** So many times another stand is looked for than one that comes down with the scaffolding to be broken. */
    private static final int OTHER_STANDS = 3;
    private static final String OWN_FOOTING = "own_footing";

    private WorkReach.Spots plan(Cell from, Collection<BuildTask> tasks, Set<Cell> taken, int most) {
        ReachWorld w = reachWorld();
        return StandPlan.of(w, heldBatch != null ? heldBatch : new Batch(w), from, tasks, taken, Math.min(most, spotLimit));
    }

    private boolean drops(Cell feet, BuildTask task) {
        return task.kind() == BuildTask.Kind.BREAK && States.isScaffolding(world.state(task.cell())) && Footing.drops(world, feet, task.cell());
    }

    @Override
    public List<Cell> wayOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out) {
        return WayFinder.find(reachWorld(), from, placed, out, MAX_DROP);
    }

    @Override
    public List<Cell> wayOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out, int limit, ToIntFunction<Cell> left, Set<Cell> dead) {
        return WayFinder.find(reachWorld(), from, placed, out, MAX_DROP, limit, left, dead);
    }

    @Override
    public Cell beyond(Collection<Cell> starts, Map<Cell, String> placed, Set<Cell> known, int limit, Predicate<Cell> out) {
        return WalkFlood.beyond(placed.isEmpty() ? reachWorld() : reachWorld().with(placed), starts, known, MAX_DROP, limit, out);
    }

    @Override
    public List<Cell> dropOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out, double health) {
        return WayFinder.find(reachWorld(), from, placed, out, WalkFlood.survivableDrop(health));
    }

    @Override
    public boolean harvests(String state, Set<String> carried) {
        return blocks.harvestable(state, null) || carried.stream().anyMatch(item -> blocks.harvestable(state, item));
    }

    @Override
    public String lowestTool(String state, com.vulpine.mcb.core.body.Inventory inventory) {
        return blocks.lowestTool(state, inventory);
    }

    @Override
    public WorkReach with(Map<Cell, String> placed) {
        Map<Cell, String> over = Map.copyOf(placed);
        return new ReachWork(c -> {
            String s = over.get(c);
            return s != null ? s : world.state(c);
        }, shapes, blocks, spotLimit, flying, effort);
    }

    @Override
    public Ways ways(Cell from) {
        ReachWorld w = reachWorld();
        Walks walks = new Walks(w, from, MAX_DROP);
        return new Ways() {
            @Override
            public boolean to(Cell to, Collection<Cell> scaffolding) {
                Map<Cell, String> built = new HashMap<>();
                for (Cell c : scaffolding) built.put(c, SCAFFOLD);
                return walks.reaches(to, built);
            }

            @Override
            public Set<Cell> into(BuildTask task) {
                return walks.into(workOf(w, task).goal());
            }

            @Override
            public Set<Cell> before(Collection<Cell> stands) {
                return walks.before(stands);
            }
        };
    }

    @Override
    public Map<String, Integer> refusals(Cell from, BuildTask task, Set<Cell> taken) {
        ReachWorld w = reachWorld();
        SpotRequest request = SpotRequest.of(workOf(w, task).goal(), from).occupied(taken);
        return new com.vulpine.mcb.core.reach.Spots(w).refusals(request);
    }
}
