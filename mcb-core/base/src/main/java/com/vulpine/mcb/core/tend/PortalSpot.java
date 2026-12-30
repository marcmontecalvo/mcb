package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * A place for a nether portal of the smallest size, two wide and three high, its sill level with the ground so that one walks
 * in. The frame is ten obsidian, without its corners but for one at the top: the row above has nothing else to be placed
 * against, and any block will do for it.
 *
 * @param sill the first of the two cells one stands in
 * @param axis {@code x} or {@code z}: the way the portal is wide
 */
public record PortalSpot(Cell sill, String axis) {
    public static final int OBSIDIAN_NEEDED = 10;
    private static final int WIDTH = 2, HEIGHT = 3;
    private static final String OBSIDIAN = "minecraft:obsidian";
    /** Ground anybody digs without asking whose it is. */
    private static final Set<String> GROUND = Set.of("minecraft:stone", "minecraft:granite", "minecraft:diorite", "minecraft:andesite", "minecraft:tuff",
        "minecraft:calcite", "minecraft:deepslate", "minecraft:sandstone", "minecraft:red_sandstone", "minecraft:dirt", "minecraft:coarse_dirt",
        "minecraft:rooted_dirt", "minecraft:grass_block", "minecraft:podzol", "minecraft:mycelium", "minecraft:clay", "minecraft:mud",
        "minecraft:snow_block", "minecraft:sand", "minecraft:red_sand", "minecraft:gravel", "minecraft:netherrack", "minecraft:soul_sand",
        "minecraft:soul_soil", "minecraft:basalt", "minecraft:blackstone", "minecraft:crimson_nylium", "minecraft:warped_nylium",
        "minecraft:nether_wart_block", "minecraft:warped_wart_block", "minecraft:end_stone");
    /** Of that, what comes down when the frame's side is dug out under it. */
    private static final Set<String> FALLS = Set.of("minecraft:sand", "minecraft:red_sand", "minecraft:gravel");
    /** And what is not quite a block high. */
    private static final Set<String> LOWER = Set.of("minecraft:soul_sand", "minecraft:mud");
    /** What grows on it, and goes with one stroke. */
    private static final Set<String> GROWTH = Set.of("minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern", "minecraft:large_fern",
        "minecraft:dead_bush", "minecraft:bush", "minecraft:short_dry_grass", "minecraft:tall_dry_grass", "minecraft:dandelion", "minecraft:poppy",
        "minecraft:azure_bluet", "minecraft:oxeye_daisy", "minecraft:cornflower", "minecraft:snow", "minecraft:crimson_roots",
        "minecraft:warped_roots", "minecraft:nether_sprouts", "minecraft:crimson_fungus", "minecraft:warped_fungus", "minecraft:brown_mushroom",
        "minecraft:red_mushroom", "minecraft:leaf_litter");
    private static final int[][] AROUND = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /** The cell {@code along} the portal, {@code up} and {@code out} of its plane from the sill. */
    private Cell at(int along, int up, int out) {
        return axis.equals("x") ? sill.offset(along, up, out) : sill.offset(out, up, along);
    }

    /** The cells of the portal itself. */
    public Set<Cell> inside() {
        var cells = new LinkedHashSet<Cell>();
        for (int up = 0; up < HEIGHT; up++) for (int along = 0; along < WIDTH; along++) cells.add(at(along, up, 0));
        return cells;
    }

    /** The obsidian round it. */
    public Set<Cell> border() {
        var cells = new LinkedHashSet<Cell>();
        for (int along = 0; along < WIDTH; along++) {
            cells.add(at(along, -1, 0));
            cells.add(at(along, HEIGHT, 0));
        }
        for (int up = 0; up < HEIGHT; up++) {
            cells.add(at(-1, up, 0));
            cells.add(at(WIDTH, up, 0));
        }
        return cells;
    }

    /** The corner the row above is placed against. */
    public Cell corner() {
        return at(-1, HEIGHT, 0);
    }

    /** The room to step in from both sides. */
    public Set<Cell> beside() {
        var cells = new LinkedHashSet<Cell>();
        for (int up = 0; up < HEIGHT - 1; up++) for (int along = 0; along < WIDTH; along++) {
            cells.add(at(along, up, -1));
            cells.add(at(along, up, 1));
        }
        return cells;
    }

    /** The cells right in front of it, on both sides, as a walk to them is told ({@link #feet}). */
    public Set<Cell> fronts(Function<Cell, String> world) {
        var cells = new LinkedHashSet<Cell>();
        for (Cell c : beside()) if (c.y() == sill.y()) cells.addAll(feet(c, world));
        return cells;
    }

    /** Where the feet of a body are that stands in this cell: on ground that is not a full block high they are in the cell under it. */
    public static Set<Cell> feet(Cell c, Function<Cell, String> world) {
        String under = world.apply(c.offset(0, -1, 0));
        return under != null && LOWER.contains(BlockState.name(under)) ? Set.of(c, c.offset(0, -1, 0)) : Set.of(c);
    }

    /** The lowest corner of the {@link #drawing}. */
    public Cell origin() {
        return at(-1, -1, -1);
    }

