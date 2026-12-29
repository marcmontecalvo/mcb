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
        "minecraft:cave_vines", "minecraft:cave_vines_plant");
    /** The parts of ScaffoldingBlock's shape a body can rest on. */
    private static final Box3 SCAFFOLD_TOP = Box3.px(0, 14, 0, 16, 16, 16), SCAFFOLD_BOTTOM = Box3.px(0, 0, 0, 16, 2, 16);
    private static final double ABOVE = 1e-5;
    private static final String POWDER_SNOW = "minecraft:powder_snow";
    /** PowderSnowBlock's shape for a falling body (0.9 high) and the fall it takes to get it. */
    private static final Box3 FALLING_SNOW = new Box3(0, 0, 0, 1, .9f, 1);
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

    /** Whether going through this block forgives a fall as climbing does (an open trapdoor over a ladder does not). */
    boolean forgivesFall(int x, int y, int z) {
        String state = view.state(new Cell(x, y, z));
        return state != null && CLIMBABLE.contains(BlockState.name(state));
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
        return count(block, x, y, z, halfWidth, height) > 0;
    }

    /** {@code Level.containsAnyLiquid}: any cell the box touches holds water or lava, however low its surface. */
    boolean containsLiquid(Aabb box) {
        for (int x = floor(box.minX()); x < Math.ceil(box.maxX()); x++)
            for (int y = floor(box.minY()); y < Math.ceil(box.maxY()); y++)
                for (int z = floor(box.minZ()); z < Math.ceil(box.maxZ()); z++) {
                    String state = view.state(new Cell(x, y, z));
                    if (water(state) || lava(state)) return true;
                }
        return false;
    }

    /** How many cells of the block the box overlaps. */
    int count(String block, double x, double y, double z, double halfWidth, double height) {
        int found = 0;
        double e = 1e-5;
        for (int cx = floor(x - halfWidth + e); cx <= floor(x + halfWidth - e); cx++)
            for (int cy = floor(y + e); cy <= floor(y + height - e); cy++)
                for (int cz = floor(z - halfWidth + e); cz <= floor(z + halfWidth - e); cz++) {
                    String state = view.state(new Cell(cx, cy, cz));
                    if (state != null && BlockState.name(state).equals(block)) found++;
                }
        return found;
    }

    /**
     * How many cells of powder snow the box is inside of. Past a fall of 2.5 blocks the snow is only as high as the shape the
     * body lands on ({@code PowderSnowBlock.getEntityInsideCollisionShape}), so standing on that is not being in it.
     */
    int powderSnowAround(double x, double y, double z, double halfWidth, double height, double fall) {
        double gap = fall > FALL_THROUGH ? 1 - FALLING_SNOW.maxY() : 0;
        return count(POWDER_SNOW, x, y + gap, z, halfWidth, height - gap);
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

    /** The block at the cell, by name; null where nothing is loaded. */
    String blockAt(int x, int y, int z) {
        String state = view.state(new Cell(x, y, z));
        return state == null ? null : BlockState.name(state);
    }

    /** A property of the block at the cell (null when it has none or nothing is loaded). */
    String propertyAt(int x, int y, int z, String property) {
        String state = view.state(new Cell(x, y, z));
        return state == null ? null : BlockState.property(state, property);
    }

    /** The cell holds nothing to bump into and no fluid (where a bubble column ends). */
    boolean openAt(int x, int y, int z) {
        String state = view.state(new Cell(x, y, z));
        return state != null && shapes.collision(state).isEmpty() && blocks.fluid(state) == BlockTable.Fluid.NONE;
    }

    /** The cell is water (source, flowing or a bubble column). */
    boolean waterAt(int x, int y, int z) {
        return water(view.state(new Cell(x, y, z)));
    }

    /** Height of the lava surface in the cell as the body feels it (1 under more lava), 0 for none. */
    double lavaSurface(int x, int y, int z) {
        return lavaHeight(x, y, z);
    }

    /** Height of the water surface in the cell as the body feels it (1 under more water), 0 for none. */
    double waterSurface(int x, int y, int z) {
        return waterHeight(x, y, z);
    }

    /**
     * FlowingFluid.getFlow for the water (or, with {@code lava}, the lava) in the cell: the downhill direction as a unit vector, zero for still water. A
     * wall counts as a block that stops flow when something with collision stands in the cell.
     */
    double[] fluidFlow(int x, int y, int z, boolean lava) {
        String state = view.state(new Cell(x, y, z));
        double own = ownHeight(state, lava);
        double fx = 0, fz = 0;
        int[][] around = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        for (int[] d : around) {
            int nx = x + d[0], nz = z + d[1];
            String next = view.state(new Cell(nx, y, nz));
            // the other fluid takes no part in this one's flow
            if (next != null && (lava ? water(next) : lava(next))) continue;
            double height = ownHeight(next, lava);
            double diff = 0;
            if (height == 0) {
                if (next != null && !stopsFlow(next)) {
                    String low = view.state(new Cell(nx, y - 1, nz));
                    if (low != null && fluid(low, lava)) {
                        double lower = ownHeight(low, lava);
                        if (lower > 0) diff = (float) own - ((float) lower - 0.8888889f);
                    }
                }
            } else {
                diff = (float) own - (float) height;
            }
            if (diff != 0) {
                fx += (float) d[0] * (float) diff;
                fz += (float) d[1] * (float) diff;
            }
        }
        double fy = 0;
        if (falling(state, lava)) {
            for (int[] d : around) {
                if (solidFace(x + d[0], y, z + d[1], lava) || solidFace(x + d[0], y + 1, z + d[1], lava)) {
                    double len = Math.sqrt(fx * fx + fz * fz);
                    if (len > 0) { fx /= len; fz /= len; }
                    fy = -6;
                    break;
                }
            }
        }
        double len = Math.sqrt(fx * fx + fy * fy + fz * fz);
        return len == 0 ? new double[3] : new double[] {fx / len, fy / len, fz / len};
    }

    private boolean falling(String state, boolean lava) {
        if (state == null || blocks.fluid(state) != (lava ? BlockTable.Fluid.FLOWING_LAVA : BlockTable.Fluid.FLOWING_WATER)) return false;
        String level = BlockState.property(state, "level");
        return level != null && Integer.parseInt(level) >= 8;
    }

    /** The fluid-height of the cell's own water or lava (amount / 9), 0 when it holds none. */
    private double ownHeight(String state, boolean lava) {
        if (state == null || !fluid(state, lava)) return 0;
        if (blocks.fluid(state) == (lava ? BlockTable.Fluid.LAVA : BlockTable.Fluid.WATER)) return 8 / 9f;
        String level = BlockState.property(state, "level");
        int n = level == null ? 1 : Integer.parseInt(level);
        return n >= 8 ? 8 / 9f : (8 - n) / 9f;
    }

    private boolean fluid(String state, boolean lava) {
        return lava ? lava(state) : water(state);
    }

    private boolean stopsFlow(String state) {
        return !shapes.collision(state).isEmpty();
    }

    private boolean solidFace(int x, int y, int z, boolean lava) {
        String state = view.state(new Cell(x, y, z));
        return state != null && !fluid(state, lava) && blocks.fullCube(state);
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
        if (source) return 8 / 9f;
        String level = BlockState.property(state, "level");
        int n = level == null ? 1 : Integer.parseInt(level);
        return n >= 8 ? 8 / 9f : (8 - n) / 9f;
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
