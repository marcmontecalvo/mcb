package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.SectionScan;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.physics.PhysicsWorld;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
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
    public enum DropMode { DIRECT, ENTITIES }

    private static final Function<Cell, String> ALL_AIR = c -> BlockState.AIR;
    private static final Function<Cell, String> ALL_UNKNOWN = c -> null;
    /** Lowest first, so a column of sand settles from the bottom up. */
    private static final Comparator<Cell> BOTTOM_UP = Comparator.comparingInt(Cell::y).thenComparing(Comparator.naturalOrder());

    /** Lowest y a falling block reaches (vanilla's bedrock floor for the overworld at the time of writing). */
    private static final int BOTTOM_Y = -64;

    /** Explicit entries; a null value is a cell unloaded over a non-null default. */
    private final Map<Cell, String> cells = new HashMap<>();
    private final Scaffolds scaffolds = new Scaffolds(this);
    private final SimDrops drops = new SimDrops();
    private final LeafDecay decay = new LeafDecay(this);
    private final BlockIndex index = new BlockIndex(this);
    private final WorldScan scan = new SectionScan(index);
    private final Random lootRandom = new Random(0);
    private final Random growth = new Random(0);
    private final Map<Cell, SimInventory> containers = new HashMap<>();
    private final Map<Cell, SimFurnace> furnaces = new TreeMap<>();
    /** The slots of the other blocks a hand fills (hoppers, bookshelves...): nobody stores or takes anything there. */
    private final Map<Cell, SimInventory> fixtures = new HashMap<>();
    /** The signs something is written on. */
    private final Map<Cell, SignText> signs = new HashMap<>();
    /** Frames, paintings, stands and carts, in the order they were put up. */
    private final List<Fixture> hung = new ArrayList<>();
    private String picture = "minecraft:kebab";
    private final List<WorldChanges> listeners = new ArrayList<>();
    private final TreeSet<Cell> unsettled = new TreeSet<>(BOTTOM_UP);
    private final Box loaded;
    private Function<Cell, String> defaults;
    private final boolean canUnload;
    private BlockTable blocks;
    private BlockShapes shapes;
    private PhysicsWorld physics;
    private DropMode dropMode = DropMode.DIRECT;
    private String dimension = SimHuman.OVERWORLD;
    private EntityView living = (x, y, z, radius) -> List.of();

    BlockShapes shapes() { return shapes == null ? ShapeTable.vanilla() : shapes; }

    BlockTable blocks() { return blocks == null ? BlockTable.vanilla() : blocks; }

    void geometry(BlockShapes shapes, BlockTable blocks) {
        this.shapes = shapes;
        this.blocks = blocks;
        physics = null;
    }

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

    /**
     * What the cells nobody set are from now on (null = unknown). A saved stage holds the box round the site; a live
     * body has loaded chunks down to the bottom of the world round it, and one that has not plans toward the edge.
     */
    public SimWorld rest(Function<Cell, String> states) {
        defaults = java.util.Objects.requireNonNull(states);
        index.clear();
        return this;
    }

    public Optional<Box> loaded() {
        return Optional.ofNullable(loaded);
    }

    /** Sets the item entity despawn time in ticks ({@link DropView#NEVER_DESPAWN} for never). */
    public SimWorld despawnTicks(int ticks) {
        drops.despawnTicks(ticks);
        return this;
    }

    /** Chooses where future drops go. The default preserves the build benches' direct pickup. */
    public SimWorld drops(DropMode mode) {
        dropMode = java.util.Objects.requireNonNull(mode);
        return this;
    }

    public DropMode dropMode() { return dropMode; }

    /** The dimension this world is, for jobs that tell dimensions apart; the overworld unless named. */
    public SimWorld dimension(String id) {
        dimension = java.util.Objects.requireNonNull(id);
        return this;
    }

    @Override public String dimension() { return dimension; }

    /** Every item entity in the world. */
    public List<Drop> itemEntities() { return drops.seen(); }

    Random lootRandom() { return lootRandom; }

    /** How much a plant grows with one bone meal: the same on every run. */
    Random growth() { return growth; }

    void tickDrops(Iterable<SimBody> bodies) { drops.tick(bodies); }

    /** A body throws a stack from its eyes. */
    void thrown(double[] eye, double yaw, double pitch, SimInventory.Stack stack) { drops.thrown(physics(), eye, yaw, pitch, stack); }

    /** One tick of the leaves no log holds any more. Only where drops lie in the world: a build bench keeps its canopies. */
    void tickLeaves() {
        if (dropMode == DropMode.ENTITIES) decay.tick();
    }

    /** What a block that went by itself leaves behind. */
    void lose(Cell c, String state) { drops.spawn(physics(), c, PackLoot.block(state, null, blocks(), lootRandom)); }

    /** The world as things move in it. */
    PhysicsWorld physics() {
        if (physics == null) physics = new PhysicsWorld(this, shapes(), blocks());
        return physics;
    }

    /** Grows a deterministic fixture tree with a straight trunk and a layered canopy. */
    public SimWorld plantTree(Cell foot, String species, int height) {
        if (height < 3) throw new IllegalArgumentException("tree height must be at least three");
        String log = com.vulpine.mcb.core.item.ItemIds.namespaced(species + "_log");
        String leaves = com.vulpine.mcb.core.item.ItemIds.namespaced(species + "_leaves");
        if (!blocks().known(log) || !blocks().known(leaves)) throw new IllegalArgumentException("unknown tree " + species);
        for (int y = 0; y < height; y++) {
            Cell cell = foot.offset(0, y, 0);
            if (!fallsThrough(state(cell))) throw new IllegalArgumentException("trunk obstructed at " + cell.text());
        }
        for (int y = 0; y < height; y++) set(foot.offset(0, y, 0), log + "[axis=y]");
        for (int y = height - 2; y <= height; y++) {
            int radius = y == height ? 1 : 2;
            for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
                if (Math.abs(x) + Math.abs(z) > radius + 1) continue;
                Cell cell = foot.offset(x, y, z);
                if (fallsThrough(state(cell))) set(cell, leaves + "[persistent=false]");
            }
        }
        return this;
    }

    @Override
    public String state(Cell c) {
        if (loaded != null && !loaded.contains(c)) return null;
        if (cells.containsKey(c)) return cells.get(c);
        return defaults.apply(c);
    }

    /**
     * Sets a cell (any parseable state; stored canonical). A container or furnace block starts
     * empty, replacing one drops its contents (with {@link DropMode#DIRECT} they are lost). Falling blocks are
     * queued and fall on the next {@link #settle()}. Setting an unloaded cell is an error.
     */
    public SimWorld set(Cell c, String state) {
        if (loaded != null && !loaded.contains(c)) throw new IllegalArgumentException("cell not loaded: " + c.text());
        String now = BlockState.canonical(state);
        String was = state(c);
        if (now.equals(was)) return this;
        cells.put(c, now);
        index.changed(c, now);
        if (dropMode == DropMode.ENTITIES) decay.changed(c, was, now);
        if (!sameBlock(was, now)) spill(c, was);
        if (isContainerBlock(now) && !containers.containsKey(c)) containers.put(c, new SimInventory(SimInventory.CHEST_SLOTS));
        if (!sameBlock(was, now)) {
            SimFurnace furnace = SimFurnace.of(now);
            if (furnace != null) furnaces.put(c, furnace);
            else if (!isContainerBlock(now) && BoxSlots.inside(now) > 0) fixtures.put(c, new SimInventory(BoxSlots.inside(now)));
        }
        // Only a falling block can move, and only if it was just placed or its support just changed.
        if (blocks().gravity(now)) unsettled.add(c);
        Cell above = c.offset(0, 1, 0);
        String stateAbove = state(above);
        if (stateAbove != null && blocks().gravity(stateAbove)) unsettled.add(above);
        if (BlockState.isAir(now)) hung.removeIf(f -> f.support().equals(c));
        scaffolds.changed(c, was, now);
        for (WorldChanges l : List.copyOf(listeners)) l.onChange(c, was, now);
        return this;
    }

    /**
     * What hung or stood on a block that a creative body has taken out goes with it (canSurvive, asked when a neighbour
     * changes). {@link #set} leaves it, as a world is laid out in any order; so does a survival body's break so far.
     */
    void unhang(Cell gone) {
        for (Face face : Face.values()) {
            Cell next = face.step(gone);
            String there = cells.get(next);
            if (there != null && gone.equals(blocks().support(there).cell(next))) {
                set(next, BlockState.AIR);
                unhang(next);
            }
        }
    }

    /** A block that holds items and is taken out of the world drops them (a shulker box takes them along). */
    private void spill(Cell c, String was) {
        SimInventory chest = containers.remove(c), fixture = fixtures.remove(c);
        signs.remove(c);
        SimFurnace furnace = furnaces.remove(c);
        if (dropMode != DropMode.ENTITIES) return;
        if (chest != null && !BlockState.name(was).endsWith("shulker_box")) drops.spill(physics(), c, chest);
        if (fixture != null) drops.spill(physics(), c, fixture);
        if (furnace == null) return;
        var held = furnace.state();
        for (var slot : List.of(held.input(), held.fuel(), held.output())) {
            if (!slot.empty()) drops.spawn(physics(), c, Map.of(slot.item(), slot.count()));
        }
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
        fixtures.remove(c);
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

    /** Who lives in the simulation this world is in: bodies, people, animals. Nobody without one. */
    @Override
    public EntityView entities() {
        return new EntityView() {
            @Override public List<Entity> near(double x, double y, double z, double radius) { return living.near(x, y, z, radius); }

            @Override
            public List<Fixture> fixtures(Cell c) {
                if (state(c) == null) return null;
                return hung(c).stream().map(f -> f.cart() ? f.bare() : f).toList(); // a cart's load is not seen from outside
            }
        };
    }

    /** What hangs, stands or rides in the cell. */
    public List<Fixture> hung(Cell c) {
        return hung.stream().filter(f -> f.cell().equals(c)).toList();
    }

    /** {@code now} (null: nothing) in the place of {@code was} (null: nothing). */
    public void hung(Fixture was, Fixture now) {
        if (was != null) hung.remove(was);
        if (now != null) hung.add(now);
    }

    /** The picture the next paintings show, whatever was asked for. */
    public SimWorld picture(String variant) {
        picture = variant;
        return this;
    }

    String picture() {
        return picture;
    }

    void living(EntityView living) { this.living = living; }

    /** What lies on the ground: nothing with {@link DropMode#DIRECT}, where what is broken goes to its breaker. */
    @Override
    public DropView drops() {
        return new DropView() {
            @Override
            public List<Drop> near(double x, double y, double z, double radius) {
                return drops.seen().stream()
                    .filter(d -> Math.pow(d.x() - x, 2) + Math.pow(d.y() - y, 2) + Math.pow(d.z() - z, 2) <= radius * radius)
                    .sorted(Comparator.comparing(Drop::uuid)).toList();
            }

            @Override
            public int despawnTicks() {
                return drops.despawnTicks();
            }
        };
    }

    @Override public WorldScan scan() { return scan; }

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

    /** What is written there; {@link SignText#BLANK} for a new sign and for anything else. */
    public SignText sign(Cell c) {
        return signs.getOrDefault(c, SignText.BLANK);
    }

    public void sign(Cell c, SignText says) {
        signs.put(c, says);
    }

    /** What each slot of the block holds, by slot; empty for one that has none. */
    public List<SlotItem> inside(Cell c) {
        SimInventory box = box(c);
        return box == null ? List.of() : box.bySlot();
    }

    /** The slots of any block a hand fills (a furnace's as a copy: {@link SimFurnace#hold} puts it back); null for none. */
    SimInventory box(Cell c) {
        SimFurnace furnace = furnaces.get(c);
        if (furnace != null) return furnace.box();
        SimInventory chest = containers.get(c);
        return chest != null ? chest : fixtures.get(c);
    }

    /** A chiseled bookshelf shows which of its slots hold a book. */
    void showBooks(Cell c) {
        BlockState shelf = BlockState.parse(state(c));
        if (!shelf.name().equals("minecraft:chiseled_bookshelf")) return;
        List<Integer> full = inside(c).stream().map(SlotItem::slot).toList();
        for (int i = 0; i < BoxSlots.inside(shelf.name()); i++) shelf = shelf.with("slot_" + i + "_occupied", String.valueOf(full.contains(i)));
        set(c, shelf.toString());
    }

    /** One tick of every furnace; a block that shows whether it burns follows. */
    void smelt() {
        // A copy: showing the flame sets the block.
        for (var e : List.copyOf(furnaces.entrySet())) {
            e.getValue().tick();
            String state = state(e.getKey());
            String lit = BlockState.property(state, "lit"), now = String.valueOf(e.getValue().lit());
            if (!now.equals(lit) && (lit != null || e.getValue().lit())) {
                set(e.getKey(), BlockState.parse(state).with("lit", now).toString());
            }
        }
    }

    /** The container at {@code c} (chest, barrel, shulker box...), if the block there is one. */
    public Optional<SimInventory> container(Cell c) {
        return Optional.ofNullable(containers.get(c));
    }

    /** Where the containers within {@code blocks} (straight line) of {@code place} are. */
    public List<Cell> containersNear(Box place, int blocks) {
        return containers.keySet().stream().filter(c -> place.near(c, blocks)).sorted().toList();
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
     * first cell with a collision box that is not liquid or replaceable; each move is a reported
     * change (old cell to air, landing cell to the block). A replaceable plant in the landing cell is
     * replaced; on a flower, a torch or a rail right under it a block stays, and where it falls onto one that one stays and the block breaks into its item (an item entity in
     * {@code DropMode.ENTITIES}, else gone). Where the world below is not loaded the block stops on top of it.
     * Falling is instant here (vanilla takes a few ticks).
     */
    public void settle() {
        // Lowest first: the block under a column moves before the one above it looks down.
        // Each move queues the vacated cell's neighbour above through set(), so a column follows.
        while (!unsettled.isEmpty()) {
            Cell c = unsettled.pollFirst();
            String block = state(c);
            if (block == null || !blocks().gravity(block)) continue;
            // FallingBlock.isFree: it only starts to fall over what can be replaced, so it stays on a torch or a rail
            String under = state(c.offset(0, -1, 0));
            if (under == null || !fallsThrough(under)) continue;
            Cell land = landing(c);
            if (land.equals(c)) continue;
            set(c, BlockState.AIR);
            String there = state(land);
            // As vanilla's FallingBlockEntity: it lands inside a flower or torch (no collision) but can only
            // take the cell when that block is replaceable; otherwise it breaks into its item.
            if (there == null || there.equals(BlockState.AIR) || fallsThrough(there)) set(land, block);
            else if (dropMode == DropMode.ENTITIES) drops.spawn(physics(), land, Map.of(blocks().item(block), 1));
        }
        scaffolds.settle();
    }

    void scaffoldDropped(Cell cell) {
        if (dropMode == DropMode.ENTITIES) drops.spawn(physics(), cell, Map.of("minecraft:scaffolding", 1));
    }

    String drop(Cell c, Map<String, Integer> loot, SimInventory receiver) {
        if (dropMode == DropMode.ENTITIES) {
            drops.spawn(physics(), c, loot);
            return "";
        }
        List<String> lost = new ArrayList<>();
        loot.forEach((item, count) -> {
            if (receiver.add(item, count) < count) lost.add(item);
        });
        return lost.isEmpty() ? "" : "; inventory full, lost drops " + lost;
    }

    private Cell landing(Cell from) {
        Cell at = from;
        while (true) {
            Cell below = at.offset(0, -1, 0);
            // The world has a bottom: an unbounded air world would otherwise drop sand forever.
            String under = state(below);
            if (below.y() < BOTTOM_Y || under == null || !(fallsThrough(under) || shapes().collision(under).isEmpty())) return at;
            at = below;
        }
    }

    private boolean fallsThrough(String state) {
        return state != null && (blocks().replaceable(state) || blocks().liquid(state));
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
