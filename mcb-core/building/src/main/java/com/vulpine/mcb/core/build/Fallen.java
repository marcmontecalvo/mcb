package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * What the crew's work let fall that it wants back. The scaffolding of its towers: a tower whose foot is taken out comes
 * down as items, and so does a block broken out of reach. And a block of the build's own materials broken out of a
 * watched cell (one placed wrong, or in the way): run 20261207T064200753928Z left two such detector rails lying and failed
 * the job for want of redstone to craft them again. A player goes and picks it up before it despawns, and does not call
 * the job done while it lies about; so does the crew. Each item is followed from the cell it gave out of to wherever it
 * comes to rest, and one body goes for each.
 */
final class Fallen {
    static final String ITEM = ItemIds.SCAFFOLDING;
    /** A drop two walks to it did not bring in cannot be had. */
    static final int FAILED_WALKS = 2;
    /** How far off a drop is taken in passing between two cells, across the ground. */
    static final double STEPS = 4;
    /**
     * A drop that despawns within this many ticks is gone for now, whatever else there is to do: a minute, time to
     * walk across any site.
     */
    static final int DESPAWN_MARGIN = 1200;

    /** How far from the cell it was thrown toward a stack thrown away may lie: it lands about there, and rolls a little. */
    static final double THROWN_REACH = 3;

    /**
     * Grass spreads over dirt and dies in the dark: nobody broke anything. Ten bots of the live dome went for the piece of each block of dirt that
     * had turned green in the hole they dug, 1,800 in a quarter of an hour (December 31).
     */
    private static final Set<String> GROWS = Set.of("minecraft:dirt", "minecraft:grass_block", "minecraft:podzol", "minecraft:mycelium",
        "minecraft:farmland", "minecraft:dirt_path", "minecraft:crimson_nylium", "minecraft:warped_nylium", "minecraft:netherrack");

    /** Stacks of these items thrown away toward {@code at} are of nobody until {@code until}. */
    private record Thrown(Cell at, Set<String> items, long until) {}

    private final DropView drops;
    private final DropWatch watch;
    private final List<Thrown> thrown = new ArrayList<>();
    private final boolean scaffolding;
    /** The items of a gone block the build uses, by its state; empty for one it does not. */
    private final Function<String, Collection<String>> wanted;
    /** Who goes for which drop, by uuid. */
    private final Map<String, String> going = new HashMap<>();
    private final Map<String, Integer> failed = new HashMap<>();
    /** What no walk gets to, a block on a ledge: left until somebody puts up a way ({@link #beyond}). */
    private final Set<String> beyond = new HashSet<>();
    /** What a way was put up for already. */
    private final Set<String> served = new HashSet<>();
    private long looked = Long.MIN_VALUE;
    private boolean dirty;

    Fallen(DropView drops, Supplier<ReachWorld> world, Function<String, Collection<String>> wanted) {
        this(drops, world, true, wanted);
    }

    Fallen(DropView drops, Supplier<ReachWorld> world, boolean scaffolding,
           Function<String, Collection<String>> wanted) {
        this.scaffolding = scaffolding;
        this.drops = drops;
        this.watch = new DropWatch(drops, scaffolding ? List.of(ITEM) : List.of(), world, null);
        this.wanted = wanted;
    }

    /**
     * A block changed: scaffolding gone gives its item (when {@code scaffolding} is true), and so does a watched block
     * that was broken (not merely turned, opened, or unloaded), wherever the item ends up.
     */
    void changed(Cell cell, String was, String now, long tick) {
        if (scaffolding && States.isScaffolding(was)) {
            if (!States.isScaffolding(now)) {
                watch.at(cell, tick);
                dirty = true;
            }
            return;
        }
        if (was == null || now == null || States.parse(was).name().equals(States.parse(now).name())) return;
        if (!scaffolding && !SiteRules.placeableInto(States.parse(now).name())) return;
        if (GROWS.contains(States.parse(was).name()) && GROWS.contains(States.parse(now).name())) return;
        Collection<String> items = wanted.apply(was);
        if (!items.isEmpty()) {
            watch.at(cell, tick, items);
            dirty = true;
        }
    }

