package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.world.Cell;

/**
 * Where a companion comes into the world and where it comes back. Never a guessed column: one over the ocean drowned
 * the body, and a body in water never settles. A null answer means there is nowhere known to go; the caller says so.
 */
public final class SpawnSpot {
    private SpawnSpot() { }

    /** The first start: where the body was kept, else the world spawn. */
    public static Cell start(Cell saved, Cell worldSpawn) {
        return saved != null ? saved : worldSpawn;
    }

    /**
     * The way back into the world. A body that died (its things lie where it died) comes back at the world spawn like a
     * vanilla player, not beside what killed it; one that left the world without dying comes back where it was.
     */
    public static Cell back(boolean died, Cell worldSpawn, Cell lastGood, Cell saved) {
        Cell kept = lastGood != null ? lastGood : start(saved, worldSpawn);
        return died && worldSpawn != null ? worldSpawn : kept;
    }

    /** What the body says to everyone when it is back after a death; {@code where} is null when it is not known. */
    public static String deathLine(Cell where) {
        String at = where == null ? "" : " at " + where.x() + " " + where.y() + " " + where.z();
        return "I died" + at + "; my things are there (place 'death'). I'm back.";
    }
}
