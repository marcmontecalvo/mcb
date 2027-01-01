package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.BoxedItems;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * The full shulker boxes go up with a high build. A trip from the upper floors of a tower down to the boxes beside it and
 * back takes a body a minute and more, for what one bag holds; a box takes one slot of the bag and holds 27 of them. So a
 * body that is at the boxes anyway takes along what the next layers need most ({@link TakeBoxes}), and sets it down on the
 * floor it works on ({@link Unpack}), as a player would. In the clean-up they come down again.
 */
final class Haul {
    /** Boxes go up when the work is this much higher than they are; from less far a bag is fetched as fast. */
    static final int UP = 12;
    /** A body with boxes for the crew sets them down once it is this close under the layer being built. */
    private static final int CLOSE = 4;
    /** Boxes one body carries at once, each in a slot of its own. */
    static final int MOST = 2;
    /** Blocks away on the level that a box is taken from: the body is at the boxes already. */
    private static final int BESIDE = 24;
    /** Blocks of one kind a body takes up in its bag at a time, beside all the others it needs. */
    private static final int BAGFUL = 256;
    /** To take a box along, set it down and bring it back costs a body as much as the way down and up so many blocks. */
    private static final double HANDLING = 27;
    /** With so much to eat up there nobody goes down for it. */
    private static final int FED = 16;
    private static final long AGAIN = 200;
    /** Ticks the height of the work is kept for. */
    private static final long EVERY = 100;

    private final Crew crew;
    private final Map<String, Map<String, Integer>> read = new HashMap<>();
    private final Map<String, Long> again = new HashMap<>();
    private Integer height;
    private long looked = Long.MIN_VALUE;

    Haul(Crew crew) {
        this.crew = crew;
    }

    /** The build has grown out of reach of the boxes on the ground, so that they are worth carrying up. */
    boolean up(long tick) {
        if (!crew.wide() || crew.phase() != Phase.STRUCTURE || lastFew(tick)) return false;
        height(tick);
        return up();
    }

    /**
     * For the last few blocks nobody carries boxes up, and brings them down again: after each start of the server the tower's bots did so with what they
     * had just brought down (live, January 1).
     */
    private boolean lastFew(long tick) {
        var places = crew.work(tick).plan().placeList();
        return few = places.farStructure() == 0 && crew.work(tick).plan().places().size() <= LAST_FEW;
    }

    private static final int LAST_FEW = 40;
    private boolean few;

    /** As it was when somebody last asked. */
    boolean up() {
        return !few && height != null && crew.phase() == Phase.STRUCTURE && height - ground() >= UP;
    }

    private int ground() {
        return Site.of(crew.board.template(), crew.options.margin()).groundY() + 1;
    }

    /**
     * Just under the highest the bodies have built; before they have, the middle one of the heights there is something to do at. What was
     * missed below, a few blocks on each of ten floors, is no place the work is at, and no box went up any more for it (live tower,
     * December 30).
     */
    private int height(long tick) {
        if (height != null && tick - looked < EVERY && (height > ground() || crew.supplies.front() <= ground())) return height;
        if (height == null) height = ground();
        looked = tick;
        if (crew.supplies.front() > ground()) return height = crew.supplies.front() - CLOSE;
        int[] ys = crew.work(tick).pool().tasks().stream().filter(t -> t.kind() == BuildTask.Kind.PLACE).mapToInt(t -> t.cell().y()).sorted().toArray();
        if (ys.length > 0) height = ys[ys.length / 2];
        return height;
    }

    /** The body is to set its boxes down now: beside the site, or up where the work is once it has got there. */
    boolean here(Body body, long tick) {
        return !up(tick) || tick >= again.getOrDefault(body.id(), 0L) && (body.pose().cell().y() >= height(tick) - CLOSE || waitedFor(body, tick));
    }