    /**
     * A stack a hand-off threw and nobody took lies about {@code origin}: its items are watched from here on, to be
     * picked up like any other drop the build needs.
     */
    void lying(Cell origin, Collection<String> items, long tick) {
        watch.at(origin, tick, items.stream().map(ItemKey::id).toList());
        dirty = true;
    }

    /**
     * A body threw stacks of these items away toward {@code at} (junk it made room with, not a hand-off: nobody is owed
     * them): what lies of them about there, from now until they have appeared, is left where it is and never gone for as
     * a drop of the build's own, which a stone broken nearby might otherwise make it.
     */
    void discard(Cell at, Collection<String> items, long tick) {
        thrown.add(new Thrown(at, items.stream().map(ItemKey::id).collect(Collectors.toUnmodifiableSet()), tick + DropWatch.APPEAR_TICKS));
        dirty = true;
    }

    /** Follows what lies, once a tick (or again when a change marked it dirty): a drop that is gone was picked up, by whoever. */
    void look(long tick) {
        if (tick == looked && !dirty) return;
        looked = tick;
        dirty = false;
        thrown.removeIf(t -> t.until() < tick);
        for (Thrown t : thrown) {
            drops.near(t.at().x() + 0.5, t.at().y() + 0.5, t.at().z() + 0.5, THROWN_REACH).stream()
                .filter(d -> t.items().contains(d.item())).forEach(d -> watch.leave(d.uuid()));
        }
        watch.look(tick);
        going.keySet().removeIf(uuid -> !watch.has(uuid));
    }

    /** Some lies about to be had (still settling or standable to pick up), or may yet appear where a block just gave. */
    boolean open(long tick) {
        if (watch.expecting()) return true;
        for (Drop d : watch.lying()) {
            if (!beyond.contains(d.uuid()) && (!watch.settled(d, tick) || watch.standable(d))) return true;
        }
        return false;
    }

    /** Blocks across the ground from which a body sees that scaffolding comes down. */
    private static final int ROUND = 24;

    /**
     * Scaffolding lies about round {@code feet}, or is still coming down: a body in want of some waits for that. On a site of ten bodies
     * something lies somewhere at any time, and while {@link #open} was asked no tower came down for another one (live, December 30).
     */
    boolean scaffoldsRound(Cell feet, long tick) {
        Predicate<Cell> round = c -> !Trips.far(feet, c) && Scout.flat(feet, c) <= ROUND;
        if (watch.expecting(round)) return true;
        return watch.lying().stream().anyMatch(d -> ITEM.equals(d.item()) && !beyond.contains(d.uuid()) && round.test(d.cell())
            && (!watch.settled(d, tick) || watch.standable(d) && stands(d).stream().anyMatch(c -> ways.test(feet, c))));
    }

    /** Count of lying items by item id that are either still falling or standable to pick up. */
    Map<String, Integer> lyingCounts(long tick) {
        Map<String, Integer> counts = new HashMap<>();
        for (Drop d : watch.lying()) {
            if (!beyond.contains(d.uuid()) && (!watch.settled(d, tick) || watch.standable(d))) {
                counts.merge(d.item(), d.count(), Integer::sum);
            }
        }
        return counts;
    }

    /** Any watched drop is still falling / settling before it can be picked up. */
    boolean waiting(long tick) {
        return waitingFor(tick, item -> true);
    }

    /** Any watched drop matching {@code canCarry} is still falling / settling before it can be picked up. */
    boolean waitingFor(long tick, Predicate<String> canCarry) {
        return watch.lying().stream().anyMatch(d -> !watch.settled(d, tick) && canCarry.test(d.item()));
    }

