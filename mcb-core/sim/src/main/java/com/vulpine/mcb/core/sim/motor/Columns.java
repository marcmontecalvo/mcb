package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.Skyline;
import com.vulpine.mcb.core.nav.NavFacts;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The game's motion-blocking heightmap over a simulated world: each column read once, and again after a change in it. */
public final class Columns implements Skyline, WorldChanges {
    /** The cells of a column in the overworld. */
    private static final int BOTTOM = -64, HIGHEST = 319;

    private final WorldView world;
    private final RouteGeometry.Reader facts;
    private final Map<Long, Integer> tops = new HashMap<>();

    public Columns(NavTerrain terrain) {
        world = terrain.world();
        facts = NavFacts.reader(terrain, Set.of());
    }

    @Override
    public int top(int x, int z) {
        Integer known = tops.get(key(x, z));
        if (known == null) tops.put(key(x, z), known = scan(x, z));
        return known;
    }

    @Override
    public boolean fluid(int x, int z) {
        int top = top(x, z);
        var cell = top == UNKNOWN || top == BOTTOM ? null : facts.cell(x, top - 1, z);
        return cell != null && ((List<?>) cell.get("collision_boxes")).isEmpty();
    }

    private int scan(int x, int z) {
        for (int y = HIGHEST; y >= BOTTOM; y--) {
            String state = world.state(new Cell(x, y, z));
            if (state == null) return UNKNOWN;
            if (BlockState.isAir(state)) continue;
            var cell = facts.cell(x, y, z);
            if (cell == null) return UNKNOWN;
            if (!"minecraft:empty".equals(cell.get("fluid")) || !((List<?>) cell.get("collision_boxes")).isEmpty()) return y + 1;
        }
        return BOTTOM;
    }

    @Override public void onChange(Cell c, String before, String now) { tops.remove(key(c.x(), c.z())); }

    private static long key(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }
}