    /** There is rock in its corner already, which the row above can be placed against as well. */
    public boolean cornered(Function<Cell, String> world) {
        String state = world.apply(corner());
        return state != null && GROUND.contains(BlockState.name(state)) && !FALLS.contains(BlockState.name(state));
    }

    /** The build file: the frame with {@code corner} (a block; null where it stays as it is) in its one corner, the portal in it and the room beside it. Every other cell stays as it is. */
    public Map<String, Object> drawing(String corner) {
        int wide = WIDTH + 2, high = HEIGHT + 2, deep = 3;
        boolean x = axis.equals("x");
        int sx = x ? wide : deep, sz = x ? deep : wide;
        var kinds = new LinkedHashMap<Cell, Integer>();
        beside().forEach(c -> kinds.put(c, 0));
        border().forEach(c -> kinds.put(c, 2));
        if (corner != null) kinds.put(corner(), corner.equals(OBSIDIAN) ? 2 : 4);
        inside().forEach(c -> kinds.put(c, 3));
        byte[] raw = new byte[2 * sx * high * sz];
        int i = 0;
        for (int dy = 0; dy < high; dy++) for (int dz = 0; dz < sz; dz++) for (int dx = 0; dx < sx; dx++, i += 2) {
            raw[i] = (byte) (int) kinds.getOrDefault(origin().offset(dx, dy, dz), 1);
        }
        var palette = List.of("minecraft:air", "minecraft:structure_void", OBSIDIAN, PortalFrame.PORTAL + "[axis=" + axis + "]");
        return Map.of("schema", 1, "size", List.of(sx, high, sz),
            "palette", corner == null || corner.equals(OBSIDIAN) ? palette : Stream.concat(palette.stream(), Stream.of(corner)).toList(),
            "blocks", Base64.getEncoder().encodeToString(raw));
    }

    /** The build file of one cell with nothing in it: what breaks a block. */
    public static Map<String, Object> nothing() {
        return Map.of("schema", 1, "size", List.of(1, 1, 1), "palette", List.of("minecraft:air"), "blocks", Base64.getEncoder().encodeToString(new byte[2]));
    }

    /** What it stands on: the ground under the frame's sides, under its foot (which takes the place of two of them) and before it on both sides. */
    public Set<Cell> floor() {
        var cells = new LinkedHashSet<Cell>();
        for (int along = -1; along <= WIDTH; along++) cells.add(at(along, -1, 0));
        for (int along = 0; along < WIDTH; along++) for (int out = -1; out <= 1; out += 2) cells.add(at(along, -1, out));
        return cells;
    }

    /** How many blocks of its {@link #floor} are missing where all of the rest is clear, over a cave say; -1 when it cannot stand there. */
    public int lays(Function<Cell, String> world) {
        int lays = 0;
        for (Cell c : floor()) {
            String state = world.apply(c);
            if (state == null || fluid(world.apply(c.offset(0, -1, 0)))) return -1;
            if (BlockState.isAir(state)) lays++;
            else if (!ground(state)) return -1;
        }
        var clear = new LinkedHashSet<>(border());
        clear.removeAll(floor());
        clear.addAll(inside());
        clear.addAll(beside());
        clear.add(corner());
        for (Cell c : clear) {
            String state = world.apply(c);
            if (state == null || !BlockState.isAir(state)) return -1;
            for (int[] way : AROUND) if (fluid(world.apply(c.offset(way[0], way[1], way[2])))) return -1;
        }
        return lays;
    }

    /** How many blocks have to be dug away for it; -1 when it cannot stand here: no ground, something of somebody's, lava or water. */
    public int digs(Function<Cell, String> world) {
        for (int along = 0; along < WIDTH; along++) {
            if (!ground(world.apply(at(along, -1, -1))) || !ground(world.apply(at(along, -1, 1)))) return -1;
        }
        if (!ground(world.apply(at(-1, -1, 0))) || !ground(world.apply(at(WIDTH, -1, 0)))) return -1;
        var taken = new LinkedHashSet<>(border());
        taken.addAll(inside());
        taken.addAll(beside());
        taken.add(corner());
        int digs = 0;
        for (Cell c : taken) {
            String state = world.apply(c);
            if (state == null) return -1;
            if (GROUND.contains(BlockState.name(state))) digs += c.equals(corner()) && cornered(world) ? 0 : 1;
            else if (!BlockState.isAir(state) && !GROWTH.contains(BlockState.name(state))) return -1;
            for (int[] way : AROUND) {
                Cell next = c.offset(way[0], way[1], way[2]);
                if (!taken.contains(next) && fluid(world.apply(next))) return -1;
            }
        }
        return digs;
    }

    private static boolean ground(String state) {
        return state != null && !BlockState.isAir(state) && !fluid(state) && !GROWTH.contains(BlockState.name(state))
            && !BlockState.name(state).equals("minecraft:magma_block") && !BlockState.name(state).equals(PortalFrame.PORTAL);
    }

    private static boolean fluid(String state) {
        if (state == null) return false;
        String name = BlockState.name(state);
        return name.equals("minecraft:lava") || name.equals("minecraft:water");
    }
}