    /**
     * The nearest drop for {@code worker} to go for from {@code from}, now claimed by it: one at rest with a place to
     * pick it up from that nobody else goes for. Null when there is none (yet). This is for a body with nothing else to
     * do: one at work goes only for what {@link #claimBetweenCells} or {@link #claimDue} gives it.
     */
    Drop claim(String worker, Pose from, long tick) {
        return claim(worker, from, tick, item -> true);
    }

    /** As {@link #claim(String, Pose, long)}, restricted to items accepted by {@code canCarry}. */
    Drop claim(String worker, Pose from, long tick, Predicate<String> canCarry) {
        return claimWhere(worker, from, tick, d -> canCarry.test(d.item()));
    }

    /**
     * As {@link #claim(String, Pose, long)} for a body between two cells: only what lies {@link #STEPS} off on its own
     * level, which it takes in passing as a player does, or what is {@link #due} (run 20261218T061250090623Z: a walk
     * across the site for every drop, between any two cells, cost the three bodies about 147 s of their details phase).
     */
    Drop claimBetweenCells(String worker, Pose from, long tick) {
        return claimBetweenCells(worker, from, tick, item -> true);
    }

    /** As {@link #claimBetweenCells(String, Pose, long)}, restricted to items accepted by {@code canCarry}. */
    Drop claimBetweenCells(String worker, Pose from, long tick, Predicate<String> canCarry) {
        return claimWhere(worker, from, tick, d -> canCarry.test(d.item()) && (onTheWay(d, from) || due(d, tick)));
    }

    /** As {@link #claim(String, Pose, long)}, only what is {@link #due}: worth leaving even work in reach for. */
    Drop claimDue(String worker, Pose from, long tick) {
        return claimDue(worker, from, tick, item -> true);
    }

    /** As {@link #claimDue(String, Pose, long)}, restricted to items accepted by {@code canCarry}. */
    Drop claimDue(String worker, Pose from, long tick, Predicate<String> canCarry) {
        return claimWhere(worker, from, tick, d -> canCarry.test(d.item()) && due(d, tick));
    }

    /** The nearest drop round {@code at}, on whatever floor that is, as {@link #claim(String, Pose, long)}. */
    Drop claimRound(String worker, Pose from, Cell at, long tick, Predicate<Drop> worth) {
        return claimAny(worker, from, tick, d -> Scout.flat(at, d.cell()) <= SPILL && Math.abs(at.y() - d.cell().y()) <= SPILL && worth.test(d));
    }

    /** How far off the things of a body that died come to rest. */
    private static final int SPILL = 8;

    /** It despawns within {@link #DESPAWN_MARGIN}: time enough to walk across the site, not to finish the work first. */
    boolean due(Drop drop, long tick) {
        return watch.ticksLeft(drop, tick) <= DESPAWN_MARGIN;
    }

    /** A few steps off on the body's own level (a step up or down at most). */
    static boolean onTheWay(Drop drop, Pose from) {
        Cell c = drop.cell();
        return Math.hypot(from.x() - (c.x() + 0.5), from.z() - (c.z() + 0.5)) <= STEPS
            && Math.abs(c.y() - Math.floor(from.y())) <= 1;
    }

    /**
     * While {@code floors} what fell to another floor stays there: bodies climbed 40 blocks down for a scaffold, and one fell to its
     * death on the way (live tower, December 30). While {@code scaffolds} that goes for the scaffolding alone: with the last blocks in, all of it
     * comes down, and nobody needs it any more.
     */
    void onItsFloor(BooleanSupplier floors, BooleanSupplier scaffolds) {
        this.floors = floors;
        this.scaffolds = scaffolds;
    }

    private BooleanSupplier floors = () -> false, scaffolds = () -> false;

    /**
     * Nobody stands in these {@code holes} for an item, such as where a block of a floor is out for the ceiling under it: one stepped down to a slab in
     * there as the block below came out too, and fell 120 blocks (live tower, December 31).
     */
    void notInto(Predicate<Cell> holes) {
        this.holes = holes;
    }

