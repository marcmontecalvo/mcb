package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.order.FillCell;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.Pool;
import com.vulpine.mcb.core.build.rules.Gate;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.scaffold.Props;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.DropTable;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Loot;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The block taken out for a cell that what is already built shuts in on every side: no stand and no scaffolding
 * reaches it, whatever else is built. One of its six neighbours comes out, the cell goes in through the gap (after the wrong
 * block that somebody put there has come out of it), and the neighbour goes back in by the ordinary rules. One at a time, and only when there is nothing else to do (on a wide site: in that part of it): until then
 * a cell may still come within reach by itself. The block comes out only if its item is there to put it back with, if
 * nothing hangs on it, and if the cell can be placed (and both cells reached) once it is out.
 */
final class Openings {
    /**
     * The cell it is for and the block that is out, or coming out; {@code lid}: the block on or behind that one, which comes out before it and goes
     * back after it, or null; {@code past}: the missing cell between the block and the target, which goes in after it, or null; {@code filling}: the
     * cell is a container to put items into.
     */
    private record Opening(Cell target, Cell block, Cell lid, Cell past, boolean filling) {
        List<Cell> blocks() {
            return lid == null ? List.of(block) : List.of(lid, block);
        }
    }

    /**
     * What could come out for a cell: the block, and the one on it or behind it as seen from the cell ({@code lid}), or null. The block is beside the
     * cell, or beside the missing one next to it ({@code past}).
     */
    record Cut(Cell block, Cell lid, Cell past) {
        Cut(Cell block, Cell lid) {
            this(block, lid, null);
        }

        Map<Cell, String> out() {
            return lid == null ? Map.of(block, BlockState.AIR) : Map.of(block, BlockState.AIR, lid, BlockState.AIR);
        }
    }

    /** A way to open a cell: the block, the scaffolding that takes and how far or how much that is. */
    private record Way(Cut cut, List<Cell> scaffolding, double cost) {}

