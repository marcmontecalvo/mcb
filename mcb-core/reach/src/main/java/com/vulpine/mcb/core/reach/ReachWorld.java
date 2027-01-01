package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The live world as reach reads it: states with their shapes and facts, plus optional virtual
 * cells for "what if" checks (a scaffold that is not there yet, a block a batch places first).
 * Make one per decision: it caches what it reads, so it must not outlive the tick.
 */
public final class ReachWorld {
    private final WorldView view;
    private final BlockShapes shapes;
    private final BlockTable blocks;
    /** The world without the virtual cells, whose reads every world made from it shares; itself for a plain one. */
    private final ReachWorld plain;
    /** Virtual cells; a null value is a cell made unknown. Empty for a plain world. */
    private final Map<Cell, String> virtual;
    // A decision reads the same few hundred cells over and over (every ray, every spot); containsKey
    // because a null state (unknown) is a result worth remembering too. Only the plain world fills it.
    private final Map<Cell, String> states = new HashMap<>();
    /** What a ray meets in a cell; null where nothing is known. Each world keeps the outlines of the cells it answers for. */
    private final Map<Cell, List<Box3>> outlines = new HashMap<>();
    /**
     * What {@link #describe} says of a state, whichever cell it is in; the plain world's, shared. Facts are kept
     * by state, never by cell: a route search reads tens of thousands of cells, which are of a handful of states.
     */
    private final Map<String, Map<String, Object>> described;
    private final Map<Cell, Boolean> stands = new HashMap<>();
    private final Map<Cell, Boolean> hangs = new HashMap<>();
    private final Map<Cell, Boolean> swims = new HashMap<>();
    private final Map<Cell, Double> floors = new HashMap<>();
    private RouteGeometry geometry;
    /** A body that flies (creative) hangs in any open cell; it needs no floor under its feet. */
    private final boolean flying;
    /** Counts what is read of this world and of every world made from it. */
    private final Effort effort;

    public ReachWorld(WorldView view, BlockShapes shapes, BlockTable blocks) {
        this(view, shapes, blocks, new Effort());
    }

    /** One whose reads count as {@code effort}. */
    public ReachWorld(WorldView view, BlockShapes shapes, BlockTable blocks, Effort effort) {
        this.effort = effort;
        this.view = view;
        this.shapes = shapes;
        this.blocks = blocks;
        this.plain = this;
        this.virtual = Map.of();
        this.described = new HashMap<>();
        this.flying = false;
    }

    private ReachWorld(ReachWorld plain, Map<Cell, String> virtual, boolean flying) {
        this.effort = plain.effort;
        this.view = plain.view;
        this.shapes = plain.shapes;
        this.blocks = plain.blocks;
        this.plain = plain;
        this.virtual = virtual;
        this.described = plain.described;
        this.flying = flying;
    }

    /** This world with {@code cells} reading as the given states (null = unknown). */
    public ReachWorld with(Map<Cell, String> cells) {
        var merged = new HashMap<>(virtual);
        cells.forEach((cell, state) -> merged.put(cell, state == null ? null : BlockState.canonical(state)));
        // A fresh instance whose own cells come before the plain world's reads, so they cannot hide behind one.
        return new ReachWorld(plain, merged, flying);
    }

    /** This world read by a flyer: any open cell with head room is a place to hang, on no ground. */
    public ReachWorld flying() {
        return flying ? this : new ReachWorld(plain, virtual, true);
    }

    public boolean isFlying() { return flying; }

    /** A known cell with no collision and a known, collision-free cell over it. */
    boolean hangs(Cell feet) {
        // a flyer's flood asks this of every cell of the air some ten times over
        if (plain != this && !virtual.containsKey(feet) && !virtual.containsKey(feet.offset(0, 1, 0))) return plain.hangs(feet);
        Boolean known = hangs.get(feet);
        if (known != null) return known;
        boolean hang = open(feet) && open(feet.offset(0, 1, 0));
        hangs.put(feet, hang);
        return hang;
    }

    private boolean open(Cell c) {
        return state(c) != null && collision(c).isEmpty();
    }

    /** Canonical state, or null when the cell is not loaded. */
    public String state(Cell c) {
        effort.add();
        if (plain != this) {
            String there = virtual.get(c);
            return there != null || virtual.containsKey(c) ? there : plain.state(c);
        }
        String known = states.get(c);
        if (known != null || states.containsKey(c)) return known;
        String s = view.state(c);
        states.put(c, s);
        return s;
    }

    public BlockShapes shapes() { return shapes; }

    public BlockTable blocks() { return blocks; }

