package com.vulpine.mcb.core.arena.design;

import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/** Where arenas stand on the arena server: the lobby at spawn, arena slots in a row east of it, one stride apart. */
public final class Slots {
    public static final String LOBBY = "lobby";
    /** The lobby's minimum corner; its entry, the world spawn, lands on (0, 102, 0). */
    public static final Cell LOBBY_ORIGIN = new Cell(-12, 100, -12);
    /** Slot spacing: a full footprint plus a gap of 64 blocks. */
    public static final int STRIDE = PlanLimits.MAX_FOOTPRINT + 64;
    /** The world spawn: the lobby's team entry in world coordinates. */
    public static final Cell LOBBY_SPAWN = new Cell(0, 102, 0);

    private Slots() {}

    /** A built or registered arena: its name, minimum corner and extent. */
    public record Listed(String name, Cell origin, Cell size) {}

    /** The minimum corner of arena slot {@code index}: east of the lobby, one stride apart. */
    public static Cell slotOrigin(int index) {
        return new Cell(LOBBY_ORIGIN.x() + STRIDE * (index + 1), LOBBY_ORIGIN.y(), LOBBY_ORIGIN.z());
    }

    /** The lobby plan's single team entry in world coordinates. */
    public static Cell spawnOf(Plan lobby) {
        Cell entry = lobby.teams().values().iterator().next().entry();
        return new Cell(LOBBY_ORIGIN.x() + entry.x(), LOBBY_ORIGIN.y() + entry.y(), LOBBY_ORIGIN.z() + entry.z());
    }

    private static boolean overlaps(Cell aMin, Cell aMax, Cell bMin, Cell bMax) {
        return aMin.x() <= bMax.x() && bMin.x() <= aMax.x()
                && aMin.y() <= bMax.y() && bMin.y() <= aMax.y()
                && aMin.z() <= bMax.z() && bMin.z() <= aMax.z();
    }

    private static Cell far(Cell origin, int sx, int sy, int sz) {
        return new Cell(origin.x() + sx - 1, origin.y() + sy - 1, origin.z() + sz - 1);
    }

    /** Where arena {@code name} stands: its registered origin, else the first slot whose full span touches none. */
    public static Cell originFor(String name, List<Listed> listed) {
        for (Listed entry : listed) if (entry.name().equals(name)) return entry.origin();
        int index = 0;
        while (true) {
            Cell origin = slotOrigin(index);
            Cell end = far(origin, PlanLimits.MAX_FOOTPRINT, PlanLimits.MAX_HEIGHT, PlanLimits.MAX_FOOTPRINT);
            boolean taken = false;
            for (Listed entry : listed) {
                Cell other = far(entry.origin(), entry.size().x(), entry.size().y(), entry.size().z());
                if (overlaps(origin, end, entry.origin(), other)) {
                    taken = true;
                    break;
                }
            }
            if (!taken) return origin;
            index++;
        }
    }
}
