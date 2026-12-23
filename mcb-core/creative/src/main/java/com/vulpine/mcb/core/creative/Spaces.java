package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Function;

/**
 * Which air hangs together, on a site of any size. The site is cut into sections of 8 by 8 by 8, and each of those into rooms:
 * cells a body can fly between without leaving the section. What is worked out about a section is kept until a block in it
 * changes, so whether a place is open to the outside, or how to get from one end of the site to the other, is asked of some
 * hundred rooms and not of a hundred thousand cells.
 */
final class Spaces {
    static final int SIZE = 8;
    private static final int CELLS = SIZE * SIZE * SIZE;
    private static final Face[] FACES = Face.values();
    private static final int DETOURS = 6;

    /** One part of a section: numbered from 1. */
    record Room(Cell section, int part) {}

    /** Rooms that hang together: with the outside, or all there are. */
    private record Space(boolean open, Set<Room> rooms) {}

    /** From a room into the next: the last cell in it, and the first there. */
    private record Door(Room to, Cell from, Cell into) {}

    private static final class Section {
        /** The part each cell is in; 0 where no body fits. */
        final byte[] parts = new byte[CELLS];
        /** Nothing at all is in the way here, so moves need no closer look. */
        final boolean[] plain = new boolean[CELLS];
        /** By part, whether some of it is outside the site. */
        final boolean[] out = new boolean[CELLS / 2 + 1];
        /** By face, the section that was beside it when the doors to that were worked out, and those doors. */
        final Section[] beside = new Section[FACES.length];
        final List<List<Door>> doors = new ArrayList<>(Collections.nCopies(FACES.length, null));
    }

    private final Box site;
    private final Spaces base;
    private final Map<Cell, Section> sections = new HashMap<>();
    private final Map<Room, Space> spaces = new HashMap<>();
    /** The sections that are not as in {@code base}. */
    private final Set<Cell> own = new HashSet<>();
    private final Iterator<Cell> ahead;
    private Air air;

    Spaces(Air air, Box site) {
        this(air, site, null);
    }

    private Spaces(Air air, Box site, Spaces base) {
        this.air = air;
        this.site = site;
        this.base = base;
        this.ahead = base == null ? all(site) : Collections.emptyIterator();
    }

    /** As it would be with another block in {@code cell}; {@code air} has it. */
    Spaces with(Air air, Cell cell) {
        Spaces then = new Spaces(air, site, this);
        then.touch(cell);
        return then;
    }

    /** Reads some more of the site, so that no question later has to read all of it at once. False once all of it is known. */
    boolean readOn(int sections) {
        for (; sections > 0 && ahead.hasNext(); sections--) {
            Room any = new Room(ahead.next(), 1);
            doors(any);
        }
        return ahead.hasNext();
    }

    private static Iterator<Cell> all(Box site) {
        return Box.of(sectionOf(site.min()), sectionOf(site.max())).iterator();
    }

    /** The world is read through this from now on. */
    void look(Air air) {
        this.air = air;
    }

    /** A block has changed. */
    void changed(Cell cell) {
        touch(cell);
        spaces.clear();
    }

    private void touch(Cell cell) {
        // a body is two cells high, and a fence reaches into the cell above it
        for (int y = -1; y <= 1; y++) {
            Cell section = sectionOf(cell.offset(0, y, 0));
            sections.remove(section);
            own.add(section);
        }
    }

    /**
     * Whether a block now in {@code cell} may have cut the air round it in two. When all of that is still one space, the
     * block shuts nobody in wherever they are, and there is no need to look for a way out.
     */
    static boolean divides(Air air, Cell cell) {
        Box round = Box.of(cell.offset(-1, -2, -1), cell.offset(1, 2, 1));
        Set<Cell> left = new HashSet<>();
        for (Cell at : round) {
            if (air.fits(at)) left.add(at);
        }
        if (left.isEmpty()) return false;
        Box reach = round.grow(1);
        Deque<Cell> open = new ArrayDeque<>(List.of(left.iterator().next()));
        Set<Cell> seen = new HashSet<>(open);
        while (!open.isEmpty()) {
            Cell at = open.poll();
            left.remove(at);
            if (left.isEmpty()) return false;
            for (Face face : Face.values()) {
                Cell next = face.step(at);
                if (reach.contains(next) && !seen.contains(next) && air.fits(next)
                        && air.clear(Air.centre(at), Air.centre(next))) {
                    seen.add(next);
                    open.add(next);
                }
            }
        }
        return true;
    }

    Air air() {
        return air;
    }

    static Cell sectionOf(Cell cell) {
        return new Cell(cell.x() >> 3, cell.y() >> 3, cell.z() >> 3);
    }

    private static int index(int x, int y, int z) {
        return (y * SIZE + z) * SIZE + x;
    }