    /** Collision boxes; empty for an unknown cell (callers check {@link #state} for unknown). */
    public List<Box3> collision(Cell c) {
        String s = state(c);
        return s == null ? List.of() : shapes.collision(s);
    }

    /** Outline a click ray stops at; held scaffolding makes every scaffolding block a full cube. */
    public List<Box3> outline(Cell c, boolean holdingScaffold) {
        String s = state(c);
        if (s == null) return List.of();
        // ScaffoldingBlock.getShape answers FULL to a player holding scaffolding, whatever the state
        if (holdingScaffold && BlockState.name(s).equals(ItemIds.SCAFFOLDING)) return List.of(Box3.FULL);
        return shapes.outline(s, c);
    }

    /** How far an armor stand keeps from the sides of its cell. */
    private static final double BESIDE_STAND = 0.25;

    /**
     * Whether something put up on the floor of the cell stands in it: nothing is there, or only the leaf of an open door
     * at its side. On anything else it comes down from the cell above.
     */
    public boolean opensToFloor(Cell c) {
        String s = state(c);
        return s == null || blocks.liquid(s) || outline(c, false).stream().allMatch(b ->
            b.maxX() <= BESIDE_STAND || b.minX() >= 1 - BESIDE_STAND || b.maxZ() <= BESIDE_STAND || b.minZ() >= 1 - BESIDE_STAND);
    }

    /** The outline a click ray stops at, scaffolding not in hand; null for an unknown cell. */
    List<Box3> seen(Cell c) {
        if (plain != this && !virtual.containsKey(c)) return plain.seen(c);
        var known = outlines.get(c);
        if (known != null || outlines.containsKey(c)) return known;
        String s = state(c);
        var boxes = s == null ? null : shapes.outline(s, c);
        outlines.put(c, boxes);
        return boxes;
    }

    /** The first block outline on the segment, fluids ignored; null when there is none or an unloaded cell comes first. */
    public Look look(Vec from, Vec to, boolean holdingScaffold) {
        Sight.Hit hit = Sight.clip(this, holdingScaffold, from, to).hit();
        return hit == null ? null : new Look(hit.cell(), hit.face(), hit.point());
    }

    /**
     * One body sees another: nothing it collides with lies on the segment between their eyes, as the game's
     * {@code LivingEntity.hasLineOfSight} rays it ({@code ClipContext.Block.COLLIDER, Fluid.NONE}): grass and
     * water hide nothing. Nothing past an unloaded cell is seen.
     */
    public boolean sees(Vec from, Vec to) {
        Sight.Clip clip = Sight.clip(c -> state(c) == null ? null : collision(c), from, to);
        return clip.hit() == null && !clip.unknown();
    }

    /**
     * The cell as RouteGeometry / RoutePlanner read it ({@code block}, {@code state}, {@code fluid},
     * {@code collision_boxes} as [x0,y0,z0,x1,y1,z1] lists, {@code properties}, {@code replaceable}); null when unknown.
     * nav's planner reader can use this so planner and reach read one world the same way.
     */
    public Map<String, Object> routeFacts(Cell c) {
        String s = state(c);
        return s == null ? null : described.computeIfAbsent(s, this::describe);
    }

