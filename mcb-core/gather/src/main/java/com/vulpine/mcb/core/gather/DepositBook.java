package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import com.vulpine.mcb.core.trees.Tree;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The deposits a job has found. A noted block of a vein or a tree is bounded into the whole of it, and deposits that
 * turn out to be one are merged into the older. Nothing is watched: a deposit is read from the live world when it is
 * asked about, so what anyone broke is gone from it then.
 */
final class DepositBook {
    /** How a block lies, what it drops and how much of it. */
    private record Source(DepositKind form, String item, double perBlock) {}

    /** The lowest first, so the lowest cell of a deposit is the one its id names. */
    private static final Comparator<Cell> BOTTOM_UP =
        Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z);

    private final GamePack pack;
    private final Supplier<WorldView> world;
    private final Wants wants;
    private final Predicate<Cell> kept;
    private final Supplier<Cell> localHome;
    /** The blocks that make deposits; every other block is bulk. */
    private final Map<String, Source> sources = new TreeMap<>();
    private final Set<String> ores;
    /** Every deposit there has been, oldest first; those merged away answer for the one they became. */
    private final List<Deposit> made = new ArrayList<>();
    private final Map<String, Deposit> byId = new HashMap<>();
    private final Map<Cell, Deposit> held = new HashMap<>();
    /** The blocks of deposits that bodies of the job set about breaking, and which body. */
    private final Map<Cell, String> breaking = new HashMap<>();

    /**
     * @param kept the blocks the job leaves alone
     * @param localHome the home of a job that may only work round it; gives null for one that may go further
     */
    DepositBook(GamePack pack, Supplier<WorldView> world, Wants wants, Predicate<Cell> kept, Supplier<Cell> localHome) {
        this.pack = pack;
        this.world = world;
        this.wants = wants;
        this.kept = kept;
        this.localHome = localHome;
        new TreeMap<>(new GatherSources(pack, Set.of()).blocks).forEach((item, from) -> from.stream()
            .filter(b -> b.deposit() != DepositKind.BULK)
            .forEach(b -> sources.merge(b.block(), new Source(b.deposit(), item, b.yield()),
                (was, is) -> is.perBlock() > was.perBlock() ? is : was)));
        ores = sources.entrySet().stream().filter(e -> e.getValue().form() == DepositKind.VEIN).map(Map.Entry::getKey)
            .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Records the deposit this block is part of. A block already in one is answered with it; else it is bounded: a
     * fellable tree as {@link FellTree} bounds it, and anything else as the 26-connected blocks that drop the same item.
     * Empty for a block that makes no deposit, is not loaded, or is out of a local job's reach.
     */
    Optional<Deposit> note(Cell cell) {
        if (!inScope(cell)) return Optional.empty();
        String state = world.get().state(cell);
        if (state == null) return Optional.empty();
        var holder = held.get(cell);
        if (holder != null) {
            if (holder.matches(state)) return Optional.of(holder);
            refresh(holder);
        }
        var source = sources.get(BlockState.name(state));
        if (source == null) return Optional.empty();
        if (source.form() == DepositKind.TREE) {
            if (kept.test(cell)) return Optional.empty();
            var tree = FellTree.of(world.get(), kept, cell).flatMap(this::tree);
            if (tree.isPresent()) return tree;
        }
        return Optional.of(fill(cell, source));
    }

    /** The blocks that lie in veins and are no logs. */
    Set<String> ores() { return ores; }

    /** The deposits, oldest first. */
    List<Deposit> deposits() { return made.stream().filter(d -> d.mergedInto == null).toList(); }

    /** The deposit of this id, or the one it was merged into. */
    Optional<Deposit> get(String id) { return Optional.ofNullable(byId.get(id)).map(Deposit::current); }

    /** The deposit that holds this block, as last read. */
    Optional<Deposit> at(Cell cell) { return Optional.ofNullable(held.get(cell)); }

    /** The deposit this body is seated on. */
    Optional<Deposit> seatOf(String body) {
        return deposits().stream().filter(d -> d.seats().containsKey(body)).findFirst();
    }

    /** A body of the job sets about breaking this block: when it is found gone, it was broken by the job. */
    void breaking(Cell cell, String body) {
        if (held.containsKey(cell)) breaking.put(cell, body);
    }

    /** Drops what no longer stands. A block that is not loaded is not known to be gone, and stays. */
    void refresh(Deposit deposit) {
        var now = deposit.current();
        for (Cell cell : List.copyOf(now.cells)) {
            String state = world.get().state(cell);
            if (state == null || now.matches(state)) continue;
            now.cells.remove(cell);
            held.remove(cell);
            String by = breaking.remove(cell);
            if (by == null) continue;
            now.broken++;
            now.seats.computeIfPresent(by, (body, seat) -> new Deposit.Seat(seat.anchor(), true));
        }
    }

    /**
     * The blocks of the deposit that can be worked now: loaded and standing, no water or lava against them (nor, under
     * ground, anything unknown), and not kept.
     */
    List<Cell> workable(Deposit deposit) {
        refresh(deposit);
        var live = world.get();
        return deposit.current().cells.stream().filter(cell -> {
            String state = live.state(cell);
            return state != null && !kept.test(cell) && Candidates.sealed(live, cell, !underground(BlockState.name(state)));
        }).toList();
    }

    /** What the known deposits are expected to give towards the want, leaving out what some body found no way to. */
    double covered(String want, Set<Cell> rejected) {
        return deposits().stream().filter(d -> wants.fills(want, d.item()))
            .mapToDouble(d -> d.workable().stream().filter(c -> !rejected.contains(c)).count() * d.perBlock()).sum();
    }

    /** What the deposits other bodies sit on are still to give towards the want: the team's work in hand. */
    double coming(String want, String body) {
        return deposits().stream().filter(d -> wants.fills(want, d.item()) && d.seats().keySet().stream().anyMatch(b -> !b.equals(body)))
            .mapToDouble(Deposit::remaining).sum();
    }

    /** The body is on no deposit any more. */
    void unseat(String body) { deposits().forEach(d -> d.unseat(body)); }

    /** The body is on no deposit it has not begun: a seat is kept only by a body that has broken a block of it. */
    void unseatUnstarted(String body) { deposits().stream().filter(d -> !d.started(body)).forEach(d -> d.unseat(body)); }

    private boolean underground(String block) {
        var source = pack.sources().get(block);
        return source != null && "underground".equals(source.where());
    }

    private boolean inScope(Cell cell) {
        Cell home = localHome.get();
        return home == null || Candidates.near(cell, home);
    }

    /**
     * The deposit of a fellable tree: a new one, or the one that holds part of it already, as when the rest comes into
     * view. Log veins that lie wholly inside it and have nobody on them were this tree seen badly, and become it. Empty
     * when the logs are part of a vein that stays one: bodies on it are not moved to another kind under their feet.
     */
    private Optional<Deposit> tree(Tree tree) {
        var logs = tree.allLogs();
        logs.stream().map(held::get).filter(d -> d != null).distinct().toList().forEach(this::refresh);
        var same = new LinkedHashSet<Deposit>();
        logs.stream().map(held::get).filter(d -> d != null).forEach(same::add);
        if (same.stream().anyMatch(d -> d.kind() == DepositKind.VEIN && (!d.seats.isEmpty() || !logs.containsAll(d.cells)))) {
            return Optional.empty();
        }
        var live = world.get();
        Cell lowest = logs.stream().filter(c -> isTreeLog(live.state(c))).min(BOTTOM_UP).orElseThrow();
        var source = sources.get(BlockState.name(live.state(lowest)));
        var target = same.stream().filter(d -> d.kind() == DepositKind.TREE).min(Comparator.comparingInt(d -> d.age))
            .orElseGet(() -> {
                String id = id(DepositKind.TREE, source.item(), lowest);
                var there = byId.get(id);
                return there != null && there.mergedInto == null ? there
                    : create(id, DepositKind.TREE, source);
            });
        same.stream().filter(d -> d != target).forEach(d -> merge(target, d));
        logs.forEach(c -> {
            target.blocks.add(BlockState.name(live.state(c)));
            target.cells.add(c);
            held.put(c, target);
        });
        return Optional.of(target);
    }

    private boolean isTreeLog(String state) {
        var source = sources.get(BlockState.name(state));
        return source != null && source.form() == DepositKind.TREE;
    }

    /** The vein the block is part of: what is new of it, and every vein of the same item it touches, as one. */
    private Deposit fill(Cell seed, Source source) {
        var blocks = sources.entrySet().stream()
            .filter(e -> e.getValue().form() == source.form() && e.getValue().item().equals(source.item()))
            .map(Map.Entry::getKey).collect(Collectors.toSet());
        var fill = new Fill(source, blocks);
        fill.take(seed);
        fill.run();
        Cell lowest = fill.found.stream().min(BOTTOM_UP).orElseThrow();
        String id = id(DepositKind.VEIN, source.item(), lowest);
        var there = byId.get(id);
        if (there != null && there.mergedInto == null) {
            // Two deposits cannot go by one name, so the one that has it is read along with what was just found.
            fill.join(there);
            fill.run();
        }
        var target = fill.touched.stream().min(Comparator.comparingInt(d -> d.age))
            .orElseGet(() -> create(id, DepositKind.VEIN, source));
        fill.touched.stream().filter(d -> d != target).forEach(d -> merge(target, d));
        target.blocks.addAll(blocks);
        fill.found.forEach(c -> {
            target.cells.add(c);
            held.put(c, target);
        });
        target.open = fill.open;
        return target;
    }

    /**
     * One flood fill. It runs on through the veins it meets, so that all their surroundings are read again, and has no
     * limit of size: the loaded world and the vein itself bound it.
     */
    private final class Fill {
        private final Source source;
        private final Set<String> blocks;
        private final ArrayDeque<Cell> queue = new ArrayDeque<>();
        private final Set<Cell> seen = new HashSet<>();
        /** The blocks that are in no deposit yet. */
        final List<Cell> found = new ArrayList<>();
        final Set<Deposit> touched = new LinkedHashSet<>();
        boolean open;

        Fill(Source source, Set<String> blocks) {
            this.source = source;
            this.blocks = blocks;
        }

        void take(Cell cell) {
            seen.add(cell);
            found.add(cell);
            queue.add(cell);
        }

        void run() {
            while (!queue.isEmpty()) {
                Cell cell = queue.poll();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) meet(cell.offset(dx, dy, dz));
                    }
                }
            }
        }

        private void meet(Cell cell) {
            if (seen.contains(cell) || !inScope(cell)) return;
            String state = world.get().state(cell);
            if (state == null) open = true;
            var holder = held.get(cell);
            if (holder != null && state != null && !holder.matches(state)) {
                refresh(holder);
                holder = null;
            }
            if (holder != null) {
                if (holder.kind() == DepositKind.VEIN && holder.item().equals(source.item())) join(holder);
            } else if (state != null && blocks.contains(BlockState.name(state))
                && !(source.form() == DepositKind.TREE && kept.test(cell))) {
                take(cell);
            }
        }

        private void join(Deposit vein) {
            if (!touched.add(vein)) return;
            refresh(vein);
            for (Cell cell : vein.cells) {
                if (!seen.add(cell)) continue;
                if (world.get().state(cell) == null) open = true;
                queue.add(cell);
            }
        }
    }

    private static String id(DepositKind kind, String item, Cell lowest) {
        return kind.name().toLowerCase(Locale.ROOT) + ":" + item + "@" + lowest.text();
    }

    private Deposit create(String id, DepositKind kind, Source source) {
        var deposit = new Deposit(this, made.size(), id, kind, source.item(), source.perBlock());
        made.add(deposit);
        byId.put(id, deposit);
        return deposit;
    }

    /** Moves all that one deposit has into another, which it is from then on. */
    private void merge(Deposit into, Deposit from) {
        into.blocks.addAll(from.blocks);
        from.cells.forEach(c -> {
            into.cells.add(c);
            held.put(c, into);
        });
        into.broken += from.broken;
        from.seats.forEach((body, seat) -> carry(into, body, seat));
        from.cells.clear();
        from.seats.clear();
        from.mergedInto = into;
    }

    /** A started seat counts for more than one that is not; a tree keeps one seat. */
    private static void carry(Deposit into, String body, Deposit.Seat seat) {
        var there = into.seats.get(body);
        if (there != null) {
            if (seat.started() && !there.started()) into.seats.put(body, seat);
            return;
        }
        if (into.kind() == DepositKind.TREE && !into.seats.isEmpty()) {
            if (!seat.started() || into.seats.values().stream().anyMatch(Deposit.Seat::started)) return;
            into.seats.clear();
        }
        into.seats.put(body, seat);
    }
}
