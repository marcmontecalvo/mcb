package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The simulated live world: cell -> canonical blockstate, container contents, and simple
 * gravity. Cells inside the loaded box that were never set read their default (air, or unknown
 * in a sparse world); cells outside the box read null (not loaded), like terrain beyond the
 * server's loaded chunks. Every real change, whoever made it, is reported to the listeners at
 * once.
 */
public final class SimWorld implements WorldView, WorldFeed {
    private static final Function<Cell, String> ALL_AIR = c -> BlockState.AIR;
    private static final Function<Cell, String> ALL_UNKNOWN = c -> null;
    /** Lowest first, so a column of sand settles from the bottom up. */
    private static final Comparator<Cell> BOTTOM_UP = Comparator.comparingInt(Cell::y).thenComparing(Comparator.naturalOrder());

    /** Lowest y a falling block reaches (vanilla's bedrock floor for the overworld at the time of writing). */
    private static final int BOTTOM_Y = -64;

    /** Explicit entries; a null value is a cell unloaded over a non-null default. */
    private final Map<Cell, String> cells = new HashMap<>();
    private final Map<Cell, SimInventory> containers = new HashMap<>();
    private final Map<Cell, SimFurnace> furnaces = new TreeMap<>();
    private final List<WorldChanges> listeners = new ArrayList<>();
    private final TreeSet<Cell> unsettled = new TreeSet<>(BOTTOM_UP);
    private final Box loaded;
    private final Function<Cell, String> defaults;
    private final boolean canUnload;

    /** A world loaded everywhere (unset cells are air). */
    public SimWorld() {
        this(null, ALL_AIR, false);
    }

    /** A world loaded only inside {@code loaded}, where unset cells are air. */
    public SimWorld(Box loaded) {
        this(loaded, ALL_AIR, false);
    }

    /** A world whose unset cells are computed (null = unknown), e.g. an endless flat ground. */
    SimWorld(Function<Cell, String> defaults) {
        this(null, defaults, true);
    }

    private SimWorld(Box loaded, Function<Cell, String> defaults, boolean canUnload) {
        this.loaded = loaded;
        this.defaults = defaults;
        this.canUnload = canUnload;
    }

    /** A world where only cells that were set are loaded (a stage file or golden cell list). */
    public static SimWorld sparse() {
        return new SimWorld(ALL_UNKNOWN);
    }

    public Optional<Box> loaded() {
        return Optional.ofNullable(loaded);
    }

    @Override
    public String state(Cell c) {
        if (loaded != null && !loaded.contains(c)) return null;
        if (cells.containsKey(c)) return cells.get(c);
        return defaults.apply(c);
    }

    /**
     * Sets a cell (any parseable state; stored canonical). A container or furnace block starts
     * empty, replacing one drops its contents (they are lost). Falling blocks are
     * queued and fall on the next {@link #settle()}. Setting an unloaded cell is an error.
     */
    public SimWorld set(Cell c, String state) {
        if (loaded != null && !loaded.contains(c)) throw new IllegalArgumentException("cell not loaded: " + c.text());
        String now = BlockState.canonical(state);
        String was = state(c);
        if (now.equals(was)) return this;
        cells.put(c, now);
        if (!sameBlock(was, now)) containers.remove(c);
        if (isContainerBlock(now) && !containers.containsKey(c)) containers.put(c, new SimInventory(SimInventory.CHEST_SLOTS));
        if (!sameBlock(was, now)) {
            furnaces.remove(c);
            SimFurnace furnace = SimFurnace.of(now);
            if (furnace != null) furnaces.put(c, furnace);
        }
        // Only a falling block can move, and only if it was just placed or its support just changed.
        if (Blocks.isFalling(BlockState.name(now))) unsettled.add(c);
        Cell above = c.offset(0, 1, 0);
        String stateAbove = state(above);
        if (stateAbove != null && Blocks.isFalling(BlockState.name(stateAbove))) unsettled.add(above);
        for (WorldChanges l : List.copyOf(listeners)) l.onChange(c, was, now);
        return this;
    }

    public SimWorld fill(Box box, String state) {
        for (Cell c : box) set(c, state);
        return this;
    }

