package com.vulpine.mcb.core.sim.physics;

import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Box3;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The simulated world as a moving thing meets it: what it bumps into, what it floats in and what it can
 * climb. Shapes and fluids come from the reach unit's own tables, the ones the navigator plans with. A
 * cell that is not loaded is solid: the game never ticks a body into unloaded terrain.
 */
public final class PhysicsWorld {
    private static final Set<String> CLIMBABLE = Set.of("minecraft:ladder", "minecraft:vine", ItemIds.SCAFFOLDING,
        "minecraft:twisting_vines", "minecraft:twisting_vines_plant", "minecraft:weeping_vines", "minecraft:weeping_vines_plant",
        "minecraft:cave_vines", "minecraft:cave_vines_plant", "minecraft:powder_snow");
    /** The parts of ScaffoldingBlock's shape a body can rest on. */
    private static final Box3 SCAFFOLD_TOP = Box3.px(0, 14, 0, 16, 16, 16), SCAFFOLD_BOTTOM = Box3.px(0, 0, 0, 16, 2, 16);
    private static final double ABOVE = 1e-5;
    private static final String POWDER_SNOW = "minecraft:powder_snow";
    /** PowderSnowBlock's shape for a falling body (0.9 high) and the fall it takes to get it. */
    private static final Box3 FALLING_SNOW = Box3.px(0, 0, 0, 16, 14.4, 16);
    private static final double FALL_THROUGH = 2.5;

    private final WorldView view;
    private final BlockShapes shapes;
    private final BlockTable blocks;

    public PhysicsWorld(WorldView view, BlockShapes shapes, BlockTable blocks) {
        this.view = view;
        this.shapes = shapes;
        this.blocks = blocks;
    }

    /** What the collision shape of scaffolding depends on: where the feet are, and whether the body sneaks down. */
    record Stance(double feet, boolean descending, double fall, boolean boots) {
        Stance(double feet, boolean descending) {
            this(feet, descending, 0, false);
        }
    }

    /** Every collision box that touches the region. */
    List<Aabb> boxes(Aabb region, Stance stance) {
        var out = new ArrayList<Aabb>();
        int x1 = floor(region.maxX()), y1 = floor(region.maxY()), z1 = floor(region.maxZ());
        // one cell lower: a fence's collision reaches half a block into the cell above it
        for (int y = floor(region.minY()) - 1; y <= y1; y++) {
            for (int x = floor(region.minX()); x <= x1; x++) {
                for (int z = floor(region.minZ()); z <= z1; z++) {
                    for (Box3 b : collision(x, y, z, stance)) {
                        Aabb box = Aabb.of(b, x, y, z);
                        if (box.intersects(region)) out.add(box);
                    }
                }
            }
        }
        return out;
    }

    boolean free(Aabb box, Stance stance) {
        return boxes(box, stance).isEmpty();
    }

    private List<Box3> collision(int x, int y, int z, Stance stance) {
        String state = view.state(new Cell(x, y, z));
        if (state == null) return List.of(Box3.FULL);
        String name = BlockState.name(state);
        if (name.equals(POWDER_SNOW)) return powderSnow(y, stance);
        if (!name.equals(ItemIds.SCAFFOLDING)) return shapes.collision(state);
        if (stance.feet > y + 1 - ABOVE && !stance.descending) return List.of(SCAFFOLD_TOP);
        boolean hanging = !"0".equals(BlockState.property(state, "distance")) && "true".equals(BlockState.property(state, "bottom"));
        return hanging && stance.feet > y - ABOVE ? List.of(SCAFFOLD_BOTTOM) : List.of();
    }

    /**
     * PowderSnowBlock.getCollisionShape: a fall past 2.5 blocks lands on a 0.9 high shape; leather boots stand on the whole
     * block when above it and not sneaking down; anything else sinks in.
     */
    private static List<Box3> powderSnow(int y, Stance stance) {
        if (stance.fall > FALL_THROUGH) return List.of(FALLING_SNOW);
        return stance.boots && stance.feet > y + 1 - ABOVE && !stance.descending ? List.of(Box3.FULL) : List.of();
    }

    /** The block a body at these feet can climb, by name, or null. */
    String climbable(double x, double y, double z) {
        String state = view.state(new Cell(floor(x), floor(y), floor(z)));
        if (state == null) return null;
        String name = BlockState.name(state);
        if (CLIMBABLE.contains(name)) return name;
        if (!name.endsWith("_trapdoor") || !"true".equals(BlockState.property(state, "open"))) return null;
        // an open trapdoor over a ladder that faces the same way carries the ladder on
        String below = view.state(new Cell(floor(x), floor(y) - 1, floor(z)));
        return below != null && BlockState.name(below).equals("minecraft:ladder")
            && java.util.Objects.equals(BlockState.property(below, "facing"), BlockState.property(state, "facing")) ? name : null;
    }