    private Map<String, Object> describe(String s) {
        BlockState parsed = BlockState.parse(s);
        var boxes = new ArrayList<List<Double>>();
        for (Box3 b : shapes.collision(s)) boxes.add(List.of(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        return Map.of("block", parsed.name(), "state", s, "fluid", fluidName(blocks.fluid(s)), "replaceable", blocks.replaceable(s),
            "collision_boxes", List.copyOf(boxes), "properties", Map.copyOf(parsed.properties()));
    }

    /** The sensor's spelling of the fluid in a cell. */
    private static String fluidName(BlockTable.Fluid fluid) {
        return switch (fluid) {
            case WATER -> "minecraft:water";
            case FLOWING_WATER -> "minecraft:flowing_water";
            case LAVA -> "minecraft:lava";
            case FLOWING_LAVA -> "minecraft:flowing_lava";
            case NONE -> "minecraft:empty";
        };
    }

    /** The cell holds water or lava, flowing or not, a water plant or a waterlogged block; an unknown cell does not. */
    public boolean liquid(Cell c) {
        String s = state(c);
        return s != null && blocks.fluid(s) != BlockTable.Fluid.NONE;
    }

    /** Feet may stand in {@code feet}: RouteGeometry.standable, or the top of a scaffolding tower. */
    public boolean standable(Cell feet) {
        if (flying && hangs(feet)) return true;
        // asked for the same few thousand cells by every flood and search of a decision; it reads the cell, the one under it and the one over it
        if (plain != this && !virtual.containsKey(feet) && !virtual.containsKey(feet.offset(0, -1, 0)) && !virtual.containsKey(feet.offset(0, 1, 0))) {
            return plain.standable(feet);
        }
        Boolean known = stands.get(feet);
        if (known != null) return known;
        boolean stand = canStand(feet);
        stands.put(feet, stand);
        return stand;
    }

    /** The nearest cell straight above or below {@code point} where feet may stand, up to 24 away; {@code point} itself with none. */
    public Cell surfaceNear(Cell point) {
        for (int distance = 0; distance <= 24; distance++) {
            Cell above = point.offset(0, distance, 0);
            if (standable(above)) return above;
            Cell below = point.offset(0, -distance, 0);
            if (distance > 0 && standable(below)) return below;
        }
        return point;
    }

    /**
     * Feet may be in {@code feet} on a walk: {@link #standable}, or on a floor topped partway up the cell with head
     * room over it (a bottom slab, a path), where a body walking a roof of slabs has its feet. It works from there too,
     * with its eyes that much higher ({@link #eyeAt}).
     */
    public boolean walkable(Cell feet) {
        return Double.isFinite(floor(feet));
    }

    /** The height the feet are at in {@code feet} on a walk ({@link #walkable}): its bottom for a stand; NaN for none. */
    public double floor(Cell feet) {
        if (standable(feet)) return feet.y();
        if (plain != this && !virtual.containsKey(feet) && !virtual.containsKey(feet.offset(0, -1, 0))
            && !virtual.containsKey(feet.offset(0, 1, 0)) && !virtual.containsKey(feet.offset(0, 2, 0))) {
            return plain.floor(feet);
        }
        Double known = floors.get(feet);
        if (known != null) return known;
        double floor = geometry().floorIn(feet.x(), feet.y(), feet.z());
        floors.put(feet, floor);
        return floor;
    }

    /** A body in the middle of {@code stand}, its feet on the floor there: the bottom of the cell, or the top of a slab in it. */
    public Pose at(Cell stand) {
        double floor = floor(stand);
        return new Pose(stand.x() + 0.5, Double.isFinite(floor) ? floor : stand.y(), stand.z() + 0.5, 0, 0, true);
    }

    /** The eye of that body. */
    public Vec eyeAt(Cell stand) {
        return ReachCheck.eye(at(stand));
    }

    private boolean canStand(Cell feet) {
        return geometry().standable(new RouteMotor.Point(feet.x(), feet.y(), feet.z())) && !geometry().slippery(feet.x(), feet.y(), feet.z()) || towerTop(feet);
    }

    /** Feet may swim in {@code feet}: submerged in swimmable water or floating at the water surface. */
    public boolean swimmable(Cell feet) {
        if (plain != this && !virtual.containsKey(feet) && !virtual.containsKey(feet.offset(0, -1, 0))
            && !virtual.containsKey(feet.offset(0, 1, 0)) && !virtual.containsKey(feet.offset(0, 2, 0))) {
            return plain.swimmable(feet);
        }
        Boolean known = swims.get(feet);
        if (known != null) return known;
        var point = new RouteMotor.Point(feet.x(), feet.y(), feet.z());
        boolean swim = geometry().submergedStance(point) || geometry().swimSurface(point);
        swims.put(feet, swim);
        return swim;
    }

    /** A body in the middle of {@code column}'s cell touches nothing from {@code bottom} to {@code top}. */
    boolean clear(Cell column, double bottom, double top) {
        return geometry().clear(column.x() + 0.5, column.z() + 0.5, bottom, top);
    }

    /** The same for a body whose middle is at {@code x}, {@code z}. */
    boolean clear(double x, double z, double bottom, double top) {
        return geometry().clear(x, z, bottom, top);
    }

    private RouteGeometry geometry() {
        if (geometry == null) geometry = new RouteGeometry((x, y, z) -> routeFacts(new Cell(x, y, z)));
        return geometry;
    }

    /**
     * Scaffolding collides with nothing beside it, so the motor's geometry does not always offer the
     * air over a tower: that air is a stance of its own (companion_body._tower_top), with head room.
     */
    private boolean towerTop(Cell feet) {
        String below = state(feet.offset(0, -1, 0)), here = state(feet), above = state(feet.offset(0, 1, 0));
        return below != null && here != null && above != null
            && BlockState.name(below).equals(ItemIds.SCAFFOLDING) && BlockState.isAir(here) && BlockState.isAir(above);
    }
}
