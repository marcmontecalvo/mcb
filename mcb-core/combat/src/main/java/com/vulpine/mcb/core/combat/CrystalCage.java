package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The iron bars round an end crystal: two of the End's ten pillars carry a cage no arrow passes. A player builds up beside
 * the pillar, breaks the bars on one side, climbs down and shoots the crystal through the gap. The side is the one that
 * faces the island's middle, where there is ground to shoot from.
 *
 * @param crystal the cell the crystal stands in, the middle of the cage
 * @param dx which side is opened: one of dx, dz is 1 or -1, the other 0
 * @param dz see dx
 */
public record CrystalCage(Cell crystal, int dx, int dz) {
    private static final String BARS = "minecraft:iron_bars";
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** The bars are this far from the crystal, and the body stands one cell further out. */
    private static final int WALL = 2;

    /** The cage round a crystal at this place, or null when a side is open and arrows get in. */
    public static CrystalCage around(WorldView world, double x, double y, double z) {
        Cell at = new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        for (int[] side : SIDES) {
            CrystalCage wall = new CrystalCage(at, side[0], side[1]);
            if (wall.open(world)) return null;
        }
        int[] inward = List.of(SIDES).stream().min(Comparator.comparingDouble(side -> side[0] * x + side[1] * z)).orElseThrow();
        return new CrystalCage(at, inward[0], inward[1]);
    }

    /** Where the body stands to break the bars: level with the lowest, just outside them. */
    public Cell perch() {
        return crystal.offset(dx * (WALL + 1), -1, dz * (WALL + 1));
    }

    /** The bars to break, lowest first: a rising arrow comes in below the crystal's middle. */
    private List<Cell> gap() {
        List<Cell> out = new ArrayList<>();
        for (int up = -1; up <= 1; up++) out.add(crystal.offset(dx * WALL, up, dz * WALL));
        return out;
    }

    /** The next bars to break, or null with the side open. */
    public Cell nextBars(WorldView world) {
        for (Cell cell : gap()) {
            String state = world.state(cell);
            if (state != null && BARS.equals(BlockState.name(state))) return cell;
        }
        return null;
    }

    /** Whether an arrow gets in on this side. */
    public boolean open(WorldView world) {
        return nextBars(world) == null;
    }

    /** Where to stand, as {x, z}, to shoot through the gap: straight out from it, as far back as the bow carries. */
    public double[] stand(double bodyY, List<double[]> crystals) {
        return BossPlan.standToward(crystal.x() + 0.5, crystal.y(), crystal.z() + 0.5, dx, dz, bodyY, crystals);
    }
}
