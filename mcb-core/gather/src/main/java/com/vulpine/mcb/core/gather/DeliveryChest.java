package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.crew.CrewStock.Container;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.reach.FreeSpot;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The chests the job puts things into: those by the base, which fill one after the other. The one in use is kept while
 * it has room for what is brought; what the crew knows of the others says which is next, so a full one is not walked
 * to. When none has room the bodies make a new one, and it goes in the row of those that stand there ({@link #spot}).
 */
final class DeliveryChest {
    private static final Set<String> CHESTS = Set.of("minecraft:chest", "minecraft:barrel", "minecraft:trapped_chest");
    /** How long a chest that could not be used is left alone, and a full one is believed to be still full. */
    private static final long REFUSE_TICKS = 1200;
    private static final long LOOK_TICKS = 100;
    /** The base's chests stand within this of its middle: sideways, above and below. */
    private static final int AREA = 24, ABOVE = 6, BELOW = 12;
    /** More blocks of chests than a storeroom of this size has a use for. */
    private static final int LIMIT = 256;
    /** How long a row of chests may get to either side. */
    private static final int ROW = 16;

    private final String jobId;
    private final JobContext context;
    private final SupplyLedger supply;
    private final Supplier<Cell> base;
    private final Map<Cell, Long> refused = new LinkedHashMap<>();
    private final Set<Cell> filled = new TreeSet<>();
    private Cell chosen;
    private long nextLook;

    /** {@code base}: the middle of the base; null while the job has no home. */
    DeliveryChest(String jobId, JobContext context, SupplyLedger supply, Supplier<Cell> base) {
        this.jobId = jobId;
        this.context = context;
        this.supply = supply;
        this.base = base;
    }

    Cell chosen() { return chosen; }

    /** The middle of the base. */
    Cell base() { return base.get(); }

    /** The chests the job has delivered into. */
    Set<Cell> filled() { return Collections.unmodifiableSet(filled); }

    void deliveredInto(Cell cell) { filled.add(cell); }

    /** Whether a container there is one of the base's. */
    boolean inBase(Cell cell) {
        Cell middle = base.get();
        return middle != null && area(middle).area().contains(cell);
    }

    void set(Cell cell) {
        chosen = cell;
        refused.remove(cell);
        supply.addContainer(cell);
    }

    /** The chest to bring some of {@code load} to now; null when none has room. */
    Cell current(Map<String, Integer> load, long tick) {
        if (chosen != null) {
            String state = context.world().state(chosen);
            if (state != null && BoxSlots.of(state) == 0) refuse(chosen, "not_a_container", tick);
            else if (rank(chosen, load, tick) == Rank.FULL) refuse(chosen, "delivery_container_full", tick);
        }
        if (chosen == null && tick >= nextLook) {
            refused.values().removeIf(until -> until <= tick);
            nextLook = tick + LOOK_TICKS;
            Cell best = null;
            Rank rank = Rank.FULL;
            for (Cell cell : standing()) {
                if (refused.containsKey(cell)) continue;
                Rank is = rank(cell, load, tick);
                if (is.compareTo(rank) >= 0) continue;
                best = cell;
                rank = is;
            }
            if (best != null) set(best);
        }
        return chosen;
    }

    /** What the crew knows says of bringing a load there, the best first. FULL_ONCE: so long ago that it is worth a look. */
    private enum Rank { ROOM, UNOPENED, FULL_ONCE, FULL }

    private Rank rank(Cell cell, Map<String, Integer> load, long tick) {
        Container box = supply.stock().container(cell).orElse(null);
        if (box == null || !box.known()) return Rank.UNOPENED;
        var facts = supply.facts();
        int free = Math.max(0, supply.stock().slots(cell) - facts.slots(box.contents()));
        boolean room = !SupplyRules.fitFree(load, new Inventory(box.contents(), free), facts).isEmpty();
        return room ? Rank.ROOM : tick - box.seenTick() >= REFUSE_TICKS ? Rank.FULL_ONCE : Rank.FULL;
    }

    /** The base is so far off that its chests are not in sight, and the crew knows of none there it could use. */
    boolean outOfSight() {
        Cell middle = base.get();
        return chosen == null && middle != null && context.world().state(middle) == null;
    }

    /**
     * The base's chests, the nearest to its middle first, each double chest once: those that are seen, and those the crew
     * remembers where nothing is loaded.
     */
    private List<Cell> standing() {
        Cell middle = base.get();
        if (middle == null) return List.of();
        var seen = new TreeSet<Cell>();
        var remembered = supply.stock().containers(this::inBase).stream().map(Container::cell).filter(c -> context.world().state(c) == null);
        return Stream.concat(context.scan().find(area(middle)).stream().map(WorldScan.Found::cell), remembered)
            .filter(c -> seen.add(supply.stock().key(c)))
            .sorted(Comparator.comparingLong(middle::distanceSquared)).toList();
    }

    private static WorldScan.Query area(Cell middle) { return new WorldScan.Query(CHESTS, middle, AREA, ABOVE, BELOW, LIMIT); }

    /**
     * Where the next chest goes: at an end of the row a chest of the base stands in, so that all of them can still be
     * walked up to; with no such place beside one of them, and for the first of all by the middle of the base.
     */
    Optional<Cell> spot(ReachWorld world, Cell feet, Set<Cell> taken) {
        var standing = standing();
        for (Cell chest : standing) {
            boolean alongX = alongX(context.world().state(chest));
            for (int far = 1; far <= ROW; far++) {
                for (int side : new int[] {1, -1}) {
                    Cell end = chest.offset(alongX ? side * far : 0, 0, alongX ? 0 : side * far);
                    if (!taken.contains(end) && !end.equals(feet) && inRow(chest, end, alongX, side, far) && FreeSpot.free(world, end)) return Optional.of(end);
                }
            }
        }
        return FreeSpot.near(world, standing.isEmpty() ? base.get() : standing.getFirst(), feet, taken);
    }

    /** Nothing but chests stands between the two. */
    private boolean inRow(Cell chest, Cell end, boolean alongX, int side, int far) {
        for (int i = 1; i < far; i++) {
            String state = context.world().state(chest.offset(alongX ? side * i : 0, 0, alongX ? 0 : side * i));
            if (BoxSlots.of(state) == 0) return false;
        }
        return true;
    }

    /** A row goes to the sides of a chest, not out of its front: one that looks east or west stands in a row along z. */
    private static boolean alongX(String state) {
        String facing = BlockState.parse(state).property("facing");
        return !"east".equals(facing) && !"west".equals(facing);
    }

    void refuse(Cell cell, String why, long tick) {
        refused.put(cell, tick + REFUSE_TICKS);
        if (!cell.equals(chosen)) return;
        chosen = null;
        nextLook = tick;
        context.hub().emit(jobId, "job_chest_given_up", Map.of("cell", cell.text(), "reason", why));
    }
}