    /**
     * It carries what a cell round this floor waits for and nobody has out of a box: the stairs up to the floor that is built were in a box
     * that was to be set down on that floor, and nobody got there (live tower, December 30).
     */
    private boolean waitedFor(Body body, long tick) {
        int y = body.pose().cell().y();
        for (String box : Unpack.boxes(crew, body)) {
            for (String item : read.computeIfAbsent(box, BoxedItems::in).keySet()) {
                NavigableSet<Integer> at = wantedAt(tick).get(item);
                if (at != null && !at.subSet(y - UP, true, y + UP, true).isEmpty()) return true;
            }
        }
        return false;
    }

    /** The heights of the structure's cells that take an item there is none of but in boxes the bodies carry. */
    private Map<String, NavigableSet<Integer>> wantedAt(long tick) {
        if (wanted != null && tick - wantedOn < EVERY) return wanted;
        wantedOn = tick;
        wanted = new HashMap<>();
        Set<String> out = new HashSet<>(crew.ledger().stored().keySet());
        for (Body b : crew.members().values()) out.addAll(b.inventory().counts().keySet());
        for (PlaceCell p : crew.work(tick).plan().places()) {
            if (!p.structure()) continue;
            for (String item : p.cost().keySet()) if (!out.contains(item)) wanted.computeIfAbsent(item, k -> new TreeSet<>()).add(p.cell().y());
        }
        return wanted;
    }

    private Map<String, NavigableSet<Integer>> wanted;
    private long wantedOn;

    /** There was no spot for a box, or no getting at one: the body does something else first. */
    void later(String body, long tick) {
        again.put(body, tick + AGAIN);
    }

    /** What is in the boxes the bodies carry: the crew's, though nobody can take it out at the moment. */
    Map<String, Integer> carried(Iterable<Body> bodies) {
        Map<String, Integer> out = new HashMap<>();
        for (Body b : bodies) {
            for (String box : Unpack.boxes(crew, b)) read.computeIfAbsent(box, BoxedItems::in).forEach((item, n) -> out.merge(item, n, Integer::sum));
        }
        return out;
    }

    /**
     * The boxes {@code body}, which has just loaded its bag at them, takes along: those that hold most of what the next
     * layers lack and is not up there yet. Empty when it has no slot for one, or none is worth it.
     */
    List<Cell> choose(Body body, long tick) {
        int slots = Math.min(MOST - Unpack.boxes(crew, body).size(), body.inventory().freeSlots());
        if (slots <= 0 || !up(tick)) return List.of();
        Cell feet = body.pose().cell();
        int low = height(tick) - UP;
        Map<String, Integer> lack = new HashMap<>();
        for (PlaceCell p : crew.work(tick).plan().places()) if (p.structure()) p.cost().forEach((item, n) -> lack.merge(item, n, Integer::sum));
        List<CrewStock.Container> below = new ArrayList<>();
        Set<Cell> spoken = new HashSet<>();
        for (CrewStock.Reservation r : crew.ledger().reservations(tick)) if (!r.body().equals(body.id())) spoken.add(r.cell());
        for (CrewStock.Container c : crew.ledger().containers()) {
            if (c.cell().y() >= low) c.contents().forEach((item, n) -> lack.computeIfPresent(item, (k, l) -> l > n ? l - n : null));
            else if (box(c.cell()) && c.known() && !spoken.contains(c.cell()) && Math.abs(c.cell().y() - feet.y()) <= 3 && Scout.flat(feet, c.cell()) <= BESIDE
                && !crew.claims().heldByOther(ClaimKey.container(c.cell()), body.id(), tick)) below.add(c);
        }
        Map<String, Integer> carried = carried(crew.members().values());
        carried.forEach((item, n) -> lack.computeIfPresent(item, (k, l) -> l > n ? l - n : null));
        boolean hungry = food(carried) + crew.ledger().containers().stream().filter(c -> c.cell().y() >= low).mapToInt(c -> food(c.contents())).sum() < FED;
        double far = height(tick) - feet.y();
        List<Cell> out = new ArrayList<>();
        while (out.size() < slots) {
            boolean eat = hungry;
            CrewStock.Container best = below.stream().filter(c -> !out.contains(c.cell()) && trips(c, lack, eat) * far >= HANDLING)
                .max(Comparator.<CrewStock.Container>comparingDouble(c -> trips(c, lack, eat)).thenComparing(CrewStock.Container::cell, Comparator.reverseOrder())).orElse(null);
            if (best == null) break;
            out.add(best.cell());
            hungry &= food(best.contents()) == 0;
            best.contents().forEach((item, n) -> lack.computeIfPresent(item, (k, l) -> l > n ? l - n : null));
        }
        return out;
    }

