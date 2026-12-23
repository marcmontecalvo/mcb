package com.vulpine.mcb.core.build.site;

import static com.vulpine.mcb.core.build.site.SiteRules.BORROW_MAX;
import static com.vulpine.mcb.core.build.site.SiteRules.BORROW_RADIUS;
import static com.vulpine.mcb.core.build.site.SiteRules.FILL;
import static com.vulpine.mcb.core.build.site.SiteRules.FILLERS;
import static com.vulpine.mcb.core.build.site.SiteRules.HIGH;
import static com.vulpine.mcb.core.build.site.SiteRules.SOILS;
import static com.vulpine.mcb.core.build.site.SiteRules.ident;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What to fill with, where to borrow it, and the order columns of a hole are worked in (site_prep.py). */
public final class Fill {
    private static final int[][] D4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private Fill() {}

    /**
     * Held fill material by item in {@link SiteRules#FILLERS} order; of a block the house is built from, only what is
     * held beyond the house's own count (run 20261121T180806599463Z: the house's cobblestone must be there when its
     * foundation is laid).
     */
    public static Map<String, Integer> stock(Map<String, Integer> inventory, Template template) {
        Map<String, Integer> house = new HashMap<>();
        template.cells().counts().forEach((state, n) -> house.merge(ident(state), n, Integer::sum));
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String item : FILLERS) {
            int n = inventory.getOrDefault(item, 0) - house.getOrDefault(item, 0);
            if (n > 0) out.put(item, n);
        }
        return out;
    }

    /**
     * The filler for a cell at height {@code y}: soil on the ground layer and above, stone in the layers under it,
     * each while any is held, else whatever is; null when nothing is held. The first held item in stock order wins.
     */
    public static String item(Map<String, Integer> stock, int y, int ground) {
        String soil = null, stone = null;
        for (Map.Entry<String, Integer> e : stock.entrySet()) {
            if (e.getValue() <= 0) continue;
            if (SOILS.contains(e.getKey())) {
                if (soil == null) soil = e.getKey();
            } else if (stone == null) {
                stone = e.getKey();
            }
        }
        String first = y >= ground ? soil : stone, then = y >= ground ? stone : soil;
        return first != null ? first : then;
    }

    /**
     * Dirt above ground level just outside the area, cut for fill: one connected mound at a time, from the side facing
     * the area, top layer first. Nearest-to-the-body scattered a cut over two mounds on opposite sides of the house
     * (run 32, third cut). At most min(need, BORROW_MAX) cells. {@code body} is the body's position.
     */
    public static List<Cell> hillDirt(Site site, WorldView world, Set<Cell> protectedCells, Cell body, int need) {
        List<Cell> found = new ArrayList<>();
        for (int x = site.x0() - BORROW_RADIUS; x <= site.x1() + BORROW_RADIUS; x++) {
            for (int z = site.z0() - BORROW_RADIUS; z <= site.z1() + BORROW_RADIUS; z++) {
                if (site.contains(new Cell(x, 0, z))) continue;
                for (int y = site.groundY() + 1; y < site.groundY() + HIGH; y++) {
                    Cell pos = new Cell(x, y, z);
                    String id = ident(world.state(pos));
                    if (!protectedCells.contains(pos) && (FILL.equals(id) || "minecraft:grass_block".equals(id))) {
                        found.add(pos);
                    }
                }
            }
        }
        Comparator<Cell> order = Comparator.<Cell>comparingInt(p -> offSite(site, p))
            .thenComparingInt(p -> flat(p, body)).thenComparingInt(p -> -p.y());
        found.sort(order); // stable: ties keep the scan order, as Python's sorted does
        int want = Math.max(0, Math.min(need, BORROW_MAX));
        List<Cell> out = new ArrayList<>();
        List<Cell> left = found;
        while (!left.isEmpty() && out.size() < want) {
            Set<Column> columns = new HashSet<>();
            for (Cell p : left) columns.add(Column.of(p));
            Set<Column> patch = new HashSet<>();
            Deque<Column> stack = new ArrayDeque<>();
            stack.push(Column.of(left.get(0)));
            while (!stack.isEmpty()) {
                Column c = stack.pop();
                if (patch.contains(c) || !columns.contains(c)) continue;
                patch.add(c);
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) stack.push(new Column(c.x() + dx, c.z() + dz));
            }
            List<Cell> rest = new ArrayList<>();
            for (Cell p : left) (patch.contains(Column.of(p)) ? out : rest).add(p);
            left = rest;
        }
        return out.size() > want ? new ArrayList<>(out.subList(0, want)) : out;
    }

    private static int offSite(Site s, Cell p) {
        int dx = Math.max(Math.max(s.x0() - p.x(), 0), p.x() - s.x1());
        int dz = Math.max(Math.max(s.z0() - p.z(), 0), p.z() - s.z1());
        return dx * dx + dz * dz;
    }

    private static int flat(Cell a, Cell b) {
        int dx = a.x() - b.x(), dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    /**
     * Each fill column's distance from the nearest column that is not filled: 1 is the perimeter (it walls the rest
     * off from the open water), then inward.
     */
    public static Map<Column, Integer> rings(Set<Column> columns) {
        Map<Column, Integer> ring = new HashMap<>();
        List<Column> frontier = new ArrayList<>();
        for (Column c : columns) {
            for (int[] d : D4) {
                if (!columns.contains(new Column(c.x() + d[0], c.z() + d[1]))) {
                    ring.put(c, 1);
                    frontier.add(c);
                    break;
                }
            }
        }
        while (!frontier.isEmpty()) {
            List<Column> next = new ArrayList<>();
            for (Column c : frontier) {
                for (int[] d : D4) {
                    Column n = new Column(c.x() + d[0], c.z() + d[1]);
                    if (columns.contains(n) && !ring.containsKey(n)) {
                        ring.put(n, ring.get(c) + 1);
                        next.add(n);
                    }
                }
            }
            frontier = next;
        }
        return ring;
    }

    /**
     * The cell each column fills next (its lowest), sorted by x, z. The top cell of a column waits while a column
     * around it still has cells below the ground: the user's way with a pond, the bottom layers first, then the top,
     * so the body can work from the lower layer it made (from the bank, the bottom of a two-deep pond is 4.62 under
     * the eye, past the 4.5 reach).
     */
    public static List<Cell> workable(Set<Cell> todo, int ground) {
        Map<Column, Integer> lowest = new HashMap<>();
        for (Cell c : todo) lowest.merge(Column.of(c), c.y(), Math::min);
        Set<Column> deep = new HashSet<>();
        lowest.forEach((col, y) -> {
            if (y < ground) deep.add(col);
        });
        List<Cell> out = new ArrayList<>();
        lowest.forEach((col, y) -> {
            if (y >= ground && nearDeep(col, deep)) return;
            out.add(new Cell(col.x(), y, col.z()));
        });
        out.sort(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z));
        return out;
    }

    private static boolean nearDeep(Column col, Set<Column> deep) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (deep.contains(new Column(col.x() + dx, col.z() + dz))) return true;
        return false;
    }

    /**
     * Standing on the working surface, any cell; standing lower (on the pond's lower layer), only cells below the
     * feet: never wall in the body's own level. Never the body's own column.
     */
    public static boolean mayFillFrom(Cell here, Cell p, int ground) {
        return !Column.of(p).equals(Column.of(here)) && (here.y() > ground || p.y() < here.y());
    }
}
