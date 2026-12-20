package com.vulpine.mcb.core.arena.design;

import com.vulpine.mcb.core.arena.plan.Grid;
import com.vulpine.mcb.core.arena.plan.Light;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.arena.plan.Walker;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects fills and markers for one design. The local origin is the min corner (0, 0, 0). Floors are two thick, so the
 * floor surface is {@code y=1} and feet stand at {@code y=2} (or {@code feet}); the roof is two thick, so the highest
 * interior row is {@code size.y - 3}. A design builds in this order: shell, floor, features (later fills win), markers,
 * lights. A quarter-turn context ({@link #rotated}) lets a design draw one arm and repeat it.
 */
public final class Builder {
    public static final String LANTERN = "minecraft:lantern[hanging=true]";

    private static final String[] CLOCKWISE = {"north", "east", "south", "west"};
    private static final Map<String, int[]> DIRS = Map.of(
            "north", new int[] {0, -1}, "east", new int[] {1, 0}, "south", new int[] {0, 1}, "west", new int[] {-1, 0});

    private final String name;
    private final Cell size;
    private final int feet;
    private final int top;
    private final List<Plan.Fill> fills = new ArrayList<>();
    private final Map<String, Plan.Team> teams = new LinkedHashMap<>();
    private final List<Cell> mobSpawns = new ArrayList<>();
    private Cell spectator;
    private int turns;
    private int centreX, centreZ;

    public Builder(String name, Cell size) {
        this(name, size, 2);
    }

    public Builder(String name, Cell size, int feet) {
        this.name = name;
        this.size = size;
        this.feet = feet;
        this.top = size.y() - 3;
        fills.addAll(new Plan.Fill(new Cell(0, 0, 0), new Cell(size.x() - 1, size.y() - 1, size.z() - 1), PlanLimits.AIR)
                .split(PlanLimits.MAX_FILL_VOLUME));
    }

    public int feet() {
        return feet;
    }

    public int top() {
        return top;
    }

    public Cell spectator() {
        return spectator;
    }

    public List<Plan.Fill> fills() {
        return Collections.unmodifiableList(fills);
    }

    // --- rotation: draw one arm, repeat it a quarter turn at a time -----------

    /** Runs {@code body} with everything drawn turned {@code turns} quarter turns clockwise about (cx, cz). */
    public void rotated(int turns, int cx, int cz, Runnable body) {
        int beforeTurns = this.turns, beforeX = centreX, beforeZ = centreZ;
        this.turns = Math.floorMod(turns, 4);
        this.centreX = cx;
        this.centreZ = cz;
        try {
            body.run();
        } finally {
            this.turns = beforeTurns;
            this.centreX = beforeX;
            this.centreZ = beforeZ;
        }
    }

    private int[] rotateXz(int x, int z) {
        for (int i = 0; i < turns; i++) {
            int nx = centreX - (z - centreZ), nz = centreZ + (x - centreX);
            x = nx;
            z = nz;
        }
        return new int[] {x, z};
    }

    public String facing(String direction) {
        for (int i = 0; i < 4; i++) if (CLOCKWISE[i].equals(direction)) return CLOCKWISE[(i + turns) % 4];
        throw new IllegalArgumentException("not a direction: " + direction);
    }

    /** A marker position in the current rotation. */
    public Cell at(int x, int y, int z) {
        int[] r = rotateXz(x, z);
        return new Cell(r[0], y, r[1]);
    }

    // --- fills ----------------------------------------------------------------

    private static String fmt(int x, int y, int z) {
        return "[" + x + ", " + y + ", " + z + "]";
    }

    private void add(int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        int lx = Math.min(x0, x1), ly = Math.min(y0, y1), lz = Math.min(z0, z1);
        int hx = Math.max(x0, x1), hy = Math.max(y0, y1), hz = Math.max(z0, z1);
        if (lx < 0 || ly < 0 || lz < 0 || hx >= size.x() || hy >= size.y() || hz >= size.z()) {
            throw new IllegalArgumentException(
                    name + ": fill " + fmt(lx, ly, lz) + ".." + fmt(hx, hy, hz) + " leaves the bounds " + fmt(size.x(), size.y(), size.z()));
        }
        fills.addAll(new Plan.Fill(new Cell(lx, ly, lz), new Cell(hx, hy, hz), block).split(PlanLimits.MAX_FILL_VOLUME));
    }

    public void box(int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        int[] a = rotateXz(x0, z0), b = rotateXz(x1, z1);
        add(a[0], y0, a[1], b[0], y1, b[1], block);
    }

    public void point(int x, int y, int z, String block) {
        box(x, y, z, x, y, z, block);
    }

    public void scatter(int[][] points, int y, String block) {
        for (int[] p : points) point(p[0], y, p[1], block);
    }

    /** Fills the whole bounds solid, then carves the interior back to air. */
    public void shell(String block, int x0, int y0, int z0, int x1, int y1, int z1) {
        shell(block);
        box(x0, y0, z0, x1, y1, z1, PlanLimits.AIR);
    }

    public void shell(String block) {
        box(0, 0, 0, size.x() - 1, size.y() - 1, size.z() - 1, block);
    }

    /** Cells whose centre is within {@code r} of (cx, cz). */
    public void disc(int cx, int cz, double r, int y0, int y1, String block) {
        disc(cx, cz, r, y0, y1, block, Double.NaN);
    }

    /** Cells within {@code r} of (cx, cz) and no closer than {@code inner}. */
    public void disc(int cx, int cz, double r, int y0, int y1, String block, double inner) {
        int reach = (int) Math.ceil(r);
        for (int x = cx - reach; x <= cx + reach; x++) {
            int run = Integer.MIN_VALUE;
            for (int z = cz - reach; z <= cz + reach + 1; z++) {
                int d2 = (x - cx) * (x - cx) + (z - cz) * (z - cz);
                boolean inside = z <= cz + reach && d2 <= r * r && (Double.isNaN(inner) || d2 >= inner * inner);
                if (inside && run == Integer.MIN_VALUE) run = z;
                if (!inside && run != Integer.MIN_VALUE) {
                    box(x, y0, run, x, y1, z - 1, block);
                    run = Integer.MIN_VALUE;
                }
            }
        }
    }

    /** A flush trim ring around the outer walls, {@code inset} cells in from the bounds. */
    public void band(int y, String block, int inset) {
        int lo = inset, hiX = size.x() - 1 - inset, hiZ = size.z() - 1 - inset;
        box(lo, y, lo, hiX, y, lo, block);
        box(lo, y, hiZ, hiX, y, hiZ, block);
        box(lo, y, lo, lo, y, hiZ, block);
        box(hiX, y, lo, hiX, y, hiZ, block);
    }

    public void banner(int x, int y, int z, String color, String facing) {
        point(x, y, z, "minecraft:" + color + "_wall_banner[facing=" + facing(facing) + "]");
    }

    /** A blank wall sign facing {@code facing} (the mod writes its text). */
    public void wallSign(int x, int y, int z, String wood, String facing) {
        point(x, y, z, "minecraft:" + wood + "_wall_sign[facing=" + facing(facing) + "]");
    }

    /** A button on a wall, facing {@code facing}. */
    public void button(int x, int y, int z, String material, String facing) {
        point(x, y, z, "minecraft:" + material + "_button[face=wall,facing=" + facing(facing) + "]");
    }

    // --- cover ----------------------------------------------------------------

    public void pillar(int x, int z, int y0, int y1, String block) {
        pillar(x, z, y0, y1, block, 2, new int[0], "minecraft:glowstone");
    }

    public void pillar(int x, int z, int y0, int y1, String block, int[] lightYs, String lightBlock) {
        pillar(x, z, y0, y1, block, 2, lightYs, lightBlock);
    }

    /** A floor-to-ceiling pillar, with glowing bands at {@code lightYs}. */
    public void pillar(int x, int z, int y0, int y1, String block, int size, int[] lightYs, String lightBlock) {
        box(x, y0, z, x + size - 1, y1, z + size - 1, block);
        for (int y : lightYs) box(x, y, z, x + size - 1, y, z + size - 1, lightBlock);
    }

    /** A cover wall. Two-high walls end in one-block steps so the top stays reachable. */
    public void lowWall(int x0, int z0, int x1, int z1, int feet, String block, int height) {
        if (x0 != x1 && z0 != z1) throw new IllegalArgumentException("a low wall runs along one axis");
        if (height != 1 && height != 2) throw new IllegalArgumentException("a low wall is 1 or 2 blocks high");
        if (height == 2 && Math.abs(x1 - x0) + Math.abs(z1 - z0) < 2) {
            throw new IllegalArgumentException("a two-high wall needs at least 3 cells for its steps");
        }
        box(x0, feet, z0, x1, feet + height - 1, z1, block);
        if (height == 2) {
            point(x0, feet + 1, z0, PlanLimits.AIR);
            point(x1, feet + 1, z1, PlanLimits.AIR);
        }
    }

    /**
     * Climbs {@code rise} blocks, one per cell, going {@code direction} from the start (the lowest step). The ramp
     * widens towards +x (north/south) or +z (east/west); {@code floorTop} is the y of the floor surface it starts from.
     */
    public void stairRamp(int startX, int startZ, String direction, int width, int rise, int floorTop, String block, String stairs) {
        int[] d = DIRS.get(direction);
        if (d == null) throw new IllegalArgumentException("not a direction: " + direction);
        int crossX = Math.abs(d[1]), crossZ = Math.abs(d[0]);
        String facing = facing(direction);
        for (int i = 0; i < rise; i++) {
            int x = startX + d[0] * i, z = startZ + d[1] * i;
            int farX = x + crossX * (width - 1), farZ = z + crossZ * (width - 1);
            box(x, floorTop + 1, z, farX, floorTop + rise, farZ, PlanLimits.AIR);
            if (i > 0) box(x, floorTop + 1, z, farX, floorTop + i, farZ, block);
            box(x, floorTop + 1 + i, z, farX, floorTop + 1 + i, farZ, stairs + "[facing=" + facing + "]");
        }
    }

    /**
     * A raised spectator box sealed by solid wall, with a glass window onto the floor. {@code inner} and {@code window}
     * are {x0, z0, x1, z1}; {@code wallBox} (same shape) is first filled solid with {@code wall} (null to skip it when
     * the surrounding mass is already solid). Returns the spectator's feet cell.
     */
    public Cell gallery(int[] inner, int raiseBy, int[] window, String wall, int[] wallBox, String glass) {
        int floor = feet + raiseBy;
        if (wall != null && wallBox != null) box(wallBox[0], feet, wallBox[1], wallBox[2], top, wallBox[3], wall);
        box(inner[0], floor, inner[1], inner[2], top, inner[3], PlanLimits.AIR);
        box(window[0], floor + 1, window[1], window[2], floor + 3, window[3], glass);
        int midZ = Math.floorDiv(inner[1] + inner[3], 2);
        for (int x : new int[] {inner[0] + 1, inner[2] - 1}) point(x, top, midZ, LANTERN);
        return new Cell(Math.floorDiv(inner[0] + inner[2], 2), floor, midZ);
    }

    public Cell gallery(int[] inner, int raiseBy, int[] window) {
        return gallery(inner, raiseBy, window, null, null, "minecraft:glass");
    }

    /** A gallery set into the north wall, centred on {@code cx} and looking south. */
    public Cell galleryNorth(int cx, int width, int depth, int raiseBy, String wall, int windowDepth) {
        int front = 2 + depth;
        spectator = gallery(
                new int[] {cx - width, 2, cx + width, front - 1},
                raiseBy,
                new int[] {cx - width + 1, front, cx + width - 1, front + windowDepth - 1},
                wall,
                new int[] {cx - width - 1, 2, cx + width + 1, front},
                "minecraft:glass");
        return spectator;
    }

    public Cell galleryNorth(int cx, int width, int depth, int raiseBy, String wall) {
        return galleryNorth(cx, width, depth, raiseBy, wall, 1);
    }

    public void setSpectator(Cell cell) {
        spectator = cell;
    }

    // --- markers --------------------------------------------------------------

    public void team(String name, List<Cell> pads, Cell entry) {
        teams.put(name, new Plan.Team(List.copyOf(pads), entry));
    }

    public void spawns(Cell... cells) {
        mobSpawns.addAll(List.of(cells));
    }

    /** Marks a 3x3 mob portal in the floor and registers the spawn point. */
    public void spawnPad(Cell cell, String floor, String centre) {
        box(cell.x() - 1, cell.y() - 1, cell.z() - 1, cell.x() + 1, cell.y() - 1, cell.z() + 1, floor);
        point(cell.x(), cell.y() - 1, cell.z(), centre);
        mobSpawns.add(at(cell.x(), cell.y(), cell.z()));
    }

    // --- plan and lights ------------------------------------------------------

    public Plan toPlan(Plan.Capacity capacity) {
        return toPlan(capacity, null);
    }

    public Plan toPlan(Plan.Capacity capacity, Cell spectatorOverride) {
        Cell s = spectatorOverride != null ? spectatorOverride : spectator != null ? spectator : new Cell(0, 0, 0);
        return new Plan(PlanLimits.SCHEMA, name, size, List.copyOf(fills), new LinkedHashMap<>(teams), List.copyOf(mobSpawns), s,
                capacity, null);
    }

    /** The grid of what has been drawn so far (markers aside). */
    public Grid grid() {
        return Grid.of(toPlan(new Plan.Capacity(1, 1, 0), new Cell(0, 0, 0)));
    }

    public void hangLanterns(int[][] points) {
        hangLanterns(points, top);
    }

    /** Hangs lanterns from the ceiling at the given (x, z) where the cell at {@code y} is free and the one above solid. */
    public void hangLanterns(int[][] points, int y) {
        Grid grid = grid();
        for (int[] p : points) {
            int[] r = rotateXz(p[0], p[1]);
            if (grid.inBounds(r[0], y + 1, r[1]) && !grid.isSolid(r[0], y, r[1]) && grid.isSolid(r[0], y + 1, r[1])) {
                add(r[0], y, r[1], r[0], y, r[1], LANTERN);
            }
        }
    }

    public void ensureLight(String block) {
        ensureLight(block, PlanLimits.MIN_LIGHT, 12);
    }

    /** Tops up darkness with flush floor lamps: the darkest spots first, a few blocks apart. */
    public void ensureLight(String block, int minLevel, int rounds) {
        for (int round = 0; round < rounds; round++) {
            Grid grid = grid();
            byte[] light = Light.levels(grid);
            record Dark(int level, Cell cell) {}
            List<Dark> dark = new ArrayList<>();
            for (Cell cell : grid.standable(Walker.PLAYER)) {
                int level = light[grid.idx(cell.x(), cell.y(), cell.z())];
                String below = grid.base(cell.x(), cell.y() - 1, cell.z());
                if (level < minLevel && !below.endsWith("stairs") && !below.endsWith("slab")) dark.add(new Dark(level, cell));
            }
            if (dark.isEmpty()) return;
            dark.sort(Comparator.comparingInt(Dark::level).thenComparing(Dark::cell));
            List<Cell> chosen = new ArrayList<>();
            for (Dark d : dark) {
                Cell cell = d.cell();
                boolean apart = true;
                for (Cell c : chosen) {
                    if (!(Math.abs(cell.x() - c.x()) + Math.abs(cell.z() - c.z()) > 4 || cell.y() != c.y())) {
                        apart = false;
                        break;
                    }
                }
                if (apart) chosen.add(cell);
            }
            for (Cell c : chosen) add(c.x(), c.y() - 1, c.z(), c.x(), c.y() - 1, c.z(), block);
        }
        throw new IllegalStateException(name + ": could not light every floor cell in " + rounds + " rounds");
    }
}
