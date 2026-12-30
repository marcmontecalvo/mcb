package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.Set;

/**
 * How a build job runs.
 *
 * @param margin         site margin around the footprint (the watch box adds one more)
 * @param until          stop early: null (finish), {@code "site"} or {@code "structure"}
 * @param protectedCells never edited by the job (a person's chest, a path)
 * @param keepCells      left as they are by site prep
 * @param setIn          something small is set into the ground as it is, a portal's frame say: it shuts nobody in, so in a cave
 *                       no walk leads out of a body builds it as in the open, and stays there when it is done
 */
public record BuildOptions(int margin, String until, Set<Cell> protectedCells, Set<Cell> keepCells, boolean setIn) {
    public static final String UNTIL_SITE = "site";
    public static final String UNTIL_STRUCTURE = "structure";

    public BuildOptions {
        if (margin < 0) throw new IllegalArgumentException("margin < 0: " + margin);
        if (until != null && !until.equals(UNTIL_SITE) && !until.equals(UNTIL_STRUCTURE)) {
            throw new IllegalArgumentException("until must be null, site or structure: " + until);
        }
        protectedCells = Set.copyOf(protectedCells);
        keepCells = Set.copyOf(keepCells);
    }

    public BuildOptions(int margin, String until, Set<Cell> protectedCells, Set<Cell> keepCells) {
        this(margin, until, protectedCells, keepCells, false);
    }

    public static BuildOptions defaults() {
        return new BuildOptions(1, null, Set.of(), Set.of());
    }

    public BuildOptions withUntil(String stop) {
        return new BuildOptions(margin, stop, protectedCells, keepCells, setIn);
    }

    public BuildOptions withProtected(Set<Cell> cells) {
        return new BuildOptions(margin, until, cells, keepCells, setIn);
    }

    public BuildOptions settingIn() {
        return new BuildOptions(margin, until, protectedCells, keepCells, true);
    }
}
