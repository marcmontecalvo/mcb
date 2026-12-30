package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Where an animal that stands in a cell can get to: the pen, the room or the pool it is in. One that walks steps up and
 * down one block, drops further and passes no fence, wall, gate or door, whether that is open now or not; one that flies
 * goes through all open air, and one that swims through water only.
 */
public final class Pen {
    /** Cells looked at: a pasture without a fence has no end. */
    private static final int MOST = 6000;
    /** More than a player fences in: 24 by 24. */
    private static final int ROAMS = 576;
    /** What a foot gets over without a jump: a slab, a snow layer, a carpet. */
    private static final double STEP = .5;

    private final ReachWorld world;
    private final Animal.Moves moves;
    private final Cell from;
    private final Set<Cell> cells = new LinkedHashSet<>();

    private Pen(ReachWorld world, Cell from, Animal.Moves moves) {
        this.world = world;
        this.moves = moves;
        this.from = from;
    }

    /** The pen round {@code animal}'s cell, no further than {@code radius} from it along any axis. */
    public static Pen of(ReachWorld world, Animal animal, int radius) {
        Pen pen = new Pen(world, animal.cell(), animal.moves());
        pen.flood(radius);
        return pen;
    }

    /** The cells of it, the nearest first by the way there. */
    public Set<Cell> cells() {
        return Collections.unmodifiableSet(cells);
    }

    /** An animal with its feet there is in the pen. */
    public boolean holds(Cell feet) {
        // one on a slab, on soil or in the middle of a hop is a cell off
        return cells.contains(feet) || cells.contains(feet.offset(0, 1, 0)) || cells.contains(feet.offset(0, -1, 0));
    }

    /** The nearest cell with a floor to click on from above, where one is hatched or built. */
    public Optional<Cell> spot() {
        return cells.stream().filter(this::floored).findFirst();
    }

    /** The cell whose floor is clicked for that: the one above when something low is in the cell. */
    public static Cell mount(ReachWorld world, Cell spot) {
        return world.opensToFloor(spot) ? spot : spot.offset(0, 1, 0);
    }

    private boolean floored(Cell c) {
        Cell mount = mount(world, c);
        Cell floor = mount.offset(0, -1, 0);
        String state = world.state(floor);
        return passes(mount) && world.blocks().replaceable(world.state(mount)) && state != null && !world.blocks().replaceable(state)
            && !world.collision(floor).isEmpty(); // nothing is put down on a flower
    }

    /** It has no end within sight: whoever is in there roams free. */
    public boolean open() {
        return cells.size() >= ROAMS;
    }

    /** The gates and doors of it that a hand opens. */
    public Set<Cell> gates() {
        Set<Cell> out = new LinkedHashSet<>();
        for (Cell c : cells) {
            for (Face f : Face.values()) {
                Cell beside = f.step(c);
                String state = world.state(beside);
                if (f.horizontal() && state != null && door(state) && !state.startsWith("minecraft:iron_")) out.add(beside);
            }
        }
        return out;
    }

    private static boolean door(String state) {
        String name = BlockState.name(state);
        return name.endsWith("_gate") || name.endsWith("_door");
    }

    private void flood(int radius) {
        ArrayDeque<Cell> open = new ArrayDeque<>();
        add(open, moves == Animal.Moves.WALKS ? fall(from, radius) : from);
        while (!open.isEmpty() && cells.size() < MOST) {
            Cell c = open.poll();
            for (Cell next : steps(c, radius)) {
                if (next != null && Math.abs(next.x() - from.x()) <= radius && Math.abs(next.y() - from.y()) <= radius && Math.abs(next.z() - from.z()) <= radius) add(open, next);
            }
        }
    }

    private void add(ArrayDeque<Cell> open, Cell c) {
        if (c != null && passes(c) && cells.add(c)) open.add(c);
    }

    private List<Cell> steps(Cell c, int radius) {
        List<Cell> out = new ArrayList<>();
        if (moves != Animal.Moves.WALKS) {
            out.add(Face.DOWN.step(c));
            for (Face f : Face.values()) if (f != Face.DOWN) out.add(f.step(c));
            return out;
        }
        for (Face f : Face.values()) {
            if (!f.horizontal()) continue;
            Cell beside = f.step(c);
            if (passes(beside)) out.add(fall(beside, radius));
            else if (passes(beside.offset(0, 1, 0)) && passes(c.offset(0, 1, 0))) out.add(beside.offset(0, 1, 0));
        }
        return out;
    }

    /** Where one that steps into the cell comes to stand; null when that is out of sight. */
    private Cell fall(Cell c, int radius) {
        Cell at = c;
        while (from.y() - at.y() <= radius) {
            Cell below = at.offset(0, -1, 0);
            if (!world.collision(at).isEmpty() || world.liquid(at) || !passes(below)) return at;
            at = below;
        }
        return null;
    }

    /** An animal fits in there: nothing higher than a slab is in it, nor does a fence or a wall reach up into it. */
    private boolean passes(Cell c) {
        String state = world.state(c);
        if (state == null || moves == Animal.Moves.SWIMS && !world.liquid(c) || door(state)) return false;
        String below = world.state(c.offset(0, -1, 0));
        if (moves == Animal.Moves.WALKS && below != null && door(below)) return false; // nobody climbs over an open gate
        return world.collision(c).stream().allMatch(b -> b.maxY() <= STEP)
            && world.collision(c.offset(0, -1, 0)).stream().allMatch(b -> b.maxY() <= 1);
    }
}