    private Predicate<Cell> holes = c -> false;

    /** Whether a walk may lead from where a body is to where it would stand for an item, as far as the crew knows: nobody sets out for the others. */
    void reached(BiPredicate<Cell, Cell> ways) {
        this.ways = ways;
    }

    private BiPredicate<Cell, Cell> ways = (from, to) -> true;

    /** Somebody is on the way to an item and may stand in {@code cell} for it. */
    boolean goneFor(Cell cell) {
        return !going.isEmpty() && watch.lying().stream().anyMatch(d -> going.containsKey(d.uuid()) && Math.abs(d.cell().y() - cell.y()) <= 1
            && Math.abs(d.cell().x() - cell.x()) <= 1 && Math.abs(d.cell().z() - cell.z()) <= 1);
    }

    private Drop claimWhere(String worker, Pose from, long tick, Predicate<Drop> worth) {
        return claimAny(worker, from, tick, d -> (!(floors.getAsBoolean() || ITEM.equals(d.item()) && scaffolds.getAsBoolean()) || !Trips.far(from.cell(), d.cell()))
            && worth.test(d));
    }

    private Drop claimAny(String worker, Pose from, long tick, Predicate<Drop> worth) {
        Drop drop = watch.lying().stream()
            .filter(d -> !going.containsKey(d.uuid()) || going.get(d.uuid()).equals(worker))
            .filter(d -> !beyond.contains(d.uuid()) && worth.test(d) && watch.settled(d, tick) && watch.standable(d) && stands(d).stream().anyMatch(c -> ways.test(from.cell(), c)))
            .min(Comparator.comparingDouble((Drop d) -> from.distanceTo(d.cell())).thenComparing(Drop::uuid))
            .orElse(null);
        if (drop != null) going.put(drop.uuid(), worker);
        return drop;
    }

    /** Where a body may stand to pick it up. */
    Set<Cell> stands(Drop drop) {
        Set<Cell> out = new HashSet<>(watch.stands(drop));
        out.removeIf(holes);
        return out;
    }

    /** It still lies about to be had. */
    boolean lies(Drop drop) {
        return watch.has(drop.uuid());
    }

    /**
     * {@code worker}'s go for the drop is over. A walk that was cut short by another body or the clock says nothing of
     * it; one that ended with it still lying there is a failed one, and after {@link #FAILED_WALKS} it is left.
     */
    void ended(String worker, Drop drop, boolean failedWalk) {
        going.remove(drop.uuid(), worker);
        if (!failedWalk || !watch.has(drop.uuid())) return;
        if (failed.merge(drop.uuid(), 1, Integer::sum) < FAILED_WALKS) return;
        if (served.contains(drop.uuid())) watch.leave(drop.uuid());
        else beyond.add(drop.uuid());
    }

    /** What lies where nobody gets to it on foot, and no way was put up for yet. */
    List<Drop> beyond(long tick) {
        return watch.lying().stream().filter(d -> !served.contains(d.uuid()) && watch.settled(d, tick) && (beyond.contains(d.uuid()) || !watch.standable(d))).toList();
    }

    /** The cells a body picks it up from, once there is something to stand on in one. */
    Set<Cell> within(Drop drop) {
        return watch.within(drop);
    }

    /** Something in this cell still lies about. */
    boolean liesIn(Cell cell) {
        return watch.lying().stream().anyMatch(d -> d.cell().equals(cell));
    }

    /** A way up to what lies in this cell stands: it is gone for again, and left if that fails too. */
    void served(Cell cell) {
        for (Drop d : watch.lying()) {
            if (!d.cell().equals(cell)) continue;
            served.add(d.uuid());
            beyond.remove(d.uuid());
            failed.put(d.uuid(), FAILED_WALKS - 1);
        }
    }

    /** {@code worker} goes for nothing any more (it left or stopped). */
    void release(String worker) {
        going.values().removeIf(worker::equals);
    }
}