    private static int index(Cell cell) {
        return index(cell.x() & 7, cell.y() & 7, cell.z() & 7);
    }

    private Section section(Cell at) {
        if (base != null && !own.contains(at)) {
            return base.section(at);
        }
        return sections.computeIfAbsent(at, this::read);
    }

    private Section read(Cell at) {
        Section out = new Section();
        Cell low = new Cell(at.x() * SIZE, at.y() * SIZE, at.z() * SIZE);
        boolean[] fits = new boolean[CELLS];
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                boolean below = air.empty(low.offset(x, -1, z)), here = air.empty(low.offset(x, 0, z));
                for (int y = 0; y < SIZE; y++) {
                    boolean above = air.empty(low.offset(x, y + 1, z));
                    int i = index(x, y, z);
                    out.plain[i] = below && here && above;
                    fits[i] = out.plain[i] || air.fits(low.offset(x, y, z));
                    below = here;
                    here = above;
                }
            }
        }
        byte part = 0;
        Deque<Integer> open = new ArrayDeque<>();
        for (int i = 0; i < CELLS; i++) {
            if (!fits[i] || out.parts[i] != 0) {
                continue;
            }
            part++;
            out.parts[i] = part;
            open.add(i);
            while (!open.isEmpty()) {
                int from = open.poll();
                int x = from & 7, z = from >> 3 & 7, y = from >> 6;
                Cell cell = low.offset(x, y, z);
                out.out[part & 0xff] |= !site.contains(cell);
                for (Face face : FACES) {
                    int nx = x + face.dx, ny = y + face.dy, nz = z + face.dz;
                    if (nx < 0 || ny < 0 || nz < 0 || nx >= SIZE || ny >= SIZE || nz >= SIZE) {
                        continue;
                    }
                    int to = index(nx, ny, nz);
                    if (fits[to] && out.parts[to] == 0 && passes(out.plain[from] && out.plain[to], cell, face)) {
                        out.parts[to] = part;
                        open.add(to);
                    }
                }
            }
        }
        return out;
    }

    private boolean passes(boolean plain, Cell from, Face face) {
        return plain || air.clear(Air.centre(from), Air.centre(face.step(from)));
    }

    /** The room a cell is in, or the one a body that is caught there can move into; null for none. */
    private Room room(Cell cell) {
        int part = section(sectionOf(cell)).parts[index(cell)];
        if (part != 0) {
            return new Room(sectionOf(cell), part);
        }
        for (Face face : FACES) {
            Cell next = face.step(cell);
            int beside = section(sectionOf(next)).parts[index(next)];
            if (beside != 0 && air.clear(Air.centre(cell), Air.centre(next))) {
                return new Room(sectionOf(next), beside);
            }
        }
        return null;
    }

    private List<Door> doors(Room room) {
        List<Door> out = new ArrayList<>();
        Section here = section(room.section);
        for (Face face : FACES) {
            Cell there = face.step(room.section);
            Section beside = section(there);
            List<Door> all = here.beside[face.ordinal()] == beside ? here.doors.get(face.ordinal()) : null;
            if (all == null) {
                all = doors(room.section, here, there, beside, face);
                here.beside[face.ordinal()] = beside;
                here.doors.set(face.ordinal(), all);
            }
            for (Door door : all) {
                if (here.parts[index(door.from)] == room.part) {
                    out.add(door);
                }
            }
        }
        return out;
    }

    /** One door for each two rooms that touch, as near the middle of the side as there is one. */
    private List<Door> doors(Cell at, Section here, Cell there, Section beside, Face face) {
        Map<Integer, Door> best = new HashMap<>();
        Map<Integer, Double> off = new HashMap<>();
        for (int a = 0; a < SIZE; a++) {
            for (int b = 0; b < SIZE; b++) {
                int x = face.dx != 0 ? (face.dx > 0 ? SIZE - 1 : 0) : a;
                int y = face.dy != 0 ? (face.dy > 0 ? SIZE - 1 : 0) : face.dx != 0 ? a : b;
                int z = face.dz != 0 ? (face.dz > 0 ? SIZE - 1 : 0) : b;
                Cell from = new Cell(at.x() * SIZE + x, at.y() * SIZE + y, at.z() * SIZE + z);
                Cell into = face.step(from);
                int one = here.parts[index(from)] & 0xff, other = beside.parts[index(into)] & 0xff;
                if (one == 0 || other == 0) {
                    continue;
                }
                double middle = Math.hypot(a - 3.5, b - 3.5);
                int pair = one << 8 | other;
                if (off.getOrDefault(pair, Double.MAX_VALUE) > middle
                        && passes(here.plain[index(from)] && beside.plain[index(into)], from, face)) {
                    off.put(pair, middle);
                    best.put(pair, new Door(new Room(there, beside.parts[index(into)]), from, into));
                }
            }
        }
        return List.copyOf(best.values());
    }

    private boolean outside(Room room) {
        return section(room.section).out[room.part & 0xff];
    }

    /** The space a room belongs to. Looked through from the highest room down: a building grows upwards, so that is mostly the way out. */
    private Space space(Room room) {
        Space known = spaces.get(room);
        if (known != null) {
            return known;
        }
        Map<Room, Room> previous = new HashMap<>();
        PriorityQueue<Room> open = new PriorityQueue<>(Comparator.<Room>comparingInt(r -> -r.section.y())
                .thenComparing(Room::section).thenComparingInt(Room::part));
        previous.put(room, room);
        open.add(room);
        while (!open.isEmpty()) {
            Room at = open.poll();
            Space there = spaces.get(at);
            if (outside(at) || there != null && there.open) {
                Space out = new Space(true, Set.of());
                for (Room way = at; !way.equals(room); way = previous.get(way)) {
                    spaces.put(way, out);
                }
                spaces.put(room, out);
                return out;
            }
            for (Door door : doors(at)) {
                if (previous.putIfAbsent(door.to, at) == null) {
                    open.add(door.to);
                }
            }
        }
        Space closed = new Space(false, new LinkedHashSet<>(previous.keySet()));
        closed.rooms.forEach(r -> spaces.put(r, closed));
        return closed;
    }

    /** Whether a body there can get out of the site. */
    boolean open(Cell cell) {
        if (!site.contains(cell)) {
            return true;
        }
        Room room = room(cell);
        return room != null && space(room).open;
    }

    /** Whether a body can get from one cell to the other. */
    boolean joined(Cell from, Cell to) {
        Room a = room(from), b = room(to);
        if (a == null || b == null) {
            return false;
        }
        Space one = space(a), other = space(b);
        return one.open && other.open || one == other;
    }

    /** Whether something is left to be done in or beside the closed space the cell is in, but for {@code cell} itself. */
    boolean hasWork(Cell in, Layers pending, Cell except) {
        Room room = room(in);
        if (room == null) {
            return false;
        }
        Space space = space(room);
        if (space.open) {
            return false;
        }
        Set<Cell> looked = new HashSet<>();
        for (Room each : space.rooms) {
            for (int i = -1; i < FACES.length; i++) {
                Cell section = i < 0 ? each.section : FACES[i].step(each.section);
                if (!looked.add(section)) {
                    continue;
                }
                for (Cell left : pending.section(section)) {
                    if (!left.equals(except) && beside(left, space)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean beside(Cell cell, Space space) {
        for (Face face : FACES) {
            Cell next = face.step(cell);
            for (Cell feet : new Cell[] {next, next.offset(0, -1, 0)}) {
                int part = section(sectionOf(feet)).parts[index(feet)];
                if (part != 0 && space.rooms.contains(new Room(sectionOf(feet), part))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A way from the body to a cell: from room to room, and only within each of them cell by cell. {@code flown} is the air with
     * the others in it; where one of them is in a door, another way is taken.
     */
    Optional<List<Cell>> way(Air flown, Vec from, Cell to) {
        Cell start = from.cell();
        Room first = room(start), last = room(to);
        if (first == null || last == null || !flown.fits(to)) {
            return Optional.empty();
        }
        Set<Cell> shut = new HashSet<>();
        for (int i = 0; i < DETOURS; i++) {
            List<Door> doors = doors(first, last, shut);
            if (doors == null) {
                return Optional.empty();
            }
            List<Cell> path = new ArrayList<>();
            Vec at = from;
            boolean through = true;
            for (int d = 0; d <= doors.size() && through; d++) {
                Cell goal = d < doors.size() ? doors.get(d).into : to;
                Optional<List<Cell>> piece = piece(flown, at, goal);
                through = piece.isPresent();
                if (through) {
                    List<Cell> cells = piece.get();
                    path.addAll(path.isEmpty() ? cells : cells.subList(1, cells.size()));
                    at = Air.centre(goal);
                } else if (d == doors.size()) {
                    return Optional.empty();
                } else {
                    shut.add(goal);
                }
            }
            if (through) {
                return Optional.of(path);
            }
        }
        return Optional.empty();
    }

    private static Optional<List<Cell>> piece(Air air, Vec from, Cell goal) {
        return FlyPath.search(air, from, goal::equals, c -> Math.abs(c.x() - goal.x()) + Math.abs(c.y() - goal.y())
                + Math.abs(c.z() - goal.z()), 2 * CELLS).path();
    }

    /** What {@code find} has to say of the first section, by how far a body has to fly to it, that it has anything to say of. */
    <T> Optional<T> nearest(Cell from, Function<Room, Optional<T>> find) {
        Room first = room(from);
        if (first == null) {
            return Optional.empty();
        }
        Deque<Room> open = new ArrayDeque<>(List.of(first));
        Set<Room> seen = new HashSet<>(open);
        while (!open.isEmpty()) {
            Room room = open.poll();
            Optional<T> found = find.apply(room);
            if (found.isPresent()) {
                return found;
            }
            for (Door door : doors(room)) {
                if (near(door.to.section) && seen.add(door.to)) {
                    open.add(door.to);
                }
            }
        }
        return Optional.empty();
    }

    /** The nearest place in the open round a cell, at most {@code far} sections away; null when all is shut there. */
    Cell nearestOpen(Cell cell, int far) {
        Cell section = sectionOf(cell);
        Cell best = null;
        for (int ring = 0; ring <= far; ring++) {
            boolean last = best != null; // a cell of the next ring can still be nearer than one in the corner of this
            for (Cell at : Box.of(section, section).grow(ring)) {
                int off = Math.max(Math.abs(at.x() - section.x()), Math.max(Math.abs(at.y() - section.y()), Math.abs(at.z() - section.z())));
                if (off != ring) {
                    continue;
                }
                byte[] parts = section(at).parts;
                for (int i = 0; i < CELLS; i++) {
                    if (parts[i] == 0) {
                        continue;
                    }
                    Cell c = new Cell(at.x() * SIZE + (i & 7), at.y() * SIZE + (i >> 6), at.z() * SIZE + (i >> 3 & 7));
                    if ((best == null || steps(c, cell) < steps(best, cell)) && open(c)) {
                        best = c;
                    }
                }
            }
            if (last) {
                break;
            }
        }
        return best;
    }

    static int steps(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
    }

    /** The section a cell is in and all that touch it. */
    static List<Cell> around(Cell cell) {
        Cell section = sectionOf(cell);
        List<Cell> out = new ArrayList<>();
        Box.of(section, section).grow(1).forEach(out::add);
        return out;
    }

    /** Whether all of the section a room is in lies in a box. */
    static boolean inside(Room room, Box box) {
        Cell from = new Cell(room.section.x() * SIZE, room.section.y() * SIZE, room.section.z() * SIZE);
        return box.contains(from) && box.contains(from.offset(SIZE - 1, SIZE - 1, SIZE - 1));
    }

    /** The section of a room and the six beside it. */
    static List<Cell> round(Room room) {
        List<Cell> out = new ArrayList<>(List.of(room.section));
        for (Face face : FACES) {
            out.add(face.step(room.section));
        }
        return out;
    }

    /** The cells of a room. */
    List<Cell> cells(Room room) {
        Section section = section(room.section);
        List<Cell> out = new ArrayList<>();
        for (int i = 0; i < CELLS; i++) {
            if (section.parts[i] == room.part) {
                out.add(new Cell(room.section.x() * SIZE + (i & 7), room.section.y() * SIZE + (i >> 6), room.section.z() * SIZE + (i >> 3 & 7)));
            }
        }
        return out;
    }

    private record Way(Room room, double cost, double total) {}

    private static double apart(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
    }

    /** The doors to go through, by the shortest way over the rooms; null when there is none. */
    private List<Door> doors(Room from, Room to, Set<Cell> shut) {
        Map<Room, Double> best = new HashMap<>();
        Map<Room, Door> by = new HashMap<>();
        Map<Room, Room> previous = new HashMap<>();
        PriorityQueue<Way> open = new PriorityQueue<>(Comparator.comparingDouble(Way::total));
        open.add(new Way(from, 0, apart(from.section, to.section)));
        best.put(from, 0.0);
        while (!open.isEmpty()) {
            Way way = open.poll();
            if (way.cost > best.get(way.room)) {
                continue;
            }
            if (way.room.equals(to)) {
                List<Door> out = new ArrayList<>();
                for (Room at = to; !at.equals(from); at = previous.get(at)) {
                    out.add(0, by.get(at));
                }
                return out;
            }
            for (Door door : doors(way.room)) {
                double cost = way.cost + 1;
                if (!shut.contains(door.into) && cost < best.getOrDefault(door.to, Double.MAX_VALUE)
                        && near(door.to.section)) {
                    best.put(door.to, cost);
                    by.put(door.to, door);
                    previous.put(door.to, way.room);
                    open.add(new Way(door.to, cost, cost + apart(door.to.section, to.section)));
                }
            }
        }
        return null;
    }

    /** The open country is endless: a way goes no further out than some sections round the site. */
    private boolean near(Cell section) {
        return site.grow(3 * SIZE).contains(new Cell(section.x() * SIZE + 4, section.y() * SIZE + 4, section.z() * SIZE + 4));
    }
}
