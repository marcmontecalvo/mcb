package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.Set;

/** Whether a body can fly from a cell to outside the building. Remembers what it found: make a new one when the world changes. */
public final class Exits {
    /** A space this large is never one the building has just closed off. */
    private static final int LARGE = 3_000;

    private final Air air;
    private final Box building;
    private final Set<Cell> open = new HashSet<>();
    private final Set<Cell> sealed = new HashSet<>();

    public Exits(Air air, Box building) {
        this.air = air;
        this.building = building;
    }

    public boolean open(Cell from) {
        if (!building.contains(from) || open.contains(from)) return true;
        if (sealed.contains(from)) return false;
        FlyPath.Search search = FlyPath.search(air, Air.centre(from),
                cell -> !building.contains(cell) || open.contains(cell), this::left, LARGE);
        if (search.path().isEmpty() && !search.capped()) {
            sealed.addAll(search.seen());
            sealed.add(from);
            return false;
        }
        search.path().ifPresent(open::addAll);
        open.add(from);
        return true;
    }

    private double left(Cell cell) {
        int x = Math.min(cell.x() - building.min().x(), building.max().x() - cell.x());
        int y = Math.min(cell.y() - building.min().y(), building.max().y() - cell.y());
        int z = Math.min(cell.z() - building.min().z(), building.max().z() - cell.z());
        return Math.max(0, Math.min(x, Math.min(y, z)) + 1);
    }
}