    /** Any walk is shorter than putting up scaffolding. */
    private static final double SCAFFOLDING = 1000;
    /** Ways round a corner that one look puts scaffolding up for: each takes a search. */
    private static final int CORNERS = 8;
    /** A block this close to a target decides what reaches it. */
    private static final int NEAR = 4;
    /** On a wide site what goes on further than this many blocks off is another part's. */
    private static final int PART = 12;
    /** So many missing blocks of a ceiling lie between its lowest and the floor over it. */
    private static final int THICK = 2;
    /** What lies on a floor comes up this far round a hole in it, for a body to stand there. */
    private static final int ROOM = 2;
    static final int[][] FACES = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, -1, 0}};

    /** The floor over a ceiling before the ceiling's own blocks beside it, which have only just gone in. */
    private static final int[][] FROM_ABOVE = {{0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, -1, 0}};

    private final Crew crew;
    /**
     * On a wide site: who opened a pane on its way ({@link #onFoot}), and the block that is to go back in. That body sees it through before it goes
     * on: left to whoever came by, an opening stayed for minutes and kept all the others round it shut.
     */
    private final Map<String, Opening> doing = new HashMap<>();
    /** Who has just seen one through, and looks for the next right there before anything else. */
    private final Set<String> next = new HashSet<>();
    /** Until when a target is passed over: nobody walks to it and to a block of it, and the nearest such ones would be all a body ever looks at. */
    private final Map<Cell, Long> notOnFoot = new HashMap<>();
    private static final long LOOK_AGAIN = 400;
    /** Until when nobody else sets out for a target from far off: the walk down and up a tower takes a minute or two. */
    private final Map<Cell, Long> going = new HashMap<>();
    private static final long ON_THE_WAY = 2400;
    /** One at a time, but on a wide site one in each part of it. */
    private final List<Opening> all = new ArrayList<>();
    /** The blocks that came out, or could not, and did not help: not again until something near the target changes. */
    private final Map<Cell, Set<Cell>> tried = new HashMap<>();
    /** Who found no block to take out for a target, as things are. */
    private final Map<Cell, Set<String>> asked = new HashMap<>();
    /** The targets scaffolding would reach if there were enough of it: what they lack is scaffolding. */
    private final Set<Cell> inReach = new HashSet<>();
    private List<Object> askedAt = List.of();
    /**
     * What comes up from a floor for the ceiling under it, by the ceiling's cell: where slabs lie on it there is no stand and no way to the block of
     * the floor. It stays up until the ceiling round there is in, and goes back by the ordinary rules.
     */
    private final Map<Cell, List<Cell>> lifted = new HashMap<>();
    private Set<Cell> up = Set.of();
    /** What nobody could get in although the floor was bare: not lifted for again. */
    private final Set<Cell> liftedInVain = new HashSet<>();
    private long version;

    Openings(Crew crew) {
        this.crew = crew;
    }

    /** Bumps whenever a block is to come out or to go back, so a plan made under it knows it is stale. */
    long version() {
        return version;
    }

    /** The block that is out (or coming out): nobody places it, and it holds up no layer. */
    Set<Cell> held() {
        Set<Cell> out = new HashSet<>();
        for (Opening o : all) {
            out.addAll(o.blocks());
            if (o.past() != null) out.add(o.past()); // set first, it would shut the target in again
        }
        out.addAll(up);
        return out;
    }

    /** The blocks that are out for a cell behind them. */
    Set<Cell> out() {
        Set<Cell> out = new HashSet<>();
        for (Opening o : all) out.addAll(o.blocks());
        return out;
    }

    /** A block is out, or coming out. */
    boolean live() {
        return live(c -> true);
    }

    /** As {@link #live()}, for one of these targets. */
    boolean live(Predicate<Cell> targets) {
        return all.stream().anyMatch(o -> targets.test(o.target())) || lifted.keySet().stream().anyMatch(targets);
    }

    /** This block comes out although it is what the template wants. */
    boolean opens(Cell c) {
        return up.contains(c) || all.stream().anyMatch(o -> o.blocks().contains(c));
    }

    /** Nothing goes on near the cell that this would disturb, and nothing else is left to do there. */
    boolean quiet(BuildTask t, long tick) {
        return room(t.cell()) && quietAt(t, tick);
    }

    /** On a wide site there is always something else near by: what counts is that nothing changes at the cell itself, such as a neighbour still to come. */
    private boolean quietAt(BuildTask t, long tick) {
        return quiet(crew.work(tick).pool(), crew.board, t.structure(),
            c -> !crew.wide() || c.distanceSquared(t.cell()) <= 1 && !c.equals(t.cell()) && !crew.deferrals.wasStanceless(c));
    }

    /** The task to take it out; none once it is out. */
    List<BuildTask> tasks(long tick) {
        List<BuildTask> out = new ArrayList<>();
        for (Opening o : all) if (comesOut(first(o), tick) && o.blocks().stream().noneMatch(c -> stoodOn(c, tick))) out.add(breaking(first(o)));
        for (Cell c : up) if (comesOut(c, tick)) out.add(breaking(c)); // under the feet too: the floor is right under it
        return out;
    }

    /**
     * The scaffolds that a block is out for: they come out now, whatever else the clean-up leaves standing meanwhile. Of three in one gap two
     * were held back as soon as the floor was open, and it was closed over them.
     */
    List<BuildTask> freed(long tick) {
        List<BuildTask> out = new ArrayList<>();
        for (Opening o : all) {
            Cell t = o.target();
            if (!o.filling() && !standing(first(o)) && crew.board.scaffolds().containsKey(t) && crew.board.verdict(t) == Verdict.BREAK && !crew.deferrals.deferred(t, tick)) out.add(breaking(t));
        }
        return out;
    }

    /** The one to come out now: the lid while it is there. */
    private Cell first(Opening o) {
        return o.lid() != null && standing(o.lid()) ? o.lid() : o.block();
    }

    private boolean comesOut(Cell c, long tick) {
        return standing(c) && !crew.deferrals.deferred(c, tick);
    }

    /**
     * Somebody has the block under the feet, or is on the way to stand on it: one fell 110 blocks through a floor that a teammate opened under it,
     * another walked onto one that was about to come out (simulator, December 31).
     */
    private boolean stoodOn(Cell block, long tick) {
        Cell on = block.offset(0, 1, 0);
        return crew.taken("", tick).contains(on) || crew.fallen.goneFor(on);
    }

    /** Where the floor is out, or coming out: no place to stand in, and none on it. */
    boolean hole(Cell c) {
        Cell under = c.offset(0, -1, 0);
        return all.stream().anyMatch(o -> o.target().equals(c) || o.target().equals(under) || o.blocks().contains(c) || o.blocks().contains(under));
    }

    static BuildTask breaking(Cell c) {
        return new BuildTask(BuildTask.Kind.BREAK, c, null, null, Map.of(), null, false, 0, false, false, false, false);
    }

    private boolean standing(Cell block) {
        return crew.board.verdict(block) == Verdict.OK;
    }

    /** Ends the opening when its cell is in, or when it turned out to be no way to it: the block then goes back. */
    void review(long tick) {
        for (Opening o : List.copyOf(all)) {
            if (o.filling() ? crew.board.done(o.target()) : standing(o.target())) {
                tried.remove(o.target());
                close(o);
            } else if (standing(first(o)) ? crew.deferrals.stanceless(first(o), tick) : lost(o, tick) || waits(o.target(), tick)) {
                abandon(o);
            }
        }
        if (lifted.keySet().removeIf(this::standing)) relay();
    }

    /** Since it was opened something else has to go in first. */
    private boolean waits(Cell target, long tick) {
        PlaceCell p = crew.wide() ? crew.whole(tick).place(target) : null;
        return p != null && p.glazingHeld();
    }

    private void relay() {
        Set<Cell> now = new HashSet<>();
        lifted.values().forEach(now::addAll);
        if (now.equals(up)) return;
        up = now;
        version++;
    }

    /** The ceiling's cells round {@code t}, all that nobody reaches: what lies on the floor over them comes up. */
    private void lift(BuildTask t, long tick) {
        if (lids(t.cell()).isEmpty()) return;
        for (BuildTask o : crew.stanceless(tick)) {
            Cell c = o.cell();
            if (o.kind() != BuildTask.Kind.PLACE || !near(c, t.cell()) || lifted.containsKey(c) || liftedInVain.contains(c)) continue;
            List<Cell> lids = lids(c);
            if (!lids.isEmpty()) lifted.put(c, lids);
        }
        relay();
    }

    /** What lies on the floor over a ceiling's cell, there and round it; none where the floor is bare or something else is over the cell. */
    private List<Cell> lids(Cell c) {
        Cell floor = over(c), on = floor.offset(0, 1, 0);
        if (removable(on) && !lid(on)) { // the ceiling's own upper layer stands
            floor = on;
            on = floor.offset(0, 1, 0);
        }
        if (!removable(floor) || !lid(on)) return List.of();
        List<Cell> out = new ArrayList<>();
        for (int x = -ROOM; x <= ROOM; x++) for (int z = -ROOM; z <= ROOM; z++) if (lid(on.offset(x, 0, z))) out.add(on.offset(x, 0, z));
        return out;
    }

    /** A block of the drawing on which there is no stand, such as a slab, and that can come up. */
    private boolean lid(Cell c) {
        return up.contains(c) || removable(c) && !crew.reach().world().standable(c) && !crew.reach().world().standable(c.offset(0, 1, 0))
            && crew.reach().with(Map.of(c, BlockState.AIR)).world().standable(c);
    }

    /** The block over the cell; of a ceiling two blocks thick with both missing, the floor over both. */
    private Cell over(Cell c) {
        Cell n = c.offset(0, 1, 0);
        for (int k = 0; k < THICK && crew.board.template().cells().containsKey(n) && BlockState.isAir(crew.board.world().state(n)); k++) n = n.offset(0, 1, 0);
        return n;
    }

    /** The block is out and the cell is no nearer: nothing reaches it, or its item is gone. */
    private boolean lost(Opening o, long tick) {
        Cell t = o.target();
        // on a wide site it is enough that one looked: with ten all over it nobody came back to an open wall, and ten of them kept all others shut
        if (crew.deferrals.stanceless(t, tick) && (crew.wide() ? crew.members().keySet().stream().anyMatch(m -> !crew.scaffolding.pending(t, Set.of(m)))
            : !crew.scaffolding.pending(t, crew.members().keySet()))) return true;
        PlaceCell p = crew.whole(tick).place(t);
        if (p != null) return p.shortOfStock();
        FillCell f = crew.whole(tick).fill(t);
        return f != null && f.status() == FillCell.Status.SHORT;
    }

    /** Lets the blocks go back (or stay) without their cells; false when none is out. */
    boolean abandon() {
        if (all.isEmpty() && lifted.isEmpty()) return false;
        for (Opening o : all) tried.computeIfAbsent(o.target(), k -> new HashSet<>()).add(o.block());
        all.clear();
        version++;
        liftedInVain.addAll(lifted.keySet());
        lifted.clear();
        relay();
        return true;
    }

    private void abandon(Opening o) {
        tried.computeIfAbsent(o.target(), k -> new HashSet<>()).add(o.block());
        close(o);
    }

    private void close(Opening o) {
        all.remove(o);
        boolean past = o.past() != null && standing(o.target()) && !standing(o.past()) && !standing(o.block());
        if (past || o.lid() != null && !standing(o.lid()) && !standing(o.block())) { // back first, the lid would shut out the block under it
            Opening back = past ? new Opening(o.past(), o.block(), o.lid(), null, false) : new Opening(o.block(), o.lid(), null, null, false);
            all.add(back);
            doing.replaceAll((who, was) -> was.equals(o) ? back : was);
        }
        version++;
    }

    /** A block changed: what did not help near it may now. The blocks taken out and put back are no such change. */
    void changed(Cell c, String was, String is) {
        if (tried.isEmpty() || States.isScaffolding(was) || States.isScaffolding(is) || opens(c)) return;
        for (Set<Cell> blocks : tried.values()) if (blocks.contains(c)) return;
        tried.keySet().removeIf(t ->
            Math.abs(t.x() - c.x()) <= NEAR && Math.abs(t.y() - c.y()) <= NEAR && Math.abs(t.z() - c.z()) <= NEAR);
    }

    /** {@code key}: what the answers rest on; when it is not what they rested on, they are forgotten. */
    void askedAt(List<Object> key) {
        if (key.equals(askedAt)) return;
        askedAt = key;
        asked.clear();
        inReach.clear();
    }

    /** Scaffolding would reach this target if there were more of it. */
    void inReach(Cell target) {
        inReach.add(target);
    }

    /** No block is out, and no scaffolding goes up, where this would be in the way. */
    private boolean room(Cell target) {
        if (!crew.wide()) return all.isEmpty() && !crew.scaffolding.any();
        return all.size() < crew.members().size() && all.stream().noneMatch(o -> near(o.target(), target))
            && !crew.scaffolding.any(c -> near(c, target));
    }

    /** As {@link #room}, for what is opened and closed again within seconds on foot: beside each other they are in each other's way, a few steps on they are not. */
    private boolean apart(Cell target) {
        return all.size() < crew.members().size() && all.stream().noneMatch(o -> within(o.target(), target, NEAR))
            && !crew.scaffolding.any(c -> within(c, target, NEAR));
    }

    private static boolean within(Cell a, Cell b, int far) {
        return Math.abs(a.x() - b.x()) <= far && Math.abs(a.y() - b.y()) <= far && Math.abs(a.z() - b.z()) <= far;
    }

    private static boolean near(Cell a, Cell b) {
        return within(a, b, PART);
    }

    /** No work is left in the pool (no structure work, for a cell of the structure) but taking scaffolding down. */
    static boolean quiet(Pool pool, BuildBoard board, boolean structure) {
        return quiet(pool, board, structure, c -> true);
    }

    /** As the other, for the work in these cells. */
    private static boolean quiet(Pool pool, BuildBoard board, boolean structure, Predicate<Cell> of) {
        for (BuildTask t : pool.tasks()) {
            if (!of.test(t.cell())) continue;
            boolean down = t.kind() == BuildTask.Kind.BREAK && board.scaffolds().containsKey(t.cell());
            boolean later = structure && t.kind() == BuildTask.Kind.PLACE && !t.structure();
            if (!down && !later && !t.reachOnly()) return false;
        }
        return true;
    }

    /** True when a block is now to come out for {@code t}, which no scaffolding by anybody reaches. */
    boolean make(String self, Cell feet, BuildTask t, Inventory inv, long tick) {
        boolean opens = t.kind() == BuildTask.Kind.PLACE || t.kind() == BuildTask.Kind.FILL || pours(t) || wrong(t);
        if (!opens || inReach.contains(t.cell()) || !room(t.cell()) || heldBack(t.cell(), tick)) return false;
        // on a wide site those on other floors never look for a tower for it
        if (crew.scaffolding.pending(t.cell(), crew.wide() ? Set.of(self) : crew.members().keySet())) return false;
        if (!quietAt(t, tick)) return false;
        if (!asked.computeIfAbsent(t.cell(), k -> new HashSet<>()).add(self)) return false;
        Way way = way(self, feet, t, inv, tick);
        if (way == null) return false;
        if (!way.scaffolding().isEmpty()
            && !Scaffolder.register(crew, ScaffoldPlans.Plan.reach(self, t, way.scaffolding()), tick)) return false;
        crew.scaffolding.unsettle(t.cell()); // with the block out it is another question
        all.add(new Opening(t.cell(), way.cut().block(), way.cut().lid(), way.cut().past(), t.kind() == BuildTask.Kind.FILL));
        version++;
        return true;
    }

    void goTo(Cell target, long tick) {
        going.put(target, tick + ON_THE_WAY);
    }

    /** Somebody is on the way there, or was and it came to nothing. */
    boolean goneTo(Cell target, long tick) {
        return tick < going.getOrDefault(target, 0L);
    }

    /**
     * It waits for others of the drawing, a torch for the glass round it: with the way open it would still not go in. Two openings for such torches
     * stayed open for good and kept all others within twelve blocks shut (the live tower in the simulator, December 31).
     */
    private boolean heldBack(Cell c, long tick) {
        if (!crew.wide()) return false;
        PlaceCell now = crew.work(tick).plan().place(c), all = crew.whole().place(c);
        return now != null && now.glazingHeld() || all != null && all.glazingHeld();
    }

    /** The blocks that could come out for {@code t} as things are, whoever gets to them: asked of the board alone, so it takes next to nothing. */
    List<Cut> shutters(BuildTask t, long tick) {
        if (new PropWork(crew).fromAbove(t) || tick < notOnFoot.getOrDefault(t.cell(), 0L) || inReach.contains(t.cell()) || !apart(t.cell()) || heldBack(t.cell(), tick) || !quietAt(t, tick)) return List.of();
        List<Cut> out = new ArrayList<>();
        for (int[] d : FROM_ABOVE) offer(out, new Cut(behind(t.cell(), d), null), t, tick);
        for (int[] d : FROM_ABOVE) {
            Cell block = behind(t.cell(), d), lid = block.offset(d[0], d[1], d[2]);
            if (removable(lid)) offer(out, new Cut(block, lid), t, tick);
        }
        for (Cut cut : corners(t)) if (!out.contains(cut)) offer(out, cut, t, tick);
        return out;
    }

    /**
     * Two blocks out round a corner: the one beside the cell, or beside a missing one next to it, and any that covers that one and is open to the
     * outside. The foot of a wall inside a floor two blocks thick is got at through the floor in front of it, and through nothing else.
     */
    private List<Cut> corners(BuildTask t) {
        Set<Cell> hollow = new java.util.LinkedHashSet<>(List.of(t.cell()));
        for (int[] d : FACES) {
            Cell n = t.cell().offset(d[0], d[1], d[2]);
            if (crew.board.verdict(n) == Verdict.PLACE && BlockState.isAir(String.valueOf(crew.board.world().state(n)))) hollow.add(n);
        }
        Set<Cut> out = new java.util.LinkedHashSet<>();
        for (Cell h : hollow) for (int[] d : FROM_ABOVE) {
            Cell block = h.offset(d[0], d[1], d[2]);
            if (hollow.contains(block) || !removable(block)) continue;
            Cell past = h.equals(t.cell()) ? null : h;
            if (past != null) out.add(new Cut(block, null, past));
            for (int[] e : FROM_ABOVE) {
                Cell lid = block.offset(e[0], e[1], e[2]);
                if (!hollow.contains(lid) && removable(lid) && exposed(lid)) out.add(new Cut(block, lid, past));
            }
        }
        if (!crew.wide()) return List.copyOf(out);
        // round a cell that stays open, or is filled with water after this: the hoppers under a covered channel, with glass at its sides, had no other way
        // in (live base, January 1)
        Set<Cell> gaps = new java.util.LinkedHashSet<>();
        for (int[] d : FROM_ABOVE) {
            Cell n = t.cell().offset(d[0], d[1], d[2]);
            if (!hollow.contains(n) && BlockState.isAir(String.valueOf(crew.board.world().state(n)))) gaps.add(n);
        }
        for (Cell g : gaps) for (int[] d : FROM_ABOVE) {
            Cell block = g.offset(d[0], d[1], d[2]);
            if (!block.equals(t.cell()) && removable(block) && exposed(block, gaps)) out.add(new Cut(block, null));
        }
        return List.copyOf(out);
    }

    /** Somebody could look at a side of it. */
    private boolean exposed(Cell c) {
        return exposed(c, Set.of());
    }

    /** As the other, at a side that is none of {@code inside}. */
    private boolean exposed(Cell c, Set<Cell> inside) {
        for (int[] d : FACES) {
            Cell n = c.offset(d[0], d[1], d[2]);
            if (inside.contains(n)) continue;
            String state = crew.board.world().state(n);
            if (state != null && (States.isScaffolding(state) || States.REPLACEABLE.contains(States.parse(state).name())) && crew.board.verdict(n) != Verdict.PLACE) return true;
        }
        return false;
    }

    /** The block on that side of the cell. */
    private Cell behind(Cell c, int[] d) {
        return d[1] > 0 ? over(c) : c.offset(d[0], d[1], d[2]);
    }

    private void offer(List<Cut> out, Cut cut, BuildTask t, long tick) {
        if (tried.getOrDefault(t.cell(), Set.of()).contains(cut.block()) || !removable(cut.block()) || !fits(cut, t)) return;
        if (!stoodOn(cut.block(), tick) && (cut.lid() == null || !stoodOn(cut.lid(), tick))) out.add(cut);
    }

    /** As {@link #make}, only where the body walks to both one of the {@code cuts} and the cell behind it: no tower is as near, so none is looked for first. */
    boolean onFoot(String self, Cell feet, BuildTask t, List<Cut> cuts, long tick) {
        // since it was last found without a stance the blocks round it have gone in: on top of a wall each next block was put in through the last one
        if (!crew.deferrals.stanceless(t.cell(), tick) && !crew.reach().spots(feet, List.of(t), crew.taken(self, tick)).spots().isEmpty()) return false;
        for (Cut cut : cuts) {
            if (!walked(self, feet, t, cut, tick)) continue;
            crew.scaffolding.unsettle(t.cell());
            Opening o = new Opening(t.cell(), cut.block(), cut.lid(), cut.past(), false);
            all.add(o);
            doing.put(self, o);
            version++;
            return true;
        }
        lift(t, tick);
        notOnFoot.put(t.cell(), tick + LOOK_AGAIN);
        return false;
    }

    /** The cells of the opening the body has begun: the block that comes out, the cell behind it, and the block again until it is back. */
    Set<Cell> begun(String self) {
        Opening o = doing.get(self);
        if (o == null) return Set.of();
        if (!all.contains(o) && standing(o.block())) {
            doing.remove(self);
            next.add(self);
            return Set.of();
        }
        Set<Cell> cells = new HashSet<>(o.blocks());
        cells.add(o.target());
        return cells;
    }

    /** The body has just closed an opening of its own: asked once for each. */
    boolean another(String self) {
        return next.remove(self);
    }

    private boolean walked(String self, Cell feet, BuildTask t, Cut cut, long tick) {
        Set<Cell> taken = crew.taken(self, tick);
        if (cut.lid() != null && crew.reach().spots(feet, List.of(breaking(cut.lid())), taken).spots().isEmpty()) return false;
        WorkReach open = cut.lid() == null ? crew.reach() : crew.reach().with(Map.of(cut.lid(), BlockState.AIR));
        return !open.spots(feet, List.of(breaking(cut.block())), taken).spots().isEmpty()
            && !crew.reach().with(cut.out()).spots(feet, List.of(t), taken).spots().isEmpty();
    }

    /** Water for a block that is walled in all round. */
    private boolean pours(BuildTask t) {
        return crew.wide() && t.kind() == BuildTask.Kind.USE && t.item() != null && t.item().endsWith("_bucket") && !t.scoop();
    }

    /**
     * Another block stands where the drawing has this cell, or where it has air; scaffolding too, where a block of the drawing goes: a body on its
     * way in through a wall put one there, and the job ended with it in the closed wall. So too in a gap that the drawing closes.
     */
    private boolean wrong(BuildTask t) {
        String drawn = crew.board.template().cells().get(t.cell());
        return t.kind() == BuildTask.Kind.BREAK && drawn != null
            && (!crew.board.scaffolds().containsKey(t.cell()) || !BlockState.isAir(drawn) || crew.board.sealedAir().contains(t.cell()));
    }

    private Way way(String self, Cell feet, BuildTask t, Inventory inv, long tick) {
        Way best = null;
        for (Cell n : round(t)) {
            if (best != null && pours(t)) break; // through the top nothing runs out
            if (tried.getOrDefault(t.cell(), Set.of()).contains(n) || !removable(n) || !fits(new Cut(n, null), t)) continue;
            Way w = way(self, feet, t, new Cut(n, null), inv, tick);
            if (w != null && (best == null || w.cost() < best.cost())) best = w;
        }
        if (best != null || !crew.wide() || t.kind() != BuildTask.Kind.PLACE && !pours(t) && !wrong(t)) return best;
        int looks = 0;
        for (Cut cut : corners(t)) {
            if (tried.getOrDefault(t.cell(), Set.of()).contains(cut.block()) || !fits(cut, t)) continue;
            if (looks++ >= CORNERS) break;
            Way w = way(self, feet, t, cut, inv, tick);
            if (w != null && (best == null || w.cost() < best.cost())) best = w;
        }
        return best;
    }

    /**
     * The blocks that could give way to the cell: those beside it, and for a scaffold in a gap one block high those of the floor over the gap
     * next to it. The one right over it is what it was put up for (a lamp), and goes in against nothing else.
     */
    private List<Cell> round(BuildTask t) {
        List<Cell> out = new ArrayList<>();
        for (int[] d : pours(t) ? FROM_ABOVE : FACES) out.add(t.cell().offset(d[0], d[1], d[2]));
        if (t.kind() != BuildTask.Kind.BREAK || !crew.board.sealedAir().contains(t.cell())) return out;
        for (int[] d : FACES) {
            if (d[1] == 0 && BlockState.isAir(String.valueOf(crew.board.world().state(t.cell().offset(d[0], 0, d[2]))))) out.add(t.cell().offset(d[0], 1, d[2]));
        }
        return out;
    }

    /**
     * The glass in a body's own column, beside it: it stands on the sill outside a window, where no walk begins or ends. As a player would, it takes
     * the pane out, goes in, and the pane is set again as any other. So too the bed that came down on it, which it stands inside of. Null when there
     * is neither.
     */
    Cell squeezing(com.vulpine.mcb.core.body.Pose pose) {
        Cell feet = pose.cell();
        for (int y = feet.y(); y < pose.y() + 1.8; y++) {
            Cell c = new Cell(feet.x(), y, feet.z());
            String drawn = crew.board.template().cells().get(c);
            if (crew.wide() && drawn != null && (States.isGlazing(drawn) || States.parse(drawn).name().endsWith("_bed")) && standing(c) && !crew.options.protectedCells().contains(c)) return c;
        }
        return null;
    }

    /** A plain block of the template, as it should be, that comes out whole and can be put back. */
    boolean removable(Cell n) {
        String state = crew.board.template().cells().get(n);
        if (state == null || crew.board.template().data().containsKey(n) || !standing(n) || crew.options.protectedCells().contains(n)) return false;
        BlockState s = States.parse(state);
        BlockFacts facts = crew.board.facts();
        boolean plain = States.isGlazing(state) ? crew.wide() && block(s.name()) : States.isStructure(state) || crew.wide() && s.name().endsWith("_leaves");
        if (!plain || States.isWet(state) // its water would stay behind and run down
            || States.supportKind(s, facts) != null || facts.of(s.name()).gravity() && (!crew.wide() || BreakOut.wouldFall(crew, s.name(), n))) return false;
        if (States.isScaffolding(crew.board.world().state(n.offset(0, 1, 0)))) return false; // it stands on the block
        if (crew.ledger().containers().stream().anyMatch(c -> c.cell().equals(n))) return false;
        Map<String, Integer> cost = Materials.cost(state, facts);
        return cost.size() == 1 && cost.values().iterator().next() == 1 && returned(s.name(), cost.keySet().iterator().next());
    }

    /**
     * Glass that is a whole block, no pane: broken it is gone, so there has to be more of it than the build takes ({@link #returned}). Three
     * thousand blocks of a tower's outer glass were left behind the inner ones, where nothing else leads to them (live, December 31).
     */
    private static boolean block(String name) {
        return name.endsWith("glass");
    }

    /** The broken block's item is the one that puts it back, or there is one more of it than the build needs. */
    private boolean returned(String block, String item) {
        if (returnedAt != crew.workedAt()) {
            returned.clear();
            returnedAt = crew.workedAt();
        }
        return returned.computeIfAbsent(List.of(block, item), k -> comesBack(block, item));
    }

    /** What {@link #returned} said this tick: a look at one cell asks it of a hundred blocks, each time of all bags and boxes. */
    private final Map<List<String>, Boolean> returned = new HashMap<>();
    private long returnedAt = Long.MIN_VALUE;

    private boolean comesBack(String block, String item) {
        return dropsItself(block, item) || crew.spare(item) > 0
            || crew.wide() && dropsForATool(block, item) && crew.reach().harvests(block, crew.stock().keySet())
            || block.endsWith("_leaves") && crew.stock().getOrDefault(Tools.SHEARS, 0) > 0; // sheared, they come off whole
    }

    /** Broken by hand, the block drops the one item that puts it back. */
    static boolean dropsItself(String block, String item) {
        return drops(block, item, GamePack.vanilla().drops().tier(0));
    }

    /** As the other, for one who holds a tool that gets the block ({@link WorkReach#harvests}): concrete drops itself for a pickaxe. */
    static boolean dropsForATool(String block, String item) {
        DropTable drops = GamePack.vanilla().drops();
        return drops(block, item, drops.tier(drops.harvestTiers().size() - 1));
    }

    private static boolean drops(String block, String item, String tier) {
        return GamePack.vanilla().drops().of(block, tier).equals(List.of(Loot.one(item)));
    }

    /** With the block (and its lid) out the cell can be placed (if it does not stand), with the cell in the block can, then the lid, and nothing round them falls. */
    private boolean fits(Cut cut, BuildTask t) {
        Cell n = cut.block(), lid = cut.lid();
        BlockFacts facts = crew.board.facts();
        WorldView world = crew.board.world();
        WorldView out = over(world, cut.out());
        String back = States.placeState(crew.board.template().cells().get(n));
        String in = switch (t.kind()) {
            case FILL, USE -> world.state(t.cell());
            case BREAK -> States.placeState(crew.board.template().cells().get(t.cell()));
            default -> t.state();
        };
        boolean stands = t.kind() == BuildTask.Kind.FILL || t.kind() == BuildTask.Kind.USE || BlockState.isAir(in);
        if (!stands && !goesIn(t.cell(), in, out, facts)
            || !goesIn(n, back, bare(over(out, Map.of(t.cell(), in))), facts)
            || lid != null && !goesIn(lid, States.placeState(crew.board.template().cells().get(lid)), bare(over(out, Map.of(t.cell(), in, n, back))), facts)) return false;
        for (Cell gone : cut.out().keySet()) for (int[] d : FACES) {
            Cell m = gone.offset(d[0], d[1], d[2]);
            String state = world.state(m);
            if (m.equals(t.cell()) || cut.out().containsKey(m) || state == null || States.REPLACEABLE.contains(States.parse(state).name())) continue;
            if (Gate.check(m, state, world, facts) == null && Gate.check(m, state, out, facts) != null) return false;
        }
        return true;
    }

    /**
     * As if no scaffolding stood there: it comes down before the block goes back. Of two lamps that only go in against something under them each came
     * out for the other, over and over (the live tower, December 31).
     */
    private static WorldView bare(WorldView world) {
        return c -> {
            String s = world.state(c);
            return States.isScaffolding(s) ? BlockState.AIR : s;
        };
    }

    private static boolean goesIn(Cell c, String state, WorldView world, BlockFacts facts) {
        return Gate.check(c, state, world, facts) == null && !Props.faceless(c, state, world, facts);
    }

    static WorldView over(WorldView world, Map<Cell, String> placed) {
        return c -> {
            String s = placed.get(c);
            return s != null ? s : world.state(c);
        };
    }

    /** How a body gets at both the block and, once it is out, the cell: on foot, or from scaffolding; null when it does not. */
    private Way way(String self, Cell feet, BuildTask t, Cut cut, Inventory inv, long tick) {
        WorkReach opened = crew.reach().with(cut.out()), half = cut.lid() == null ? crew.reach() : crew.reach().with(Map.of(cut.lid(), BlockState.AIR));
        BuildTask breaking = breaking(cut.block()), first = cut.lid() == null ? breaking : breaking(cut.lid());
        Set<Cell> taken = crew.taken(self, tick);
        double walk = Double.MAX_VALUE;
        for (WorkReach.Spot s : opened.spots(feet, List.of(t), taken).spots()) walk = Math.min(walk, s.walk());
        if (walk < Double.MAX_VALUE) {
            return crew.reach().spots(feet, List.of(first), taken).spots().isEmpty()
                || cut.lid() != null && half.spots(feet, List.of(breaking), taken).spots().isEmpty() ? null : new Way(cut, List.of(), walk);
        }
        List<Cell> cells = Scaffolder.cells(crew, t, opened, over(crew.board.world(), cut.out()), feet,
            c -> crew.reach().check(c, first) == null && (cut.lid() == null || half.check(c, breaking) == null), tick);
        if (cells.isEmpty()) return null;
        if (Scaffolder.obtainable(crew, inv, cells.size())) return new Way(cut, cells, SCAFFOLDING + cells.size());
        Scaffolder.lacks(crew, cells.size());
        return null;
    }
}