    /**
     * Whether the body's box (half width, height, a hair shrunk like vanilla's checkInsideBlocks) overlaps a cell of this
     * block: the box, not the feet cell, is what an entity is inside of.
     */
    boolean overlaps(String block, double x, double y, double z, double halfWidth, double height) {
        double e = 1e-5;
        for (int cx = floor(x - halfWidth + e); cx <= floor(x + halfWidth - e); cx++)
            for (int cy = floor(y + e); cy <= floor(y + height - e); cy++)
                for (int cz = floor(z - halfWidth + e); cz <= floor(z + halfWidth - e); cz++) {
                    String state = view.state(new Cell(cx, cy, cz));
                    if (state != null && BlockState.name(state).equals(block)) return true;
                }
        return false;
    }

    /** The block whose top the feet rest on (vanilla's getOnPos), by name; null where nothing is loaded. */
    String landedOn(double x, double y, double z) {
        String state = view.state(new Cell(floor(x), floor(y - 1e-5), floor(z)));
        // powder snow has a shape for the body that lands on it, whatever its plain collision is
        if (state != null && shapes.collision(state).isEmpty() && !BlockState.name(state).equals(ItemIds.SCAFFOLDING)
                && !BlockState.name(state).equals(POWDER_SNOW)) {
            state = view.state(new Cell(floor(x), floor(y - 1e-5) - 1, floor(z)));
        }
        return state == null ? null : BlockState.name(state);
    }

    /** Height of the water surface over the bottom of the box, 0 when the box touches none. */
    double waterOver(Aabb box) {
        return fluidOver(box, this::waterHeight);
    }

    /** Height of the lava surface over the bottom of the box, 0 when the box touches none. */
    double lavaOver(Aabb box) {
        return fluidOver(box, this::lavaHeight);
    }

    private interface Surface {
        /** Height of the fluid in the cell, 0 for none. */
        double in(int x, int y, int z);
    }

    private static double fluidOver(Aabb box, Surface fluid) {
        double deepest = 0;
        Aabb inside = box.inflate(-.001, -.001);
        for (int x = floor(inside.minX()); x <= floor(inside.maxX()); x++) {
            for (int y = floor(inside.minY()); y <= floor(inside.maxY()); y++) {
                for (int z = floor(inside.minZ()); z <= floor(inside.maxZ()); z++) {
                    double height = fluid.in(x, y, z);
                    if (height > 0 && y + height >= inside.minY()) deepest = Math.max(deepest, y + height - inside.minY());
                }
            }
        }
        return deepest;
    }

    /** The cell is one whole cube to bump into (also where nothing is loaded). */
    boolean fullCube(int x, int y, int z) {
        String state = view.state(new Cell(x, y, z));
        return state == null || blocks.fullCube(state);
    }

    /** The point is under a water surface (an eye that cannot breathe). */
    boolean underWater(double x, double y, double z) {
        double height = waterHeight(floor(x), floor(y), floor(z));
        return height > 0 && y < floor(y) + height;
    }

    private double waterHeight(int x, int y, int z) {
        String state = view.state(new Cell(x, y, z));
        return water(state) ? height(state, water(view.state(new Cell(x, y + 1, z))), blocks.fluid(state) == BlockTable.Fluid.WATER) : 0;
    }

    private double lavaHeight(int x, int y, int z) {
        String state = view.state(new Cell(x, y, z));
        return lava(state) ? height(state, lava(view.state(new Cell(x, y + 1, z))), blocks.fluid(state) == BlockTable.Fluid.LAVA) : 0;
    }

    private static double height(String state, boolean sameAbove, boolean source) {
        if (sameAbove) return 1;
        if (source) return 8 / 9.0;
        String level = BlockState.property(state, "level");
        int n = level == null ? 1 : Integer.parseInt(level);
        return n >= 8 ? 8 / 9.0 : (8 - n) / 9.0;
    }

    private boolean lava(String state) {
        if (state == null) return false;
        BlockTable.Fluid fluid = blocks.fluid(state);
        return fluid == BlockTable.Fluid.LAVA || fluid == BlockTable.Fluid.FLOWING_LAVA;
    }

    private boolean water(String state) {
        if (state == null) return false;
        BlockTable.Fluid fluid = blocks.fluid(state);
        return fluid == BlockTable.Fluid.WATER || fluid == BlockTable.Fluid.FLOWING_WATER;
    }

    static int floor(double v) {
        return (int) Math.floor(v);
    }
}
