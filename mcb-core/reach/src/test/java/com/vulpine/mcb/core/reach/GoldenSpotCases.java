package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** What the spot goldens share: worlds of one file, the goal a recorded case stands for, and the pinned-difference check. */
final class GoldenSpotCases {
    static final String STONE = "minecraft:stone";
    static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";

    private GoldenSpotCases() {}

    static void expect(GoldenReach.Tally tally, Map<String, Set<Integer>> pinned) {
        tally.write();
        var actual = new TreeMap<String, Set<Integer>>(tally.found);
        assertEquals(new TreeMap<>(pinned), actual, () -> tally.name + " differences changed; see build/golden-report/" + tally.name + ".txt");
    }

    /** Every world of a file, built once; {@code unlistedIsAir} reads an unlisted cell as air, as the Python recordings do. */
    static Map<String, ReachWorld> worlds(Map<String, Object> file, boolean unlistedIsAir) {
        var out = new HashMap<String, ReachWorld>();
        @SuppressWarnings("unchecked")
        var names = ((Map<String, Object>) file.get("worlds")).keySet();
        for (String id : names) out.put(id, GoldenWorlds.world(file, id, unlistedIsAir));
        return out;
    }

    /**
     * The goal a body with these attributes pursues: a place of {@code placing_state} (any block, or
     * scaffolding when {@code placing_scaffold}) into a cell that takes one, else Python's {@code interacts},
     * which is the executor's use of the block.
     */
    static Goal.Reach goal(Map<String, Object> c, Cell target) {
        return goal(c, target, Boolean.TRUE.equals(c.get("placing")));
    }

    /** As {@link #goal(Map, Cell)} for a recording that did not store {@code placing}: precise_stance and a cell that takes a block. */
    static Goal.Reach goal(Map<String, Object> c, Cell target, boolean placing) {
        var avoid = cells(c.get("avoid"));
        if (!placing) return new Goal.Reach(target, Goal.Purpose.USE, null, avoid);
        String state = (String) c.get("placing_state");
        if (state == null) state = Boolean.TRUE.equals(c.get("placing_scaffold")) ? SCAFFOLD : STONE;
        return new Goal.Reach(target, Goal.Purpose.PLACE, state, avoid);
    }

    @SuppressWarnings("unchecked")
    static Set<Cell> cells(Object list) {
        var out = new java.util.TreeSet<Cell>();
        if (list != null) for (Object o : (List<Object>) list) out.add(GoldenReach.cell(o));
        return out;
    }

    @SuppressWarnings("unchecked")
    static List<Cell> cellList(Object list) {
        var out = new ArrayList<Cell>();
        for (Object o : (List<Object>) list) out.add(GoldenReach.cell(o));
        return out;
    }

    /** The feet cell of a recorded float position. */
    @SuppressWarnings("unchecked")
    static Cell here(Object position) {
        var p = (List<Object>) position;
        return new Cell((int) Math.floor(((Number) p.get(0)).doubleValue()), (int) Math.floor(((Number) p.get(1)).doubleValue()),
            (int) Math.floor(((Number) p.get(2)).doubleValue()));
    }
}
