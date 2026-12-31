package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@link Columns}' answers, kept until a block of the column changes. A plan asks for the column under every block of the
 * upper floors that nothing holds up yet, with each block that is placed: on a mansion that was 40 of 100 ticks.
 */
public final class ColumnMemo implements Columns.Search {
    /** One question about a column of the ground: from which height, and whether scaffolding has to stand in it. */
    private record Ask(int top, boolean scaffolding) {}

    private final WorldView world;
    private final BlockFacts facts;
    private final Set<Cell> reserved, drawn;
    private final Map<Column, Map<Ask, Optional<Cell>>> known = new HashMap<>();

    /** {@code reserved}: where no column goes; {@code drawn}: of those the blocks of the drawing alone, without the gaps it closes. */
    public ColumnMemo(WorldView world, BlockFacts facts, Set<Cell> reserved, Set<Cell> drawn) {
        this.world = world;
        this.facts = facts;
        this.reserved = reserved;
        this.drawn = drawn;
    }

    /** The block in this cell changed. */
    public void changed(Cell c) {
        known.remove(Column.of(c));
    }

    /** Anything may have changed. */
    public void clear() {
        known.clear();
    }

    @Override
    public Cell scaffoldPos(Cell pos, boolean sideways, boolean level, boolean scaffolding) {
        Cell found = Columns.scaffoldPos(pos, sideways, level, (x, z, top) -> foot(x, z, top, scaffolding));
        if (found != null || !scaffolding || !alone(pos)) return found;
        return Columns.scaffoldPos(pos, sideways, level, (x, z, top) -> Columns.columnScaffold(x, z, top, world, facts, reserved, true, HIGH));
    }

    /** As high as a drawing goes. */
    private static final int HIGH = 384;

    /** Nothing of the drawing is beside it: no other block will ever carry it, however high it hangs. */
    private boolean alone(Cell pos) {
        for (int[] v : Dirs.NEIGHBOURS) if (drawn.contains(Dirs.add(pos, v))) return false;
        return true;
    }

    @Override
    public Cell bridge(Cell pos) {
        Cell beside = Columns.bridge(pos, world, facts, reserved, (x, z, top) -> foot(x, z, top, true));
        // a lamp let into a floor over a gap that is closed for good: the column stands in there, and is taken out through the floor
        return beside != null ? beside : Columns.columnScaffold(pos.x(), pos.z(), pos.y() - 1, world, facts, drawn, true);
    }

    @Override
    public Cell beside(Cell pos) {
        Cell over = pos.offset(0, 1, 0), under = pos.offset(0, -1, 0);
        if (gap(over) && States.isSolid(world.state(over.offset(0, 1, 0)), facts)) return over;
        // only where no column stands: from the floor of an open room it is quicker
        if (!gap(under) || !reserved.contains(under)) return null;
        for (int[] v : Dirs.FLAT) {
            String wall = world.state(Dirs.add(under, v));
            if (States.isSolid(wall, facts) && !States.isScaffolding(wall)) return under;
        }
        return null;
    }

    private boolean gap(Cell c) {
        String state = world.state(c);
        return state != null && !drawn.contains(c) && States.AIR.contains(States.parse(state).name());
    }

    private Cell foot(int x, int z, int top, boolean scaffolding) {
        return known.computeIfAbsent(new Column(x, z), k -> new HashMap<>())
            .computeIfAbsent(new Ask(top, scaffolding), k -> Optional.ofNullable(Columns.columnScaffold(x, z, top, world, facts, reserved, scaffolding)))
            .orElse(null);
    }
}
