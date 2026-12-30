package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * When the water and lava of a build go in. Wet cells that touch are one basin: it is poured once what keeps it in
 * stands, bottom layer first. A water cell between two sources fills by itself, which the inside of a deep pool has to:
 * there is no block in it to pour against. One that does not after a while is poured like the others.
 */
final class Basins {
    /** What a cell waits for that becomes a source by itself. */
    static final String FILLS = "fills_itself";
    private static final List<Face> ACROSS = List.of(Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST);
    /** This many sources beside a cell make it one. */
    private static final int PAIR = 2;
    /** Water moves every 5 ticks: when no more of it has filled for this long, no more will. */
    private static final int RESTS = 40;
    /** They stand on the water or beside it, so it cannot wait for them. */
    private static final Set<String> AFTER_WATER = Set.of("minecraft:lily_pad", "minecraft:sugar_cane");

    private static final class Basin {
        final List<Cell> wet = new ArrayList<>();
        final Set<Cell> walls = new HashSet<>();
        /** What is to be done with these may have changed: only they are looked at again, as a lake has many cells. */
        final Set<Cell> stale = new HashSet<>();
        /** The walls that do not stand yet. */
        final Set<Cell> open = new HashSet<>();
        /** The cells still to be poured, by height. */
        final TreeMap<Integer, Set<Cell>> pouring = new TreeMap<>();
    }

    private final Map<Cell, String> targets;
    private final WorldView view;
    private final BlockTable table;
    private final Map<Cell, Basin> basins = new HashMap<>();
    /** The basins a cell is in or keeps in. */
    private final Map<Cell, Set<Basin>> beside = new HashMap<>();
    private final List<Basin> all = new ArrayList<>();
    /** Should have filled by themselves and did not. */
    private final Set<Cell> dry = new HashSet<>();
    /** What was still filling when last asked and when that was, and since when it has been the same. */
    private Set<Cell> filling = Set.of();
    private long asked, since;

    Basins(Map<Cell, String> targets, WorldView view, BlockTable table) {
        this.targets = targets;
        this.view = view;
        this.table = table;
        targets.forEach((cell, want) -> {
            if (wet(want) && !basins.containsKey(cell)) {
                Basin basin = flood(cell);
                all.add(basin);
                basin.stale.addAll(basin.wet);
                basin.stale.addAll(basin.walls);
                basin.wet.forEach(c -> beside.computeIfAbsent(c, at -> new HashSet<>()).add(basin));
                basin.walls.forEach(c -> beside.computeIfAbsent(c, at -> new HashSet<>()).add(basin));
            }
        });
    }

    private boolean wet(String want) {
        return want != null && table.fluid(want) != BlockTable.Fluid.NONE;
    }

    private static boolean lava(String want) {
        return BlockState.name(want).equals(Step.LAVA);
    }

    private Basin flood(Cell from) {
        Basin basin = new Basin();
        boolean lava = lava(targets.get(from));
        Deque<Cell> open = new ArrayDeque<>(List.of(from));
        basins.put(from, basin);
        while (!open.isEmpty()) {
            Cell at = open.poll();
            basin.wet.add(at);
            if (Step.stands(targets.get(at))) {
                basin.walls.add(at); // the block first, then the water in it
            }
            for (Face face : Face.values()) {
                Cell next = face.step(at);
                String want = targets.get(next);
                if (want == null) {
                    continue;
                }
                if (wet(want) && lava(want) == lava) {
                    if (basins.putIfAbsent(next, basin) == null) {
                        open.add(next);
                    }
                } else if (face != Face.UP && keepsIn(want)) {
                    basin.walls.add(next);
                }
            }
        }
        return basin;
    }

    private boolean keepsIn(String want) {
        BlockState state = BlockState.parse(want);
        return !BlockState.isAir(want) && !wet(want) && !AFTER_WATER.contains(state.name())
                && !Tend.struck(state) && !Lights.away(want);
    }

    /** What is to be done with the cell may have changed. */
    void changed(Cell cell) {
        beside.getOrDefault(cell, Set.of()).forEach(basin -> basin.stale.add(cell));
    }

