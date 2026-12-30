package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Whether the way of a walk that has not set out yet is still open. With ten bodies at work the board is another one on
 * every tick, and a new search through the floors of a large building on each of them took nearly half of the server's
 * time (the live tower, December 30: ten seconds behind). So one way is kept, and as long as the blocks it goes by are the
 * same nothing is searched.
 */
final class WayWatch {
    /** From the floor under a cell of the way to the room over the head for a jump. */
    private static final int UNDER = -1, OVER = 2;
    /** Cells the search for a way takes in; one that is longer is judged once by {@link WorkReach.Ways}. */
    private static final int LIMIT = 2_500;

    private long version;
    /** The blocks the way goes by, as they were when it was found; null while none is known. */
    private Map<Cell, String> blocks;
    /** No way was found within the limit, though one may be there: it is not looked for again. */
    private boolean far;

    /** A walk was decided on with the board at this version: its way was open then. */
    void begin(long version) {
        this.version = version;
        blocks = null;
        far = false;
    }

    /** No walk leads from {@code feet} to {@code stand} any more. */
    boolean cut(WorkReach reach, WorldView world, Cell feet, Cell stand, long now) {
        if (now == version || far) return false;
        version = now;
        if (blocks != null && blocks.entrySet().stream().allMatch(e -> Objects.equals(world.state(e.getKey()), e.getValue()))) return false;
        blocks = null;
        List<Cell> way = reach.wayOut(feet, Map.of(), stand::equals, LIMIT, c -> steps(c, stand), Set.of());
        if (way == null) {
            far = reach.ways(feet).to(stand, List.of());
            return !far;
        }
        blocks = new HashMap<>();
        for (Cell c : way) for (int dy = UNDER; dy <= OVER; dy++) {
            Cell by = c.offset(0, dy, 0);
            blocks.put(by, world.state(by));
        }
        return false;
    }

    /** The steps a walk takes at least. */
    private static int steps(Cell from, Cell to) {
        return Math.abs(from.x() - to.x()) + Math.abs(from.z() - to.z());
    }
}
