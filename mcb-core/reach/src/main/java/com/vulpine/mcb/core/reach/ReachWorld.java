package com.vulpine.mcb.core.reach;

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
    /** Virtual cells; a null value is a cell made unknown. Empty for a plain world. */
    private final Map<Cell, String> virtual;
    /** The plain world under the virtual cells; null for a plain world. What it has read, every one of them shares. */
    private final ReachWorld base;
    // A decision reads the same few hundred cells over and over (every ray, every spot); containsKey
    // because a null state (unknown) is a result worth remembering too.
    private final Map<Cell, String> states = new HashMap<>();
    /** What a ray meets in a cell; null where nothing is known. */
    private final Map<Cell, List<Box3>> outlines = new HashMap<>();
    /** By state: a route search reads tens of thousands of cells, which are of a handful of states. */
    private final Map<String, Map<String, Object>> facts = new HashMap<>();
    private RouteMotor.Geometry geometry;

    public ReachWorld(WorldView view, BlockShapes shapes, BlockTable blocks) {
        this(view, shapes, blocks, Map.of(), null);
    }

    private ReachWorld(WorldView view, BlockShapes shapes, BlockTable blocks, Map<Cell, String> virtual, ReachWorld base) {
        this.view = view;
        this.shapes = shapes;
        this.blocks = blocks;
        this.virtual = virtual;
        this.base = base;
    }

    /** This world with {@code cells} reading as the given states (null = unknown). */
    public ReachWorld with(Map<Cell, String> cells) {
        var merged = new HashMap<>(virtual);
        cells.forEach((cell, state) -> merged.put(cell, state == null ? null : BlockState.canonical(state)));
        return new ReachWorld(view, shapes, blocks, merged, base == null ? this : base);
    }

    /** Canonical state, or null when the cell is not loaded. */
    public String state(Cell c) {
        if (base != null) return virtual.containsKey(c) ? virtual.get(c) : base.state(c);
        if (states.containsKey(c)) return states.get(c);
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
        return shapes.outline(s);
    }

    /** The outline a click ray stops at, scaffolding not in hand; null for an unknown cell. */
    List<Box3> seen(Cell c) {
        if (base != null && !virtual.containsKey(c)) return base.seen(c);
        var known = outlines.get(c);
        if (known != null || outlines.containsKey(c)) return known;
        String s = state(c);
        var boxes = s == null ? null : shapes.outline(s);
        outlines.put(c, boxes);
        return boxes;
    }

    /** The first block outline on the segment, fluids ignored; null when there is none or an unloaded cell comes first. */
    public Look look(Vec from, Vec to, boolean holdingScaffold) {
        Sight.Hit hit = Sight.clip(this, holdingScaffold, from, to).hit();
        return hit == null ? null : new Look(hit.cell(), hit.face(), hit.point());
    }

    /**
     * The cell as RouteGeometry / RoutePlanner read it ({@code block}, {@code state}, {@code fluid},
     * {@code collision_boxes} as [x0,y0,z0,x1,y1,z1] lists, {@code properties}, {@code replaceable}); null when unknown.
     * nav's planner reader can use this so planner and reach read one world the same way.
     */
    public Map<String, Object> routeFacts(Cell c) {
        String s = state(c);
        return s == null ? null : (base == null ? facts : base.facts).computeIfAbsent(s, this::describe);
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

    /** Feet may stand in {@code feet}: RouteGeometry.standable, or the top of a scaffolding tower. */
    public boolean standable(Cell feet) {
        if (geometry == null) geometry = new RouteGeometry((x, y, z) -> routeFacts(new Cell(x, y, z)));
        return geometry.standable(new RouteMotor.Point(feet.x(), feet.y(), feet.z())) || towerTop(feet);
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
