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
import java.util.Set;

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
    /** Of what the next layers lack a box has to hold so many. */
    private static final int WORTH = 256;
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
        if (!crew.wide() || crew.phase() != Phase.STRUCTURE) return false;
        height(tick);
        return up();
    }

    /** As it was when somebody last asked. */
    boolean up() {
        return height != null && crew.phase() == Phase.STRUCTURE && height - ground() >= UP;
    }

    private int ground() {
        return Site.of(crew.board.template(), crew.options.margin()).groundY() + 1;
    }

    /** The middle one of the heights there is something to do at. */
    private int height(long tick) {
        if (height != null && tick - looked < EVERY) return height;
        if (height == null) height = ground();
        looked = tick;
        int[] ys = crew.work(tick).pool().tasks().stream().filter(t -> t.kind() == BuildTask.Kind.PLACE).mapToInt(t -> t.cell().y()).sorted().toArray();
        if (ys.length > 0) height = ys[ys.length / 2];
        return height;
    }

    /** The body is to set its boxes down now: beside the site, or up where the work is once it has got there. */
    boolean here(Body body, long tick) {
        return !up(tick) || tick >= again.getOrDefault(body.id(), 0L) && body.pose().cell().y() >= height(tick) - CLOSE;
    }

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
        carried(crew.members().values()).forEach((item, n) -> lack.computeIfPresent(item, (k, l) -> l > n ? l - n : null));
        List<Cell> out = new ArrayList<>();
        while (out.size() < slots) {
            CrewStock.Container best = below.stream().filter(c -> !out.contains(c.cell()) && worth(c, lack) >= WORTH)
                .max(Comparator.<CrewStock.Container>comparingInt(c -> worth(c, lack)).thenComparing(CrewStock.Container::cell, Comparator.reverseOrder())).orElse(null);
            if (best == null) break;
            out.add(best.cell());
            best.contents().forEach((item, n) -> lack.computeIfPresent(item, (k, l) -> l > n ? l - n : null));
        }
        return out;
    }

    /** In the clean-up: the boxes inside the site that are still to come down, nearest first; empty when there are none or it has no slot. */
    List<Cell> left(Body body, long tick) {
        if (crew.phase() != Phase.CLEANUP || body.inventory().freeSlots() == 0 || tick < again.getOrDefault(body.id(), 0L)) return List.of();
        return crew.ledger().containerCells().stream()
            .filter(c -> crew.board.template().bounds().contains(c) && crew.board.scaffolds().containsKey(c) && box(c) && !crew.claims().heldByOther(ClaimKey.container(c), body.id(), tick))
            .min(Comparator.comparingLong(body.pose().cell()::distanceSquared).thenComparing(c -> c)).stream().toList();
    }

    private static int worth(CrewStock.Container c, Map<String, Integer> lack) {
        int n = 0;
        for (Map.Entry<String, Integer> e : c.contents().entrySet()) n += Math.min(e.getValue(), lack.getOrDefault(e.getKey(), 0));
        return n;
    }

    private boolean box(Cell c) {
        String state = crew.board.world().state(c);
        return state != null && BlockState.name(state).endsWith("shulker_box");
    }
}
