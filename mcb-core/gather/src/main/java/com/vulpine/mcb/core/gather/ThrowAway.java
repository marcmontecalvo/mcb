package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Throws items to where the body does not pick them up again. Where it stands too tight for that it goes to where there
 * is room, or digs some: in a side tunnel they lie out of the way.
 */
final class ThrowAway extends WorkTask {
    /** A thrown item lies two to four blocks off; nearer than the first it is still in the body's reach. */
    private static final int ROOM = 3, FAR = 5;
    /** How far around the body room is looked for, to the sides and up and down. */
    private static final int SIDE = 6, LEVELS = 8;
    private static final List<Cell> WAYS = List.of(new Cell(0, 0, 1), new Cell(-1, 0, 0), new Cell(0, 0, -1), new Cell(1, 0, 0));

    private final Supplier<Map<String, Integer>> items;
    private final Supplier<ReachWorld> reach;
    private final WalkRules rules;
    private ReachWorld world;
    private Cell start;
    private boolean back;
    private boolean thrown;

    ThrowAway(GatherOps ops, Supplier<Map<String, Integer>> items, Supplier<ReachWorld> reach, WalkRules rules) {
        super(ops);
        this.items = items;
        this.reach = reach;
        this.rules = rules;
    }

    /**
     * Before the throw it stops, wherever it walks to for room. The throw itself is finished: finishing is the clean
     * point, as what is half thrown is neither held nor where it lies.
     */
    @Override void wrapUp() {
        if (thrown) return;
        ops.cancel();
        stopShort();
    }

    @Override void advance(long tick) {
        if (ops.active()) {
            var result = ops.poll(tick);
            if (result == null) return;
            if (!result.ok()) failUnlessHindered(result.reason());
            else if (thrown) done();
            if (!result.ok() || thrown) return;
        }
        // What it dug since shows only in a new look.
        world = reach.get();
        var away = items.get();
        Cell here = ops.body.pose().cell();
        // Away from where it goes next: back to what it faces, or back by the way it came here.
        var preferred = start == null ? Comparator.comparingDouble(this::behind) : Comparator.comparingDouble(this::behind).reversed();
        Cell way = WAYS.stream().max(Comparator.comparingInt((Cell w) -> run(here, w)).thenComparing(preferred)).orElseThrow();
        if (away.isEmpty()) {
            done();
        } else if (start != null && !back && dug(start).contains(here)) {
            back = true;
            ops.walk(tick, new Goal.StandOn(new TreeSet<>(List.of(start))), start, rules.withPurpose(WalkPurpose.DISCARD));
        } else if (run(here, way) >= ROOM) {
            thrown = true;
            Cell toward = here.offset(way.x() * ROOM, 1, way.z() * ROOM);
            ops.start(tick, "drop", here, () -> ops.body.drop(away, toward));
        } else if (start != null) {
            fail("no_room_to_throw");
        } else {
            start = here;
            var stands = roomy(here);
            stands.addAll(dug(here));
            ops.walk(tick, new Goal.StandOn(stands), here, rules.withPurpose(WalkPurpose.DISCARD));
        }
    }

    /** How many blocks a thrown item flies this way before it meets one. */
    private int run(Cell feet, Cell way) {
        return (int) IntStream.rangeClosed(1, FAR).mapToObj(i -> feet.offset(way.x() * i, 0, way.z() * i))
            .takeWhile(c -> open(c) && open(c.offset(0, 1, 0))).count();
    }

    private boolean open(Cell cell) { return world.state(cell) != null && world.collision(cell).isEmpty(); }

    /** Away from where the body looks, which is where it works. */
    private double behind(Cell way) {
        double yaw = Math.toRadians(ops.body.pose().yaw());
        return way.x() * Math.sin(yaw) - way.z() * Math.cos(yaw);
    }

    /** The ends of the side tunnels it could dig. */
    private static SortedSet<Cell> dug(Cell from) {
        var ends = new TreeSet<Cell>();
        WAYS.forEach(way -> ends.add(from.offset(way.x() * ROOM, 0, way.z() * ROOM)));
        return ends;
    }

    private SortedSet<Cell> roomy(Cell here) {
        var found = new TreeSet<Cell>();
        for (int x = -SIDE; x <= SIDE; x += 2) {
            for (int z = -SIDE; z <= SIDE; z += 2) {
                for (int y = -LEVELS; y <= LEVELS; y++) {
                    Cell cell = here.offset(x, y, z);
                    if (world.standable(cell) && WAYS.stream().anyMatch(way -> run(cell, way) >= ROOM)) found.add(cell);
                }
            }
        }
        return found;
    }
}
