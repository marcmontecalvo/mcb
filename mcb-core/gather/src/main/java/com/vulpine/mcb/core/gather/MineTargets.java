package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Which blocks to mine next: the one place that chooses. It names the best few, and the navigator picks among
 * them by what they cost to reach.
 *
 * <p>A body on a deposit takes them from its side of it ({@link Deposit#side}), which keeps it apart from the others
 * on it, so no spacing of any other kind applies there. A body on none chooses among what one scan has shown it,
 * keeping clear of the others, and sits down on the deposit of what it chose. A scan serves until it is used up or
 * the body has left its area; every use reads the live block.
 */
final class MineTargets {
    /**
     * {@code SEATED} is a seat just taken with others about, who may take theirs before this body holds any block of
     * it; {@code SPENT} that nothing is left on its side of the deposit it dug; {@code IN_HAND} that the deposits
     * others sit on still give what the team is short of, so that one begun now would be dug past the count: nothing
     * is held from this body, its share is done until the shortage outgrows them.
     */
    enum Answer { FOUND, SEATED, SPENT, WIDEN, CLAIMED, IN_HAND, NONE }

    /**
     * How many blocks one walk is planned for. The stands of all of them are looked for inside the tick that starts
     * the walk, and a block in the open is what costs (measured 2026-12-01, API.md): 8 logs of a grove take 10.9 ms
     * and 8 blocks of open stone 6.8 ms, where 64 take 36 and 34; 8 buried ores 0.4 ms. With {@link WalkTurn} letting
     * one body of a job search a tick, three planning bodies stay within it (3 x 10 ms plan slice + 11 of 50).
     */
    static final int CANDIDATES = 8;
    private static final int LOCAL_RADIUS = 24;
    /** Blocks of flat ground looked at for a bank to dig instead: 18 or so blocks round the body. */
    private static final int BANK_LIMIT = 4096;
    private final GatherOps ops;
    private final GatherJob job;
    private final Set<String> kinds;
    private final int radius;
    /** It may not go exploring: only what is round its home. */
    private final boolean local;
    private final Map<Cell, String> known = new LinkedHashMap<>();
    private final Set<Cell> rejected;
    /** Logs of a tree somebody else has something of, by the claim that stands in the way. */
    private final Map<Cell, ClaimKey> holders = new HashMap<>();
    /** What each block is worked with (its tree's logs), read from the live world once for each choice. */
    private final Map<Cell, List<Cell>> units = new HashMap<>();
    private Cell centre;
    private long scanned = Long.MIN_VALUE;
    private int limit = 256;
    private boolean truncated;
    private List<Cell> chosen = List.of();
    private List<Cell> claims = List.of();
    /** The raw want of the request these blocks are for: the team's, so its pieces are told to the pool. */
    private final String want;

    /** The one vein these blocks are of, or null: a body that takes ore along keeps to that ({@link GrabOre}). */
    private final Deposit only;

    MineTargets(GatherOps ops, GatherJob job, Collection<String> kinds, String want) { this(ops, job, kinds, want, null); }

    MineTargets(GatherOps ops, GatherJob job, Collection<String> kinds, String want, Deposit only) {
        this.only = only;
        this.ops = ops;
        this.job = job;
        this.want = want;
        this.kinds = Set.copyOf(kinds);
        this.rejected = ops.rejected.at(ops.body.pose().cell(), job.now());
        this.radius = job.request.visionRadius();
        this.local = job.request.exploreCap() == 0;
    }

    /** The blocks of the last choice, best first. */
    List<Cell> chosen() { return chosen; }
    /**
     * The blocks of the last choice a walk holds from the start: all of a tree, which comes down whole, and of blocks
     * on no deposit. Of a vein only the first: the rest of it stays with whoever is nearer, as the sides say, so that
     * a vein of few blocks is not held whole by the first body to walk to it; what the walk reaches is taken as it
     * is broken.
     */
    List<Cell> claims() { return claims; }
    /**
     * Whether there is anything here to take, as far as the body sees: the look is widened until there is or all of it
     * was looked at.
     */
    boolean inView(long tick) {
        while (nearest(tick) == Double.POSITIVE_INFINITY) {
            if (!truncated) return false;
            limit = (int) Math.min(Integer.MAX_VALUE, (long) limit * 4);
            centre = null;
        }
        return true;
    }

    /** A crop is worth breaking only when it is ripe; anything else always is. */
    private boolean ripe(String block, String state) {
        var source = job.pack.sources().get(block);
        return source == null || source.ripe(state);
    }

    /** The kind of block that stands there. */
    String block(Cell cell) { return BlockState.name(job.context.world().state(cell)); }
    boolean anyRejected() { return !rejected.isEmpty(); }

    /**
     * Chooses the blocks to walk to ({@code FOUND}, {@code SEATED}). A body on a deposit takes them from its side;
     * one whose side is empty gets up, and is done with its piece if it broke any of the deposit ({@code SPENT}),
     * else it chooses afresh. A body on none takes the best of what nobody else sits on, and sits down on the deposit
     * of the first; with only others' deposits in view it joins a vein of them. {@code CLAIMED} means others hold
     * every block there is and one of them comes free in time; the logs of a tree another body fells never do, so
     * they count as none.
     */
    Answer next(long tick, int need) {
        Cell here = ops.body.pose().cell();
        look(here, tick);
        units.clear();
        var left = new HashSet<Deposit>();
        var own = seated().orElse(null);
        if (own != null) {
            var side = side(own, tick);
            if (!side.isEmpty()) {
                choose(own, side, here, need);
                piece(own, need);
                return Answer.FOUND;
            }
            boolean dug = own.started(me());
            own.unseat(me());
            if (dug) return Answer.SPENT;
            left.add(own);
        }
        if (only != null) return !only.finished() && left.isEmpty() && sit(only.current(), here, need, tick) ? Answer.FOUND : Answer.SPENT;
        while (true) {
            units.clear();
            var fellers = fellers(tick);
            var valid = known.keySet().stream().filter(c -> valid(c) && !felledBy(fellers, c, tick)).toList();
            // A deposit nobody works is taken wherever it is known: the scan shows what is round the body only.
            var reachable = Stream.concat(valid.stream(), unworked(valid, fellers, tick).stream()).toList();
            var open = Candidates.byYield(reachable, here, need, this::pits).stream().filter(c -> !anothers(c) && free(c, tick)).toList();
            // The nearest blocks of flat ground are a few steps of it: a bank a little further is looked for.
            if (!open.isEmpty() && truncated && limit < BANK_LIMIT && pits(open.getFirst())) {
                limit = BANK_LIMIT;
                scan(here, tick);
                continue;
            }
            if (!open.isEmpty() && !inHand()) return take(open, here, need, tick);
            if (!open.isEmpty()) return join(left, here, need, tick) ? Answer.SEATED : Answer.IN_HAND;
            if (scanned == tick) return nothingFree(valid, left, here, need, tick);
            scan(here, tick);
        }
    }

    /**
     * No block is free to take. The team's want is gone for when the deposits it knows do not give what is still
     * short: the body looks for more. Else it joins a vein others dig, widens what it sees, or waits for a block to
     * come free; a body of a job that may not explore ends with none in view.
     */
    private Answer nothingFree(List<Cell> valid, Set<Deposit> left, Cell here, int need, long tick) {
        boolean pooled = want != null && !local && valid.stream().allMatch(c -> job.deposits.at(c).isPresent());
        boolean uncovered = pooled && job.shortage(want) - Math.ceil(job.deposits.covered(want, rejected)) > 0;
        if (!uncovered && join(left, here, need, tick)) return Answer.SEATED;
        if (truncated) {
            limit = (int) Math.min(Integer.MAX_VALUE, (long) limit * 2);
            centre = null;
            return Answer.WIDEN;
        }
        if (uncovered) {
            job.pool.given(me(), new WorkPool.Piece(want, WorkPool.Kind.FIND, null), need);
            return Answer.NONE;
        }
        // With none in view, it waits only for the deposits others work to give what the team is short of: what the
        // others of this job sit on is in hand; a tree another job fells is held, and its logs come free in time.
        if (valid.isEmpty() && (!pooled || job.shortage(want) == 0 || !worked(tick))) return Answer.NONE;
        return inHand() ? Answer.IN_HAND : Answer.CLAIMED;
    }

    /** Another body has a hand on something this one is after: what cannot be taken from here now may come free. */
    private boolean worked(long tick) {
        return known.keySet().stream().anyMatch(c -> !free(c, tick)) || job.deposits.deposits().stream()
            .anyMatch(d -> !Collections.disjoint(d.blocks(), kinds) && d.seats().keySet().stream().anyMatch(body -> !body.equals(me())));
    }

    /**
     * The deposits the others sit on are still to give what the team is short of, or it is short of nothing: a deposit
     * begun now would be dug past the count. The body joins a vein of theirs, or waits until the shortage outgrows
     * what is in hand (or the job wraps up).
     */
    private boolean inHand() {
        if (want == null) return false;
        return job.deposits.coming(want, me()) >= job.shortage(want);
    }

    /** The blocks of the deposits that nobody sits on, known from before or from far off, that this body may take. */
    private List<Cell> unworked(List<Cell> seen, Set<String> fellers, long tick) {
        if (local) return List.of();
        var have = new HashSet<>(seen);
        return job.deposits.deposits().stream()
            .filter(d -> d.seats().isEmpty() && !Collections.disjoint(d.blocks(), kinds))
            .flatMap(d -> d.workable().stream())
            .filter(c -> !have.contains(c) && !rejected.contains(c) && !felledBy(fellers, c, tick) && takable(c, tick))
            .toList();
    }

    /** Chooses among blocks nobody else sits on: clear of the others where that is no detour. */
    private Answer take(List<Cell> open, Cell here, int need, long tick) {
        var apart = open.stream().filter(c -> !ops.board.busy(patchOf(c), tick)).toList();
        var roomy = roomy(apart, here);
        var ranked = !roomy.isEmpty() ? roomy : !apart.isEmpty() ? apart : open;
        var deposit = job.deposits.at(ranked.getFirst()).orElse(null);
        if (deposit == null) {
            // Of flat ground one block is opened, and the layer goes on from its sides.
            chosen = pits(ranked.getFirst()) ? List.of(ranked.getFirst())
                : best(ranked.stream().filter(c -> job.deposits.at(c).isEmpty() && !pits(c)).toList());
            claims = chosen;
            job.takeSeat(me(), chosen.getFirst());
            if (want != null) job.pool.given(me(), new WorkPool.Piece(want, WorkPool.Kind.BULK, null), need);
            return Answer.FOUND;
        }
        // The first of the ranking is a block it may take, so there is a side to sit down to.
        sit(deposit, here, need, tick);
        return deposit.kind() == DepositKind.VEIN && !job.others(me()).isEmpty() ? Answer.SEATED : Answer.FOUND;
    }

    /**
     * Sits down on a deposit where the body comes into it ({@link Deposit#entry}: near itself and far from whoever
     * digs there) and chooses from the side that gives it; false, and no seat, where that gives it nothing.
     */
    private boolean sit(Deposit deposit, Cell here, int need, long tick) {
        var barred = new HashSet<>(rejected);
        deposit.workable().stream().filter(c -> !takable(c, tick)).forEach(barred::add);
        var entry = deposit.entry(me(), here, barred, claimant(tick));
        if (entry.isEmpty()) return false;
        takeSeat(entry.get());
        var side = side(deposit, tick);
        if (side.isEmpty()) {
            deposit.unseat(me());
            return false;
        }
        choose(deposit, side, here, need);
        piece(deposit, need);
        return true;
    }

    /** A block broken from where the body stands is of a deposit it works, whichever way it came to it. */
    void working(Cell cell, int need) { job.deposits.at(cell).ifPresent(d -> piece(d, need)); }

    /** The deposit's side is this body's piece of the team's want. */
    private void piece(Deposit deposit, int need) {
        if (want != null) job.pool.given(me(), new WorkPool.Piece(want, WorkPool.Kind.DEPOSIT, deposit.id()), need);
    }

    /**
     * Sits down on a vein others dig, one known of anywhere: the one with the most left for each body on it, less the
     * further it is (a detour of {@link Candidates#DETOUR} halves it). A tree is never joined.
     */
    private boolean join(Set<Deposit> left, Cell here, int need, long tick) {
        var near = new HashMap<Deposit, Double>();
        for (var d : job.deposits.deposits()) {
            if (d.kind() != DepositKind.VEIN || Collections.disjoint(d.blocks(), kinds) || d.seats().isEmpty()
                || d.seats().containsKey(me()) || left.contains(d)) continue;
            d.workable().stream().filter(c -> !rejected.contains(c) && takable(c, tick)).mapToDouble(c -> Math.sqrt(c.distanceSquared(here))).min()
                .ifPresent(dist -> near.put(d, dist));
        }
        return near.keySet().stream()
            .sorted(Comparator.<Deposit>comparingDouble(d -> d.remaining() / d.seats().size() / (1 + near.get(d) / Candidates.DETOUR)).reversed()
                .thenComparingInt(d -> d.age))
            .toList().stream().anyMatch(d -> sit(d, here, need, tick));
    }

    /**
     * Chooses from this body's side of its deposit. Until it has dug there its anchor stays where it came in, so that
     * the sides are cut from the ends; and while others are on the deposit too, its blocks are ranked from there, so
     * that it walks round to its own end. Alone, or once it digs, they are ranked from where it stands (the navigator
     * is given the face towards it), and the anchor follows the next target.
     */
    private void choose(Deposit deposit, List<Cell> side, Cell here, int need) {
        var seat = deposit.seats().get(me());
        boolean coming = !seat.started() && deposit.seats().size() > 1 && side.contains(seat.anchor());
        var ranked = Candidates.byYield(side, coming ? seat.anchor() : here, need);
        chosen = deposit.kind() == DepositKind.TREE ? best(ranked) : ranked.stream().limit(CANDIDATES).toList();
        claims = deposit.kind() == DepositKind.TREE ? chosen : chosen.subList(0, 1);
        if (seat.started()) takeSeat(chosen.getFirst());
    }

    /** Sits down at this block, for a vein taken along without getting up from the deposit it works. */
    void takeSeat(Cell cell) {
        if (only == null) job.takeSeat(me(), cell);
        else job.alsoTakeSeat(me(), cell);
    }

    /** The deposit this body is on, if it is one of the blocks it is after. */
    private Optional<Deposit> seated() {
        return job.deposits.deposits().stream().filter(d -> d.seats().containsKey(me()) && !Collections.disjoint(d.blocks(), kinds)
            && (only == null || d == only.current())).findFirst();
    }

    /** The blocks of its side of the deposit that this body may take now. */
    private List<Cell> side(Deposit deposit, long tick) {
        var gaveUp = new HashMap<String, Set<Cell>>();
        gaveUp.put(me(), rejected);
        return deposit.side(me(), body -> gaveUp.computeIfAbsent(body, this::givenUp), claimant(tick)).stream()
            .filter(c -> takable(c, tick)).toList();
    }

    /** What another body found no way to from where it is. */
    private Set<Cell> givenUp(String body) {
        var worker = job.worker(body);
        return worker == null ? Set.of() : worker.ops.rejected.at(worker.body().pose().cell(), job.now());
    }

    private Function<Cell, Optional<String>> claimant(long tick) {
        return cell -> job.context.hub().claims().owner(ClaimKey.cell(cell), tick);
    }

    /**
     * A block of a deposit is one this body may take: a kind it is after, within a local job's reach, not what it
     * stands on over a drop, and nobody else's. How far it can be seen from says nothing: the deposit is known.
     */
    private boolean takable(Cell cell, long tick) {
        String state = job.context.world().state(cell);
        return state != null && kinds.contains(BlockState.name(state)) && ripe(BlockState.name(state), state) && (!local || Candidates.near(cell, job.home()))
            && Candidates.floored(job.context.world(), cell, ops.body.pose().cell()) && free(cell, tick);
    }

    /** How far it is to the nearest block this body may take, as far as it knows. */
    double nearest(long tick) {
        var here = ops.body.pose();
        look(here.cell(), tick);
        List<Cell> may = seated().map(d -> side(d, tick)).orElse(List.of());
        if (may.isEmpty()) {
            var free = known.keySet().stream().filter(c -> valid(c) && free(c, tick)).toList();
            var open = free.stream().filter(c -> !anothers(c)).toList();
            may = open.isEmpty() ? free : open;
        }
        return may.stream().mapToDouble(here::distanceTo).min().orElse(Double.POSITIVE_INFINITY);
    }

    /** The block is of a deposit another body is seated on, and this one is not. */
    private boolean anothers(Cell cell) {
        return job.deposits.at(cell).map(Deposit::seats)
            .filter(seats -> !seats.isEmpty() && !seats.containsKey(me())).isPresent();
    }

    /**
     * Those out of reach of where others work and dig, where that is no detour. A tree is one place to work: it is out
     * of reach only when every log of it is, so a trunk whose top alone clears the elbow is not left to be walked to
     * by its canopy.
     */
    private List<Cell> roomy(List<Cell> apart, Cell here) {
        if (apart.isEmpty()) return apart;
        var others = elbows();
        double far = Math.sqrt(apart.getFirst().distanceSquared(here)) + Candidates.DETOUR;
        return apart.stream().filter(c -> c.distanceSquared(here) <= far * far
            && (others.isEmpty() || unit(c).stream().noneMatch(l -> others.stream().anyMatch(p -> p.distanceSquared(l) < Candidates.ELBOW * Candidates.ELBOW))))
            .toList();
    }

    /** Where the other bodies are, where they are going, and where those on a deposit dig. */
    private List<Cell> elbows() {
        var anchors = job.deposits.deposits().stream().flatMap(d -> d.seats().entrySet().stream())
            .filter(seat -> !seat.getKey().equals(me())).map(seat -> seat.getValue().anchor());
        return Stream.concat(job.others(me()).stream(), anchors).filter(Objects::nonNull).distinct().toList();
    }

    /**
     * The blocks that are worked as one with this block: the standing logs of its tree, lowest first, else the block
     * alone. A walk to a tree is for all of them, so the navigator prices the ground stands as well as the canopy's.
     */
    private List<Cell> unit(Cell cell) {
        var known = units.get(cell);
        if (known != null) return known;
        var tree = FellTree.of(job, cell);
        if (tree.isEmpty()) {
            units.put(cell, List.of(cell));
            return units.get(cell);
        }
        var logs = tree.get().logsBottomUp(job.context.world()).stream().filter(l -> !rejected.contains(l)).toList();
        logs.forEach(l -> units.put(l, logs));
        return units.computeIfAbsent(cell, c -> List.of(c));
    }

    /**
     * The first blocks of the ranking, a tree whole: it takes in every log of the tree it reaches, and the cap of
     * {@link #CANDIDATES} is for how many blocks are begun, not for how many of one tree there are.
     */
    private List<Cell> best(List<Cell> cells) {
        var out = new LinkedHashSet<Cell>();
        for (Cell cell : cells) {
            if (out.size() >= CANDIDATES) break;
            out.addAll(unit(cell));
        }
        return List.copyOf(out);
    }

    /** Nobody else is working the block itself, or the tree it belongs to. */
    private boolean free(Cell cell, long tick) {
        var holder = holders.get(cell);
        return !ops.board.busy(ClaimKey.cell(cell), tick) && (holder == null || !ops.board.busy(holder, tick));
    }

    /** The other bodies that hold a tree: each fells it, and holds its logs with it. */
    private Set<String> fellers(long tick) {
        var fellers = new HashSet<>(job.context.hub().claims().ofKind(ClaimKey.TREE, tick).values());
        fellers.remove(me());
        return fellers;
    }

    /**
     * The log comes down with a tree another body fells: who holds it holds a tree as well (a feller takes the tree
     * and each of its logs together), and a tree comes down whole. A block held on its own, being broken, comes free.
     * Read from the live claims: once the feller lets go, what it left standing is there to take.
     */
    private boolean felledBy(Set<String> fellers, Cell cell, long tick) {
        if (fellers.isEmpty()) return false;
        return claimant(tick).apply(cell).filter(fellers::contains).isPresent();
    }

    /** Not while that claim is another's. */
    void leaveTo(Cell cell, ClaimKey holder) { holders.put(cell, holder); }

    /**
     * The blocks within {@code distance} this body may take: of its side if it is on a deposit, else of no one's,
     * none while the others' deposits are to give what is short.
     */
    List<Cell> around(Cell here, int distance, long tick) {
        look(here, tick);
        var own = seated().orElse(null);
        long far = (long) distance * distance;
        if (own != null) return side(own, tick).stream().filter(c -> c.distanceSquared(here) <= far).toList();
        if (inHand() || only != null) return List.of();
        return known.keySet().stream()
            .filter(c -> c.distanceSquared(here) <= far && !anothers(c) && valid(c) && free(c, tick) && (!pits(c) || chosen.contains(c))).toList();
    }

    /** The block is ground a body walks on, and taking it would leave a hole in it. */
    private boolean pits(Cell cell) {
        var world = job.context.world();
        String state = world.state(cell);
        return state != null && GatherSources.ground(job.pack, BlockState.name(state)) && Candidates.pits(world, this::solid, cell);
    }

    private boolean solid(String state) {
        return !BlockState.isAir(state) && job.pack.blocks().of(BlockState.name(state)).fullCube();
    }

    /** The live block is still one this body, on no deposit, may take from where it stands. */
    private boolean valid(Cell cell) {
        String kind = known.get(cell);
        if (kind == null || rejected.contains(cell) || job.kept(cell)) return false;
        Cell here = ops.body.pose().cell();
        var source = job.pack.sources().get(kind);
        boolean underground = source != null && "underground".equals(source.where());
        if (local && !Candidates.near(cell, job.home())) return false;
        if (underground ? !local && !Candidates.seenNear(cell, here, here.y(), radius) : cell.y() < here.y() - 12) return false;
        String current = job.context.world().state(cell);
        return current != null && BlockState.name(current).equals(kind) && ripe(kind, current)
            && Candidates.sealed(job.context.world(), cell, !underground)
            && Candidates.floored(job.context.world(), cell, here);
    }

    /** Not again in this task: the body could not break it from where it can be reached. */
    void reject(Cell cell) {
        rejected.add(cell);
        ops.rejected.add(cell, ops.body.pose().cell(), job.now());
    }

    /** Not again in this task: there is no way to any of the blocks last chosen. */
    void rejectChosen() { chosen.forEach(this::reject); }

    static ClaimKey patchOf(Cell cell) { return ClaimKey.zone("patch:" + Candidates.patch(cell).text()); }

    private String me() { return ops.body.id(); }

    private boolean left(Cell here) {
        return !local && (Math.hypot(here.x() - centre.x(), here.z() - centre.z()) > radius / 2.0
            || Math.abs(here.y() - centre.y()) > 16);
    }

    private void look(Cell here, long tick) {
        if (centre == null || left(here)) scan(here, tick);
    }

    private void scan(Cell here, long tick) {
        scanned = tick;
        centre = local ? job.home() : here;
        known.clear();
        var found = job.context.scan().find(new WorldScan.Query(kinds, centre, local ? LOCAL_RADIUS : radius,
            local ? 6 : 48, local ? 12 : 48, limit));
        truncated = found.size() >= limit;
        if (job.request.seenOnly()) found = found.stream().filter(f -> Candidates.shows(job.context.world(), this::solid, f.cell())).toList();
        found.forEach(f -> known.put(f.cell(), f.block()));
        found.forEach(f -> job.found(f.cell(), f.block()));
        job.saw(found);
    }
}
