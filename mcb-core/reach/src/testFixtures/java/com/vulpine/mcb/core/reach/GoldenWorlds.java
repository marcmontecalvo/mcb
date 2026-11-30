package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds reach worlds from a golden file's {@code shapes} and {@code worlds} tables. The caller
 * parses the file into plain maps and lists (Gson's {@code fromJson(text, Map.class)} does), so
 * this fixture needs no JSON library of its own.
 */
public final class GoldenWorlds {
    private GoldenWorlds() {}

    /**
     * The world named {@code worldId} of a golden file: its cells (unlisted cells are unknown) over
     * the file's own collision and outline tables, on top of vanilla for states the tables omit.
     */
    public static ReachWorld world(Map<String, Object> file, String worldId) {
        return world(file, worldId, false);
    }

    /**
     * As {@link #world(Map, String)}, optionally reading every unlisted cell as air: the Python
     * recordings treat a missing cell as nothing in the way, reach treats it as not loaded.
     */
    @SuppressWarnings("unchecked")
    public static ReachWorld world(Map<String, Object> file, String worldId, boolean unlistedIsAir) {
        var shapes = (Map<String, Object>) file.get("shapes");
        var table = ShapeTable.of(boxes((Map<String, Object>) shapes.get("collision")), boxes((Map<String, Object>) shapes.get("outline")));
        var cells = new HashMap<Cell, String>();
        for (Object row : (List<Object>) ((Map<String, Object>) file.get("worlds")).get(worldId)) {
            var r = (List<Object>) row;
            cells.put(new Cell(number(r.get(0)), number(r.get(1)), number(r.get(2))), (String) r.get(3));
        }
        return new ReachWorld(unlistedIsAir ? c -> cells.getOrDefault(c, "minecraft:air") : cells::get, table, ReachFixtures.blocks());
    }

    /** {@code [x0,y0,z0,x1,y1,z1]} lists per state, as Box3s. */
    @SuppressWarnings("unchecked")
    static Map<String, List<Box3>> boxes(Map<String, Object> table) {
        var out = new HashMap<String, List<Box3>>();
        for (var e : table.entrySet()) {
            var list = new ArrayList<Box3>();
            for (Object b : (List<Object>) e.getValue()) {
                var v = (List<Object>) b;
                list.add(new Box3(d(v.get(0)), d(v.get(1)), d(v.get(2)), d(v.get(3)), d(v.get(4)), d(v.get(5))));
            }
            out.put(e.getKey(), list);
        }
        return out;
    }

    private static int number(Object o) { return ((Number) o).intValue(); }

    private static double d(Object o) { return ((Number) o).doubleValue(); }
}