    /** So long nobody goes again for a box that somebody did not get at, and so many slots stay free of boxes on the way down. */
    private static final long NOT_AGAIN = 3_000;
    private static final int OTHER_THINGS = 8;
    private final Map<Cell, Long> notNow = new HashMap<>();

    /** Somebody went for the box and did not get at it. */
    void missed(Cell box, long tick) {
        notNow.put(box, tick + NOT_AGAIN);
    }

    /**
     * In the clean-up: the boxes inside the site that are still to come down, nearest first; empty when there are none or it has no slot. On a wide site
     * half the crew at most goes for them: with all ten after the same few boxes nobody took a scaffold down (live tower, January 1).
     */
    List<Cell> left(Body body, long tick) {
        int free = body.inventory().freeSlots();
        if (crew.phase() != Phase.CLEANUP || free == 0 || tick < again.getOrDefault(body.id(), 0L)) return List.of();
        if (crew.wide() && (free <= OTHER_THINGS || !carries(body) && crew.members().values().stream().filter(b -> !b.id().equals(body.id()) && carries(b)).count() >= (crew.members().size() + 1) / 2)) return List.of();
        return crew.ledger().containerCells().stream()
            .filter(c -> crew.board.template().bounds().contains(c) && crew.board.scaffolds().containsKey(c) && box(c) && tick >= notNow.getOrDefault(c, 0L)
                && !crew.claims().heldByOther(ClaimKey.container(c), body.id(), tick) && (!crew.wide() || led(body, c)))
            .min(Comparator.comparingLong(body.pose().cell()::distanceSquared).thenComparing(c -> c)).stream().toList();
    }

    /** Boxes in the clean-up that no walk leads to: they come out as any other block that is left over. */
    private final Set<Cell> closedIn = new HashSet<>();

    Set<Cell> closedIn() {
        return closedIn;
    }

    private boolean led(Body body, Cell box) {
        // once closed in it stays that: through the wall that is opened for it there is a way for as long as somebody is at work there
        if (closedIn.contains(box)) return false;
        if (new BoxWays(crew).leads(body.pose().cell(), box)) return true;
        closedIn.add(box);
        return false;
    }

    /** It has boxes of the crew on its back, or goes for one. */
    boolean carries(Body body) {
        Cell to = crew.errand(body.id());
        return crew.hasBoxes(body) || to != null && box(to);
    }

    /**
     * The trips down to the box that nobody makes once it is up there: one for each kind that is lacking, however little of it,
     * and one for something to eat; of what there is much of one for every bagful.
     */
    private double trips(CrewStock.Container c, Map<String, Integer> lack, boolean hungry) {
        double n = hungry && food(c.contents()) > 0 ? 1 : 0;
        for (Map.Entry<String, Integer> e : c.contents().entrySet()) {
            int use = Math.min(e.getValue(), lack.getOrDefault(e.getKey(), 0));
            if (use > 0) n += Math.max(1, use / (double) BAGFUL);
        }
        return n;
    }

    private int food(Map<String, Integer> items) {
        return items.entrySet().stream().filter(e -> crew.ledger().facts().isFood(e.getKey())).mapToInt(Map.Entry::getValue).sum();
    }

    private boolean box(Cell c) {
        String state = crew.board.world().state(c);
        return state != null && BlockState.name(state).endsWith("shulker_box");
    }
}
