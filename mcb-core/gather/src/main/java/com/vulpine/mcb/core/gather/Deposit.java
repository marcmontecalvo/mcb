package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * A found source with its exact blocks, shared by a job: a vein, split between the bodies on it by side, or a tree,
 * which one body fells. Its {@link DepositBook} makes it and keeps it true to the world. A deposit that turned out to
 * be part of an older one answers for that one from then on.
 */
final class Deposit {
    /**
     * A body's place on a deposit.
     *
     * @param anchor where it digs: the block it is breaking, else its next, else its last, else where it came in
     * @param started it has broken a block of the deposit
     */
    record Seat(Cell anchor, boolean started) {}

    private final DepositBook book;
    /** Where it stands among the deposits of its book: lower is older. */
    final int age;
    private final String id;
    private final DepositKind kind;
    private final String item;
    private final double perBlock;
    // What follows is the book's to change.
    final Set<String> blocks = new TreeSet<>();
    final SortedSet<Cell> cells = new TreeSet<>();
    final SortedMap<String, Seat> seats = new TreeMap<>();
    int broken;
    boolean open;
    /** The older deposit this one turned out to be part of; null while it is its own. */
    Deposit mergedInto;

    Deposit(DepositBook book, int age, String id, DepositKind kind, String item, double perBlock) {
        this.book = book;
        this.age = age;
        this.id = id;
        this.kind = kind;
        this.item = item;
        this.perBlock = perBlock;
    }

    /** The deposit this one is now: itself, unless it was merged into an older one. */
    Deposit current() {
        return mergedInto == null ? this : mergedInto.current();
    }

    /** Its kind, item and lowest cell as first seen, so that whoever finds it names it alike. */
    String id() { return current().id; }
    /** {@code VEIN} or {@code TREE}; the logs of what is no fellable tree lie as a vein. */
    DepositKind kind() { return current().kind; }
    /** What its blocks drop. */
    String item() { return current().item; }
    /** What one of its blocks is expected to give. */
    double perBlock() { return current().perBlock; }
    /** The kinds of block it is made of. */
    Set<String> blocks() { return Collections.unmodifiableSet(current().blocks); }
    /** The blocks that stood when it was last read. */
    Set<Cell> cells() { return Collections.unmodifiableSet(current().cells); }
    /** How many of its blocks bodies of the job broke. */
    int broken() { return current().broken; }
    /** It ran into unloaded cells, so there may be more of it. */
    boolean open() { return current().open; }
    /** Who is on it, by body id. */
    Map<String, Seat> seats() { return Collections.unmodifiableMap(current().seats); }

    /** Whether a block of this state belongs to it. */
    boolean matches(String state) { return current().blocks.contains(BlockState.name(state)); }

    /** Seats the body, or moves its anchor. False for a tree another body has: a tree is one body's. */
    boolean seat(String body, Cell anchor) {
        var now = current();
        var seat = now.seats.get(body);
        if (seat == null && now.kind == DepositKind.TREE && !now.seats.isEmpty()) return false;
        now.seats.put(body, new Seat(anchor, seat != null && seat.started()));
        return true;
    }

    void unseat(String body) { current().seats.remove(body); }

    /** The body is seated here and has broken a block of it. */
    boolean started(String body) {
        book.refresh(this);
        var seat = current().seats.get(body);
        return seat != null && seat.started();
    }

    /** The blocks that can be worked, as the world is now. */
    List<Cell> workable() { return book.workable(current()); }

    /** What its workable blocks are expected to give. */
    double remaining() { return workable().size() * perBlock(); }

    /** Nothing of it is left to work: what stands behind water or lava, or is kept, holds nobody here. */
    boolean finished() { return workable().isEmpty(); }

    /**
     * The workable blocks that are this body's to take: those nearer its anchor than any other seated body's (a tie goes
     * to the lower body id). What a body gave up goes to the next nearest. A claimed block is in its claimant's side
     * only, wherever the anchors have moved since, so that a new split moves nothing a body walks to or breaks.
     *
     * @param rejected the blocks each body found no way to
     * @param claimant who holds a claim on a block, if anyone
     */
    List<Cell> side(String body, Function<String, Set<Cell>> rejected, Function<Cell, Optional<String>> claimant) {
        var now = current();
        if (!now.seats.containsKey(body)) return List.of();
        return workable().stream().filter(cell -> claimant.apply(cell)
            .map(owner -> owner.equals(body) && !rejected.apply(body).contains(cell))
            .orElseGet(() -> now.nearest(cell, rejected).filter(body::equals).isPresent())).toList();
    }

    /** The seated body with the nearest anchor that has not given this block up. */
    private Optional<String> nearest(Cell cell, Function<String, Set<Cell>> rejected) {
        // The seats are in id order and the first of equals is the minimum, so a tie goes to the lower id.
        return seats.entrySet().stream().filter(s -> !rejected.apply(s.getKey()).contains(cell))
            .min(Comparator.comparingLong(s -> s.getValue().anchor().distanceSquared(cell))).map(Map.Entry::getKey);
    }

    /**
     * Where a body that joins comes in: the block that is near to it and far from where the others dig, so that it comes
     * from the other side; of equals the one further from them. With nobody else on the deposit, its nearest block.
     *
     * @param from where the body stands
     * @param rejected the blocks this body found no way to
     * @param claimant who holds a claim on a block, if anyone
     */
    Optional<Cell> entry(String body, Cell from, Set<Cell> rejected, Function<Cell, Optional<String>> claimant) {
        var others = current().seats.entrySet().stream().filter(s -> !s.getKey().equals(body))
            .map(s -> s.getValue().anchor()).toList();
        Function<Cell, Double> apart = cell -> others.stream().mapToDouble(a -> distance(a, cell)).min().orElse(0);
        return workable().stream()
            .filter(c -> !rejected.contains(c) && claimant.apply(c).filter(owner -> !owner.equals(body)).isEmpty())
            .min(Comparator.<Cell>comparingDouble(c -> distance(from, c) - apart.apply(c))
                .thenComparing(c -> apart.apply(c), Comparator.reverseOrder()));
    }

    private static double distance(Cell a, Cell b) { return Math.sqrt(a.distanceSquared(b)); }
}