    /** The cell reads null (not loaded) until it is set again; no change is reported. */
    public SimWorld unload(Cell c) {
        if (!canUnload) throw new UnsupportedOperationException("unload needs a sparse world");
        if (defaults.apply(c) == null) cells.remove(c);
        else cells.put(c, null);
        containers.remove(c);
        furnaces.remove(c);
        return this;
    }

    public SimWorld listen(WorldChanges listener) {
        listeners.add(listener);
        return this;
    }

    public boolean removeListener(WorldChanges listener) {
        return listeners.remove(listener);
    }

    @Override public WorldView world() { return this; }

    /** Nothing lives in this simulator yet. */
    @Override public EntityView entities() { return (x, y, z, radius) -> List.of(); }

    /** Nothing lies on the ground in this simulator yet: what is broken goes straight to its breaker. */
    @Override public DropView drops() { return (x, y, z, radius) -> List.of(); }

    @Override public WorldScan scan() { return WorldScan.over(this); }

    @Override
    public Watch watch(Box box, WorldChanges changes) {
        WorldChanges inBox = (c, was, now) -> {
            if (box.contains(c)) changes.onChange(c, was, now);
        };
        listen(inBox);
        return () -> removeListener(inBox);
    }

    /** The furnace, smoker or blast furnace at {@code c}, if the block there is one. */
    public Optional<SimFurnace> furnace(Cell c) {
        return Optional.ofNullable(furnaces.get(c));
    }

    /** One tick of every furnace; a block that shows whether it burns follows. */
    void smelt() {
        // A copy: showing the flame sets the block.
        for (var e : List.copyOf(furnaces.entrySet())) {
            e.getValue().tick();
            String state = state(e.getKey());
            String lit = BlockState.property(state, "lit"), now = String.valueOf(e.getValue().lit());
            if (lit != null && !lit.equals(now)) set(e.getKey(), BlockState.parse(state).with("lit", now).toString());
        }
    }

    /** The container at {@code c} (chest, barrel, shulker box...), if the block there is one. */
    public Optional<SimInventory> container(Cell c) {
        return Optional.ofNullable(containers.get(c));
    }

    /** Places a container block with these contents. */
    public SimWorld putContainer(Cell c, String state, Map<String, Integer> contents) {
        // Checked before set() so a rejected call leaves the world as it was.
        if (!isContainerBlock(BlockState.canonical(state))) throw new IllegalArgumentException("not a container block: " + state);
        set(c, state);
        SimInventory inv = containers.get(c);
        contents.forEach((item, n) -> {
            if (inv.add(item, n) != n) throw new IllegalArgumentException("contents do not fit at " + c.text());
        });
        return this;
    }

    /**
     * Lets queued falling blocks (sand, gravel, concrete powder...) drop straight down onto the
     * first cell that is not air, water, lava or a replaceable plant; each move is a reported
     * change (old cell to air, landing cell to the block). A plant in the landing cell is
     * replaced without a drop. Where the world below is not loaded the block stops on top of it.
     * Falling is instant here (vanilla takes a few ticks).
     */
    public void settle() {
        // Lowest first: the block under a column moves before the one above it looks down.
        // Each move queues the vacated cell's neighbour above through set(), so a column follows.
        while (!unsettled.isEmpty()) {
            Cell c = unsettled.pollFirst();
            String block = state(c);
            if (block == null || !Blocks.isFalling(BlockState.name(block))) continue;
            Cell land = landing(c);
            if (land.equals(c)) continue;
            set(c, BlockState.AIR);
            set(land, block);
        }
    }

    private Cell landing(Cell from) {
        Cell at = from;
        while (true) {
            Cell below = at.offset(0, -1, 0);
            // The world has a bottom: an unbounded air world would otherwise drop sand forever.
            if (below.y() < BOTTOM_Y || !fallsThrough(state(below))) return at;
            at = below;
        }
    }

    private static boolean fallsThrough(String state) {
        if (state == null) return false;
        String name = BlockState.name(state);
        return BlockState.isAir(name) || Blocks.isFluid(name) || Blocks.isReplaceablePlant(name);
    }

    public static boolean isContainerBlock(String state) {
        String n = BlockState.name(state);
        return n.equals("minecraft:chest") || n.equals("minecraft:trapped_chest") || n.equals("minecraft:barrel")
            || n.endsWith("shulker_box");
    }

    private static boolean sameBlock(String a, String b) {
        return a != null && b != null && BlockState.name(a).equals(BlockState.name(b));
    }
}