    /** Why this step has to wait for water, or the water for something else; null when it need not. */
    String waitsFor(Cell cell, Step step, Layers pending) {
        if (!step.pours()) {
            return thirsty(cell, step, pending) ? "water_first" : null;
        }
        Basin basin = basins.get(cell);
        if (basin == null) {
            return null;
        }
        update(basin, pending);
        if (!basin.open.isEmpty()) {
            return "walls";
        }
        if (!basin.pouring.isEmpty() && cell.y() > basin.pouring.firstKey()) {
            return "lower_water";
        }
        return !dry.contains(cell) && fills(cell) ? FILLS : null;
    }

    private void update(Basin basin, Layers pending) {
        for (Cell cell : basin.stale) {
            Step step = pending.get(cell);
            if (basin.walls.contains(cell) && step != null && step.kind() != Step.Kind.USE && step.kind() != Step.Kind.FILL) {
                basin.open.add(cell);
            } else {
                basin.open.remove(cell);
            }
            if (pours(step) && basins.get(cell) == basin) {
                basin.pouring.computeIfAbsent(cell.y(), y -> new HashSet<>()).add(cell);
            } else if (basin.pouring.containsKey(cell.y())) {
                basin.pouring.get(cell.y()).remove(cell);
                if (basin.pouring.get(cell.y()).isEmpty()) {
                    basin.pouring.remove(cell.y());
                }
            }
        }
        basin.stale.clear();
    }

    /** All cells still to be poured. */
    Stream<Cell> pouring(Layers pending) {
        all.forEach(basin -> update(basin, pending));
        return all.stream().flatMap(basin -> basin.pouring.values().stream()).flatMap(Set::stream);
    }

    private static boolean pours(Step step) {
        return step != null && step.pours();
    }

    /** Cane grows beside water only, and seagrass grows tall only into water. */
    private boolean thirsty(Cell cell, Step step, Layers pending) {
        String want = targets.get(cell);
        if (want == null) {
            return false;
        }
        String name = BlockState.name(want);
        if (name.equals("minecraft:sugar_cane") && step.kind() == Step.Kind.PLACE) {
            Cell soil = cell.offset(0, -1, 0);
            return ACROSS.stream().anyMatch(side -> pours(pending.get(side.step(soil))));
        }
        return name.equals("minecraft:tall_seagrass") && step.kind() == Step.Kind.USE
                && pours(pending.get(cell.offset(0, 1, 0)));
    }

    /** Two sources stand beside it over something that holds water: it becomes one too. */
    private boolean fills(Cell cell) {
        String want = targets.get(cell);
        if (lava(want) || Step.stands(want) || !table.replaceable(String.valueOf(view.state(cell)))) {
            return false;
        }
        Cell below = cell.offset(0, -1, 0);
        String floor = view.state(below);
        return ACROSS.stream().filter(side -> source(side.step(cell))).count() >= PAIR
                && floor != null && (source(below) || table.fullCube(floor));
    }

    private boolean source(Cell cell) {
        return still(view.state(cell));
    }

    /** Nothing in the cell to pour against yet, but by the plan two sources will stand beside it and fill it. */
    boolean mayFill(Cell cell) {
        String want = targets.get(cell);
        Cell below = cell.offset(0, -1, 0);
        String floor = targets.getOrDefault(below, view.state(below));
        return !dry.contains(cell) && !lava(want) && !Step.stands(want) && floor != null && (still(floor) || table.fullCube(floor))
                && ACROSS.stream().map(side -> targets.get(side.step(cell))).filter(this::still).count() >= PAIR;
    }

    private boolean still(String state) {
        return state != null && table.fluid(state) == BlockTable.Fluid.WATER;
    }

    /**
     * Nothing else can be done, but these cells are still filling. Those the water misses are poured. That others fill meanwhile
     * tells that it still rises; that it moves does not, as a machine in it may stir it for good.
     */
    boolean rising(List<Cell> left, long now) {
        if (now - asked > RESTS || !filling.equals(Set.copyOf(left))) {
            filling = Set.copyOf(left);
            since = now;
        }
        asked = now;
        if (now - since >= RESTS) {
            dry.addAll(left);
        }
        return !left.isEmpty();
    }
}
