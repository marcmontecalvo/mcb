package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Rails as the game lays them, without a world: which way one turns when it goes down, and which way it turns those beside it. A
 * rail joins the rails next to it that have an end free; it climbs towards one that is a block higher, and stays so when that is gone.
 * (The game's {@code RailState}, 26.4.1; power from anything but a detector rail, which turns a junction as well, is left out.)
 */
public final class RailBed {
    static final String NS = "north_south", EW = "east_west", UP = "ascending_";
    private static final List<String> WAYS = List.of("north", "south", "west", "east");
    /** The order in which the game joins a rail to those at its ends. */
    private static final List<String> ENDS = List.of("west", "east", "north", "south");

    /** @param straight it cannot bend: every rail but the plain one */
    private record Rail(String shape, boolean straight, boolean detects) {}

    private final Map<Cell, Rail> rails = new HashMap<>();

    public static boolean rail(String state) {
        return state != null && BlockState.name(state).endsWith("rail");
    }

    /** Lays one as it comes from the hand: {@code shape} is the way it lies where nothing beside it says otherwise. */
    public void lay(Cell cell, String state, String shape) {
        String name = BlockState.name(state);
        rails.put(cell, new Rail(shape, !name.equals("minecraft:rail"), name.equals("minecraft:detector_rail")));
        turn(cell, true);
    }

    /** Turns the rail there by those beside it, and joins them to it. */
    private void turn(Cell cell, boolean fresh) {
        Rail rail = rails.get(cell);
        boolean[] near = new boolean[4];
        for (int i = 0; i < 4; i++) {
            Cell other = find(beside(cell, WAYS.get(i)));
            near[i] = other != null && takes(other, cell);
        }
        String now = laid(cell, near, rail.straight, rail.shape);
        if (!fresh && now.equals(rail.shape)) return;
        List<Cell> joins = ends(cell, now);
        set(cell, now);
        for (Cell join : joins) {
            Cell other = find(join);
            if (other != null && takes(other, cell)) join(other, cell);
        }
    }

    private void set(Cell cell, String shape) {
        Rail rail = rails.get(cell);
        if (rail.shape.equals(shape)) return;
        rails.put(cell, new Rail(shape, rail.straight, rail.detects));
        left(cell, rail);
    }

    /**
     * A plain rail where three meet thinks again when something that gives power changes beside it, as a detector rail does when it goes
     * or only turns, but not when it is laid. The game tells the blocks round it, round the one below, and above a slope.
     */
    private void left(Cell cell, Rail old) {
        if (!old.detects) return;
        if (old.shape.startsWith(UP)) round(cell.offset(0, 1, 0));
        round(cell);
        round(cell.offset(0, -1, 0));
        round(cell);
    }

    private static final int[][] SIX = {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}};

    /** The six blocks round one, told of a change one after another. */
    private static final class Round {
        final Cell middle;
        int next;

        Round(Cell middle) {
            this.middle = middle;
        }
    }

    private final Deque<Round> rounds = new ArrayDeque<>();
    private final List<Round> fresh = new ArrayList<>();
    private boolean telling;

    /** What is told while a block is still acting on what it was told has to wait until that one is done, and then goes first, as in the game. */
    private void round(Cell cell) {
        fresh.add(new Round(cell));
        if (telling) return;
        telling = true;
        try {
            while (!rounds.isEmpty() || !fresh.isEmpty()) {
                for (int i = fresh.size() - 1; i >= 0; i--) rounds.push(fresh.get(i));
                fresh.clear();
                Round now = rounds.peek();
                while (fresh.isEmpty()) {
                    int[] way = SIX[now.next++];
                    if (now.next == SIX.length) rounds.remove(now);
                    tell(now.middle.offset(way[0], way[1], way[2]));
                    if (now.next == SIX.length) break;
                }
            }
        } finally {
            telling = false;
        }
    }

    private void tell(Cell cell) {
        Rail rail = rails.get(cell);
        if (rail != null && !rail.straight && WAYS.stream().filter(w -> find(beside(cell, w)) != null).count() == 3) turn(cell, false);
    }

    public void lift(Cell cell) {
        Rail gone = rails.remove(cell);
        if (gone != null) left(cell, gone);
    }

    /** How the rail there lies; null for none. */
    public String shape(Cell cell) {
        Rail rail = rails.get(cell);
        return rail == null ? null : rail.shape;
    }

    private String laid(Cell cell, boolean[] near, boolean straight, String shape) {
        boolean n = near[0], s = near[1], w = near[2], e = near[3], along = n || s, across = w || e;
        String out = along && !across ? NS : across && !along ? EW : null;
        if (out == null) {
            if (along) out = shape;
            if (!straight) {
                if (n && w) out = "north_west";
                if (n && e) out = "north_east";
                if (s && w) out = "south_west";
                if (s && e) out = "south_east";
            }
        }
        return out == null ? shape : climbs(cell, out);
    }

    /** A straight one goes up towards a rail that is a block higher at one of its ends. */
    private String climbs(Cell cell, String shape) {
        String out = shape;
        for (String way : shape.equals(NS) ? List.of("north", "south") : shape.equals(EW) ? List.of("east", "west") : List.<String>of()) {
            if (rails.containsKey(beside(cell, way).offset(0, 1, 0))) out = UP + way;
        }
        return out;
    }

    /** The rails it is joined to that are joined to it as well. */
    private List<Cell> joined(Cell cell) {
        List<Cell> out = new ArrayList<>();
        for (Cell end : ends(cell)) {
            Cell other = find(end);
            if (other != null && leads(other, cell)) out.add(other);
        }
        return out;
    }

    private boolean takes(Cell rail, Cell other) {
        List<Cell> joined = joined(rail);
        return joined.size() != 2 || joined.stream().anyMatch(j -> j.x() == other.x() && j.z() == other.z());
    }

    private void join(Cell cell, Cell other) {
        List<Cell> joins = joined(cell);
        joins.add(other);
        Rail rail = rails.get(cell);
        boolean[] has = new boolean[4];
        for (int i = 0; i < 4; i++) {
            Cell near = beside(cell, WAYS.get(i));
            has[i] = joins.stream().anyMatch(j -> j.x() == near.x() && j.z() == near.z());
        }
        boolean n = has[0], s = has[1], w = has[2], e = has[3];
        String shape = w || e ? EW : NS;
        if (!rail.straight && (n != s) && (w != e)) shape = (n ? "north" : "south") + (w ? "_west" : "_east");
        set(cell, climbs(cell, shape));
    }

    private boolean leads(Cell rail, Cell to) {
        return ends(rail).stream().anyMatch(end -> end.x() == to.x() && end.z() == to.z());
    }

    private List<Cell> ends(Cell cell) {
        return ends(cell, rails.get(cell).shape);
    }

    /** Where a rail of that shape leads to: the cells beside it, the upper one of a slope a block higher. */
    static List<Cell> ends(Cell cell, String shape) {
        List<Cell> out = new ArrayList<>();
        boolean slope = shape.startsWith(UP);
        String high = slope ? shape.substring(UP.length()) : "", lies = slope ? high.equals("north") || high.equals("south") ? NS : EW : shape;
        for (String way : ENDS) if (lies.contains(way)) out.add(beside(cell, way).offset(0, way.equals(high) ? 1 : 0, 0));
        return out;
    }

    /** The rail there, or a block higher or lower. */
    private Cell find(Cell at) {
        for (int up : new int[] {0, 1, -1}) if (rails.containsKey(at.offset(0, up, 0))) return at.offset(0, up, 0);
        return null;
    }

    static Cell beside(Cell c, String way) {
        return switch (way) {
            case "north" -> c.offset(0, 0, -1);
            case "south" -> c.offset(0, 0, 1);
            case "west" -> c.offset(-1, 0, 0);
            default -> c.offset(1, 0, 0);
        };
    }
}
