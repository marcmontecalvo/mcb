package com.vulpine.mcb.body;

import java.util.List;
import java.util.Map;

/**
 * Powder snow as the planner sees it. A body that would sink (no leather boots) gets the cell as it is, and
 * {@link RouteGeometry} and {@link RoutePlanner} refuse it as a hazard. A body in leather boots stands on it:
 * {@code PowderSnowBlock.getCollisionShape} gives a boot-wearer above the block a full block (a fall of over 2.5 blocks
 * still sinks, and is dry of damage), so for that body the cell is a plain full cube and routes may cross it.
 */
public final class PowderSnowFloor {
    private static final String POWDER_SNOW = "minecraft:powder_snow";
    /** A full block that is none of the hazards, standing in for the snow a boot-wearer walks on. */
    private static final String STAND_IN = "minecraft:snow_block";
    private static final Map<String, Object> FLOOR = Map.of("block", STAND_IN, "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)));

    private PowderSnowFloor() { }

    private static final Map<String, Object> OPEN = Map.of("block", "minecraft:air", "fluid", "minecraft:empty",
            "collision_boxes", List.of());

    /** The world as a body sees it: with leather boots the powder snow is a floor, else the world itself. */
    public static RouteGeometry.Reader of(RouteGeometry.Reader world, boolean leatherBoots) {
        return of(world, leatherBoots, false);
    }

    /**
     * As {@link #of(RouteGeometry.Reader, boolean)}, and a body that already sits inside powder snow without boots
     * wades: no collision stops it (the block has none), so every powder snow cell reads open and the planner finds the
     * way out over the floor under the snow, rather than a start that is no stance and a body boxed in.
     */
    public static RouteGeometry.Reader of(RouteGeometry.Reader world, boolean leatherBoots, boolean inside) {
        if (leatherBoots) return (x, y, z) -> {
            var cell = world.cell(x, y, z);
            return cell != null && POWDER_SNOW.equals(cell.get("block")) ? FLOOR : cell;
        };
        if (!inside) return world;
        return (x, y, z) -> {
            var cell = world.cell(x, y, z);
            return cell != null && POWDER_SNOW.equals(cell.get("block")) ? OPEN : cell;
        };
    }
}
