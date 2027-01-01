package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The last cells that moved the board's version, so that a reader that was up to date at one version catches up on
 * those cells alone. Holds a fixed number of them: a reader further behind than that reads the whole board again.
 */
final class ChangeLog {
    /** A build changes a cell or two a tick; a chunk that loads or a blast changes some thousands at once. */
    static final int SIZE = 4096;

    private final Cell[] cells = new Cell[SIZE];
    private final long[] versions = new long[SIZE];
    /** Changes added so far; the newest is at {@code added - 1}, modulo the size. */
    private long added;
    /** The version of the newest change that was dropped: whoever is older than that has missed some. */
    private long dropped = Long.MIN_VALUE;

    /** {@code cell} is one of the reasons the board is now at {@code version}; versions never go down. */
    void add(long version, Cell cell) {
        int at = (int) (added++ % SIZE);
        if (cells[at] != null) dropped = versions[at];
        cells[at] = cell;
        versions[at] = version;
    }

    /** The cells that changed most among the last ones, and how often: a clock that runs beside the build. */
    Map<Cell, Integer> most(int few) {
        Map<Cell, Integer> times = new HashMap<>();
        for (Cell c : cells) if (c != null) times.merge(c, 1, Integer::sum);
        Map<Cell, Integer> out = new LinkedHashMap<>();
        times.entrySet().stream().filter(e -> e.getValue() >= OFTEN).sorted(Map.Entry.<Cell, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
            .limit(few).forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    private static final int OFTEN = 20;

    /** Hands over each cell changed after {@code version}, newest first; false, and nothing, when some were dropped. */
    boolean since(long version, Consumer<Cell> out) {
        if (version < dropped) return false;
        for (long n = added - 1; n >= Math.max(0, added - SIZE); n--) {
            int at = (int) (n % SIZE);
            if (versions[at] <= version) break;
            out.accept(cells[at]);
        }
        return true;
    }
}
