package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * An iron door or hatch that a button, lever or plate opens reads as an open passage, like a door a hand opens
 * ({@link HandOpened}), but only for a body that comes from where it gets at the switch. The reader puts that into the
 * cell's facts, and the planner asks before it steps in.
 */
public interface SwitchedDoor {
    String KEY = "opened_from";

    /** A body standing there can open the door. */
    boolean from(int x, int y, int z);

    /** The door's cell as it reads once the body has opened it. */
    static Map<String, Object> opened(Map<String, Object> facts, SwitchedDoor door) {
        Map<String, Object> open = new HashMap<>(facts);
        open.put("collision_boxes", List.of());
        open.put(KEY, door);
        return open;
    }

    /** The cell of a hatch over a ladder, for a body that climbs through it. */
    static Map<String, Object> hatch(Map<String, Object> facts, SwitchedDoor door) {
        Map<String, Object> rung = HandOpened.rung(facts);
        rung.put(KEY, door);
        return rung;
    }

    /** Whether a body may step into this cell from there; true for any cell but such a door. */
    static boolean enters(Map<String, Object> cell, int x, int y, int z) {
        return cell == null || !(cell.get(KEY) instanceof SwitchedDoor door) || door.from(x, y, z);
    }
}
