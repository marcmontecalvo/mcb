package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Checks only cells returned by the configured sensor. Missing facts never mean air. */
public final class RouteGeometry implements RouteMotor.Geometry {
    /** Sensor facts of one cell ({@code block}, {@code fluid}, {@code collision_boxes}, {@code properties}), null when unknown. */
    public interface Reader { Map<String, Object> cell(int x, int y, int z); }
    private record Key(int x, int y, int z) {
        @Override public int hashCode() { return Long.hashCode(RoutePlanner.key(x, y, z)); }
    }
    private static final Set<String> HAZARDS = Set.of("minecraft:lava", "minecraft:fire", "minecraft:nether_portal", "minecraft:end_portal", "minecraft:soul_fire",
            "minecraft:powder_snow", "minecraft:cactus", "minecraft:sweet_berry_bush", "minecraft:magma_block",
            "minecraft:campfire", "minecraft:soul_campfire", "minecraft:bubble_column", "minecraft:wither_rose");
    private static final Set<String> NO_FLUID = Set.of("minecraft:empty", "empty", "");
    private final Reader reader;
    private final Map<Key, Map<String, Object>> cache = new HashMap<>();
    private final Map<Key, Double> escapeCache = new HashMap<>();
    private final Map<Key, Integer> columnAirCache = new HashMap<>();
    public RouteGeometry(Reader reader) { this.reader = reader; }
    private Map<String, Object> cell(int x, int y, int z) {
        var key = new Key(x, y, z);
        var known = cache.get(key);
        if (known != null || cache.containsKey(key)) return known;
        var read = reader.cell(x, y, z);
        cache.put(key, read);
        return read;
    }
    private boolean admitted(Map<String, Object> cell) {
        return cell != null && !HAZARDS.contains(cell.get("block")) && NO_FLUID.contains(cell.getOrDefault("fluid", "minecraft:empty"));
    }
    /** A block with water in it, such as the stairs of a bath: where it is a whole block high its top is over the water, and as dry as any floor. */
    static boolean holdsWater(Map<String, Object> cell) {
        return cell != null && !HAZARDS.contains(cell.get("block")) && "minecraft:water".equals(cell.get("fluid")) && !boxes(cell).isEmpty();
    }
    private static List<?> boxes(Map<String, Object> cell) {
        return cell.get("collision_boxes") instanceof List<?> list ? list : List.of();
    }
    private static double coordinate(List<?> box, int index) { return ((Number) box.get(index)).doubleValue(); }

    private static boolean waterFluid(Object fluid) {
        return "minecraft:water".equals(fluid) || "minecraft:flowing_water".equals(fluid);
    }

    /** Feet at this height are in the bowl of a composter or a cauldron. */
    static boolean inBowl(Map<String, Object> cell, double feet) {
        return cell != null && feet - Math.floor(feet + 1e-6) > 1e-6 && cell.get("block") instanceof String name
                && (name.endsWith("cauldron") || name.equals("minecraft:composter"));
    }

    /** The 0.6-wide body column at (x, z) from bottom to top meets no collision box, hazard or unknown cell. */
    public boolean clear(double x, double z, double bottom, double top) {
        return clear(x, z, bottom, top, Set.of(), Set.of());
    }

    /** As {@link #clear(double, double, double, double)}, for a body on its way out of the hazards at {@code leaving}, which touches the blocks at {@code grazed} by a hair. */
    private boolean clear(double x, double z, double bottom, double top, Set<Key> leaving, Set<Key> grazed) {
        double radius = .3 - 1e-6;
        int feet = (int)Math.floor(bottom + 1e-6);
        for (int cx = (int)Math.floor(x - radius); cx <= Math.floor(x + radius); cx++)
            for (int cz = (int)Math.floor(z - radius); cz <= Math.floor(z + radius); cz++)
                for (int cy = feet; cy < Math.ceil(top - 1e-6); cy++) {
                    var cell = cell(cx, cy, cz);
                    if (!leaving.isEmpty() && leaving.contains(new Key(cx, cy, cz))) continue;
                    // Wading (RoutePlanner.clearColumn): water in the feet cell only; the head stays dry.
                    if ((cy == feet || cy == feet + 1 && inBowl(cell((int) Math.floor(x), feet, (int) Math.floor(z)), bottom)) && cell != null && waterFluid(cell.get("fluid"))
                            && List.of().equals(cell.get("collision_boxes")) && !HAZARDS.contains(cell.get("block"))) continue;
                    // So is the water in a slab or a stair it stands on the low part of.
                    if (!admitted(cell) && !(cy == feet && holdsWater(cell))) return false;
                    // The sensed plate and posts are the stable shape for a body above; beside or inside a column
                    // vanilla gives scaffolding no collision (ScaffoldingBlock.getCollisionShape).
                    if (scaffolding(cell)) continue;
                    double wide = !grazed.isEmpty() && grazed.contains(new Key(cx, cy, cz)) ? radius - HAIR : radius;
                    if (meets(cell, cx, cy, cz, x, z, bottom, top, wide)) return false;
                }
        return true;
    }

    /** Whether a collision box of this cell reaches into the body column at (x, z) from bottom to top. */
    private static boolean meets(Map<String, Object> cell, int cx, int cy, int cz, double x, double z, double bottom, double top) {
        return meets(cell, cx, cy, cz, x, z, bottom, top, .3 - 1e-6);
    }

    /** So deep in a block a body stands that had it put beside itself: the game lets it go out again. */
    private static final double HAIR = .05;

    /** The blocks a body here is in by no more than {@link #HAIR}. */
    private Set<Key> grazed(double x, double z, double bottom, double top) {
        double radius = .3 - 1e-6;
        Set<Key> out = new HashSet<>();
        for (int cx = (int) Math.floor(x - radius); cx <= Math.floor(x + radius); cx++)
            for (int cz = (int) Math.floor(z - radius); cz <= Math.floor(z + radius); cz++)
                for (int cy = (int) Math.floor(bottom + 1e-6); cy < Math.ceil(top - 1e-6); cy++) {
                    var cell = cell(cx, cy, cz);
                    if (admitted(cell) && !scaffolding(cell) && meets(cell, cx, cy, cz, x, z, bottom, top)
                            && !meets(cell, cx, cy, cz, x, z, bottom, top, radius - HAIR)) out.add(new Key(cx, cy, cz));
                }
        return out;
    }

    private static boolean meets(Map<String, Object> cell, int cx, int cy, int cz, double x, double z, double bottom, double top, double radius) {
        for (var entry : boxes(cell)) {
            var box = (List<?>) entry;
            if (cx + coordinate(box, 0) < x + radius && cx + coordinate(box, 3) > x - radius
                    && cz + coordinate(box, 2) < z + radius && cz + coordinate(box, 5) > z - radius
                    && cy + coordinate(box, 1) < top - 1e-6 && cy + coordinate(box, 4) > bottom + 1e-6) return true;
        }
        return false;
    }

    private interface Cell { boolean test(Map<String, Object> cell, int x, int y, int z); }

    /** Whether some cell the 0.6-wide body column at (x, z) from bottom to top reaches into is one of these. */
    private boolean any(double x, double z, double bottom, double top, Cell of) {
        double radius = .3 - 1e-6;
        for (int cx = (int) Math.floor(x - radius); cx <= Math.floor(x + radius); cx++)
            for (int cz = (int) Math.floor(z - radius); cz <= Math.floor(z + radius); cz++)
                for (int cy = (int) Math.floor(bottom + 1e-6); cy < Math.ceil(top - 1e-6); cy++)
                    if (of.test(cell(cx, cy, cz), cx, cy, cz)) return true;
        return false;
    }

    /** A block stands in the body's way there. Unlike {@link #clear}: hazards, water and unknown cells do not stop a body. */
    boolean blocked(double x, double z, double bottom, double top) {
        return any(x, z, bottom, top, (cell, cx, cy, cz) -> cell != null && !scaffolding(cell) && meets(cell, cx, cy, cz, x, z, bottom, top));
    }

    /** A body there is in a cell of lava, fire or another hazard, or in one it knows nothing of. */
    boolean touchesHazard(double x, double z, double bottom, double top) {
        return any(x, z, bottom, top, (cell, cx, cy, cz) -> cell == null || harmful(cell));
    }

    private static boolean harmful(Map<String, Object> cell) {
        return HAZARDS.contains(cell.get("block")) || String.valueOf(cell.getOrDefault("fluid", "")).contains("lava");
    }

    /** The ground under a body: how many of its four corners are over a safe floor, and the highest of those (NaN: none). */
    record Footing(int corners, double floor) {}

    /** What a body at (x, z) with its feet at `feet` comes down on, no deeper than `lowest`. */
    Footing footing(double x, double z, double feet, double lowest) {
        int corners = 0;
        double highest = Double.NaN;
        for (double ox : CORNERS) for (double oz : CORNERS) {
            double floor = floorUnder(x + ox, z + oz, feet, lowest);
            if (Double.isNaN(floor)) continue;
            corners++;
            if (!(highest >= floor)) highest = floor;
        }
        return new Footing(corners, highest);
    }
    private static final double[] CORNERS = {-.299999, .299999};

    /** The first floor under a point, NaN when a hazard or an unknown cell comes before it, or none by `lowest`. */
    private double floorUnder(double worldX, double worldZ, double feet, double lowest) {
        int x = (int) Math.floor(worldX), z = (int) Math.floor(worldZ);
        // a floor's box may stand taller than its cell (a fence): the cell under `lowest` can still carry it
        for (int y = (int) Math.floor(feet + 1e-6); y >= (int) Math.floor(lowest) - 1; y--) {
            var cell = cell(x, y, z);
            if (cell == null || harmful(cell)) return Double.NaN;
            double top = Double.NaN;
            var floors = scaffolding(cell) && boxes(cell).isEmpty() ? List.of(List.<Object>of(0, 0, 0, 1, 1, 1)) : boxes(cell);
            for (var entry : floors) {
                var box = (List<?>) entry;
                double height = y + coordinate(box, 4);
                if (height > feet + 1e-6 || worldX < x + coordinate(box, 0) || worldX > x + coordinate(box, 3)
                        || worldZ < z + coordinate(box, 2) || worldZ > z + coordinate(box, 5)) continue;
                if (!(top >= height)) top = height;
            }
            if (!Double.isNaN(top)) return top >= lowest - 1e-6 ? top : Double.NaN;
        }
        return Double.NaN;
    }

    private double support(double worldX, double worldZ, double low, double high) {
        return support(worldX, worldZ, low, high, Double.POSITIVE_INFINITY);
    }

    /**
     * The highest floor under (worldX, worldZ) topped within [low, high]. A scaffolding top carries only a
     * body whose feet are already at or above it (vanilla ScaffoldingBlock.getCollisionShape: isAbove);
     * beside or inside the cell it has no collision, so a body there stands on what is under it.
     */
    private double support(double worldX, double worldZ, double low, double high, double feet) {
        int x = (int)Math.floor(worldX), z = (int)Math.floor(worldZ);
        double found = Double.NaN;
        for (int y = (int)Math.floor(low) - 1; y <= Math.floor(high); y++) {
            var cell = cell(x, y, z);
            boolean brim = !admitted(cell) && holdsWater(cell);
            if (!admitted(cell) && !brim) continue;
            // Scaffolding senses with no collision, but a body above it (not sneaking) stands on its top.
            boolean scaffold = scaffolding(cell);
            var floor = boxes(cell).isEmpty() && scaffold ? List.of(List.<Object>of(0, 0, 0, 1, 1, 1)) : boxes(cell);
            for (var entry : floor) {
                var box = (List<?>) entry;
                double height = y + coordinate(box, 4);
                if (height < low - 1e-6 || height > high + 1e-6) continue;
                if (brim && height < y + 1 - 1e-6 && !admitted(cell(x, y + 1, z))) continue; // under water; with air over it one stands there to the knees
                if (scaffold && height > feet + 1e-5) continue;
                if (worldX < x + coordinate(box, 0) - 1e-6 || worldX > x + coordinate(box, 3) + 1e-6
                        || worldZ < z + coordinate(box, 2) - 1e-6 || worldZ > z + coordinate(box, 5) + 1e-6) continue;
                if (Double.isNaN(found) || height > found) found = height;
            }
        }
        return found;
    }

    // Match RoutePlanner.water: collision-free source fluid includes seagrass.
    // Flowing/falling water, solid waterlogged blocks and hazards remain excluded.
    // Scaffolding too: RoutePlanner plans climbs through it, so the motor must be able to follow them.
    private static final Set<String> CLIMBABLE = Set.of("minecraft:ladder", "minecraft:vine", "minecraft:scaffolding", "minecraft:twisting_vines",
            "minecraft:twisting_vines_plant", "minecraft:weeping_vines", "minecraft:weeping_vines_plant",
            "minecraft:cave_vines", "minecraft:cave_vines_plant");
    private static boolean stillWater(Map<String, Object> cell) {
        if (cell == null || !"minecraft:water".equals(cell.get("fluid"))
                || HAZARDS.contains(cell.get("block")) || !List.of().equals(cell.get("collision_boxes"))) return false;
        Object level = cell.get("properties") instanceof Map<?, ?> properties ? properties.get("level") : null;
        return level == null || "0".equals(level);
    }
    private boolean waterAt(int x, int z, double level) {
        return level == Math.rint(level) && stillWater(cell(x, (int) level - 1, z));
    }

    private static boolean collisionFree(Map<String, Object> cell) {
        return cell != null && !HAZARDS.contains(cell.get("block")) && List.of().equals(cell.get("collision_boxes"));
    }
    /** Known, collision-free, non-hazard air: the head can breathe here. */
    public boolean breathable(int x, int y, int z) {
        var cell = cell(x, y, z);
        return collisionFree(cell) && NO_FLUID.contains(cell.getOrDefault("fluid", "minecraft:empty"));
    }
    /** True when the cell one block above {@code y} holds water (head is submerged for a standing body). */
    public boolean eyeUnderwater(int x, int y, int z) {
        return wet(x, y + 1, z);
    }
    /** Known, collision-free, non-hazard water or air. Unknown cells are never passable. */
    private boolean swimmable(int x, int y, int z) {
        var cell = cell(x, y, z);
        return breathable(x, y, z) || (collisionFree(cell) && waterFluid(cell.get("fluid")));
    }
    /** Feet in swimmable water with swimmable water or air above: valid 3D swimming stance. */
    @Override public boolean submergedStance(RouteMotor.Point p) {
        if (p.y() != Math.rint(p.y())) return false;
        int x = (int) p.x(), y = (int) p.y(), z = (int) p.z();
        return wet(x, y, z) && swimmable(x, y, z) && swimmable(x, y + 1, z);
    }
    @Override public boolean wading(RouteMotor.Point p) {
        if (p.y() != Math.rint(p.y())) return false;
        int x = (int) p.x(), y = (int) p.y(), z = (int) p.z();
        return wet(x, y, z) && breathable(x, y + 1, z) && standable(p);
    }
    /** Steps straight up from {@code y} to the first breathable cell over swimmable water, or -1 if blocked/unknown/past scan limit. */
    private int openColumnToAir(int x, int y, int z) {
        var key = new Key(x, y, z);
        Integer cached = columnAirCache.get(key);
        if (cached != null) return cached;
        int found = -1;
        for (int dy = 0; dy <= RoutePlanner.SURFACE_SCAN; dy++) {
            int cy = y + dy;
            if (breathable(x, cy, z)) { found = dy; break; }
            if (!swimmable(x, cy, z)) break;
        }
        columnAirCache.put(key, found);
        return found;
    }
    /** The cell above (x,y,z) is known water or air, so a body can rise into it. */
    boolean roomAbove(int x, int y, int z) { return swimmable(x, y + 1, z); }
    @Override public boolean openAbove(RouteMotor.Pose p, RouteMotor.Point target) {
        int head = (int) Math.floor(p.y() + 1.62);
        for (int y = head + 1; y <= (int) target.y(); y++) if (!fits(p.x(), p.z(), y)) return false;
        return true;
    }
    /** Every column the 0.6-wide body at (px,pz) overlaps is swimmable at cell height y. */
    private boolean fits(double px, double pz, int y) {
        double r = .3 - 1e-6;
        for (int cx = (int) Math.floor(px - r); cx <= Math.floor(px + r); cx++)
            for (int cz = (int) Math.floor(pz - r); cz <= Math.floor(pz + r); cz++)
                if (!swimmable(cx, y, cz)) return false;
        return true;
    }
    static final int SURFACE_RADIUS = 16, SURFACE_NODES = 1200;
    private static final int MAX_SURFACE_PATH_POINTS = 32;
    private static final int[][] SIX = {{0,1,0},{-1,0,0},{1,0,0},{0,0,-1},{0,0,1},{0,-1,0}};
    /** First cell on the shortest swimmable path from the head cell to a breathable cell,
     *  or null when none lies within SURFACE_RADIUS (Manhattan) and SURFACE_NODES (with vertical open-column shortcuts).
     *  Horizontal steps also need the cell below free, so the body fits. */
    @Override public int[] surfaceStep(double px, int hy, double pz) {
        int hx = (int) Math.floor(px), hz = (int) Math.floor(pz);
        // Rising needs the whole hitbox clear, not just the centre column (run 20261116T172715478561Z).
        for (int y = hy + 1; y <= hy + RoutePlanner.SURFACE_SCAN && fits(px, pz, y); y++)
            if (breathable(hx, y, hz)) return new int[]{hx, hy + 1, hz};  // open column: straight up
        var parent = new HashMap<Key, Key>();
        var start = new Key(hx, hy, hz);
        var queue = new java.util.ArrayDeque<Key>();
        parent.put(start, start); queue.add(start);
        while (!queue.isEmpty() && parent.size() <= SURFACE_NODES) {
            var at = queue.poll();
            for (var d : SIX) {
                var next = new Key(at.x() + d[0], at.y() + d[1], at.z() + d[2]);
                if (parent.containsKey(next) || Math.abs(next.x() - hx) + Math.abs(next.y() - hy) + Math.abs(next.z() - hz) > SURFACE_RADIUS
                        || !swimmable(next.x(), next.y(), next.z())
                        || (d[1] > 0 && at == start && !fits(px, pz, next.y()))
                        || (d[1] == 0 && !swimmable(next.x(), next.y() - 1, next.z()))) continue;
                parent.put(next, at);
                if (breathable(next.x(), next.y(), next.z()) || openColumnToAir(next.x(), next.y(), next.z()) > 0) {
                    while (!parent.get(next).equals(start)) next = parent.get(next);
                    return new int[]{next.x(), next.y(), next.z()};
                }
                queue.add(next);
            }
        }
        return null;
    }

    /**
     * Conservative swim time (ticks) from a feet cell {@code (x, y, z)} until the head cell
     * reaches breathable air, or {@link Double#POSITIVE_INFINITY} if no known escape exists.
     */
    public double airEscapeTicks(int x, int y, int z) {
        int hy = y + 1;
        if (breathable(x, hy, z)) return 0.0;
        var key = new Key(x, hy, z);
        Double cached = escapeCache.get(key);
        if (cached != null) return cached;
        double ticks = computeEscapeTicks(x, hy, z);
        escapeCache.put(key, ticks);
        return ticks;
    }

    private double computeEscapeTicks(int hx, int hy, int hz) {
        if (!swimmable(hx, hy, hz)) return Double.POSITIVE_INFINITY;
        int directUp = openColumnToAir(hx, hy, hz);
        if (directUp == 1) return Breath.ASCENT_TICKS_PER_BLOCK;
        double minExit = directUp > 0 ? directUp * Breath.ASCENT_TICKS_PER_BLOCK : Double.POSITIVE_INFINITY;
        var queue = new java.util.PriorityQueue<double[]>((a, b) -> Double.compare(a[0], b[0]));
        var best = new HashMap<Key, Double>();
        var settled = new java.util.HashSet<Key>();
        var start = new Key(hx, hy, hz);
        best.put(start, 0.0);
        queue.add(new double[]{0.0, hx, hy, hz});
        while (!queue.isEmpty() && settled.size() <= SURFACE_NODES) {
            var entry = queue.poll();
            double cost = entry[0];
            if (cost >= minExit) break;
            int ax = (int) entry[1], ay = (int) entry[2], az = (int) entry[3];
            var at = new Key(ax, ay, az);
            if (!settled.add(at)) continue;
            for (var d : SIX) {
                int nx = ax + d[0], ny = ay + d[1], nz = az + d[2];
                if (Math.abs(nx - hx) + Math.abs(ny - hy) + Math.abs(nz - hz) > SURFACE_RADIUS) continue;
                if (!swimmable(nx, ny, nz)) continue;
                if (d[1] == 0 && !swimmable(nx, ny - 1, nz)) continue;
                double step = d[1] > 0 ? Breath.ASCENT_TICKS_PER_BLOCK
                        : d[1] < 0 ? Breath.DESCENT_TICKS_PER_BLOCK : Breath.SWIM_TICKS_PER_BLOCK;
                double nextCost = cost + step;
                if (breathable(nx, ny, nz)) {
                    minExit = Math.min(minExit, nextCost);
                    continue;
                }
                if (nextCost + Breath.ASCENT_TICKS_PER_BLOCK >= minExit) continue;
                var next = new Key(nx, ny, nz);
                if (nextCost >= best.getOrDefault(next, Double.POSITIVE_INFINITY)) continue;
                int up = openColumnToAir(nx, ny, nz);
                if (up > 0) minExit = Math.min(minExit, nextCost + up * Breath.ASCENT_TICKS_PER_BLOCK);
                best.put(next, nextCost);
                queue.add(new double[]{nextCost, nx, ny, nz});
            }
        }
        return minExit;
    }

    /**
     * Shortest 3D feet-cell path (at most {@code 32} points for {@link RouteMotor}) from a submerged
     * body at {@code (px, feetY, pz)} to the nearest cell with breathable air above it; empty if none is known.
     */
    public List<RouteMotor.Point> surfacePath(double px, int feetY, double pz) {
        int fx = (int) Math.floor(px), fz = (int) Math.floor(pz);
        var start = new Key(fx, feetY, fz);
        if (breathable(fx, feetY + 1, fz)) return List.of();
        if (!swimmable(fx, feetY, fz) || !swimmable(fx, feetY + 1, fz)) return List.of();
        int directUp = openColumnToAir(fx, feetY + 1, fz);
        if (directUp > 0 && fits(px, pz, feetY + 2)) {
            return straightUpSurfacePath(fx, feetY, fz, directUp);
        }
        var parent = new HashMap<Key, Key>();
        var queue = new java.util.ArrayDeque<Key>();
        parent.put(start, start);
        queue.add(start);
        while (!queue.isEmpty() && parent.size() <= SURFACE_NODES) {
            var at = queue.poll();
            for (var d : SIX) {
                int nx = at.x() + d[0], ny = at.y() + d[1], nz = at.z() + d[2];
                var next = new Key(nx, ny, nz);
                if (parent.containsKey(next) || Math.abs(nx - fx) + Math.abs(ny - feetY) + Math.abs(nz - fz) > SURFACE_RADIUS) {
                    continue;
                }
                if (d[1] > 0 && at.equals(start) && !fits(px, pz, ny + 1)) continue;
                var pt = new RouteMotor.Point(nx, ny, nz);
                if (!(submergedStance(pt) || swimSurface(pt) || standable(pt))) continue;
                parent.put(next, at);
                if (breathable(nx, ny + 1, nz)) {
                    return backtrackSurfacePath(parent, start, next, 0);
                }
                int up = openColumnToAir(nx, ny + 1, nz);
                if (up > 0) return backtrackSurfacePath(parent, start, next, up);
                queue.add(next);
            }
        }
        return List.of();
    }

    private static List<RouteMotor.Point> straightUpSurfacePath(int x, int y, int z, int up) {
        int limit = Math.min(up, MAX_SURFACE_PATH_POINTS - 1);
        var out = new java.util.ArrayList<RouteMotor.Point>(limit + 1);
        for (int dy = 0; dy <= limit; dy++) out.add(new RouteMotor.Point(x, y + dy, z));
        return List.copyOf(out);
    }

    private static List<RouteMotor.Point> backtrackSurfacePath(Map<Key, Key> parent, Key start, Key hit, int extraUp) {
        var path = new java.util.ArrayList<RouteMotor.Point>();
        for (Key cur = hit; !cur.equals(start); cur = parent.get(cur)) {
            path.add(new RouteMotor.Point(cur.x(), cur.y(), cur.z()));
        }
        path.add(new RouteMotor.Point(start.x(), start.y(), start.z()));
        java.util.Collections.reverse(path);
        for (int dy = 1; dy <= extraUp && path.size() < MAX_SURFACE_PATH_POINTS; dy++) {
            path.add(new RouteMotor.Point(hit.x(), hit.y() + dy, hit.z()));
        }
        return path.size() > MAX_SURFACE_PATH_POINTS ? List.copyOf(path.subList(0, MAX_SURFACE_PATH_POINTS)) : List.copyOf(path);
    }

    /** Underwater swept collision check: every cell intersected by the 0.6x1.8 hitbox must be swimmable with non-intersecting boxes. */
    @Override public boolean diveSafe(RouteMotor.Pose pose, RouteMotor.Point target, double originY, double distance) {
        double yaw = Math.toRadians(pose.yaw());
        double low = Math.min(originY, target.y()), high = Math.max(originY, target.y());
        double bottom = Math.min(pose.y(), low);
        double top = (pose.y() <= high + 0.35 ? high : Math.max(pose.y(), high)) + 1.8;
        for (int sample = 0; sample <= 4; sample++) {
            double x = pose.x() - Math.sin(yaw) * distance * sample / 4;
            double z = pose.z() + Math.cos(yaw) * distance * sample / 4;
            if (!swimmableBody(x, z, bottom, top)) return false;
        }
        return true;
    }

    private boolean swimmableBody(double x, double z, double bottom, double top) {
        double radius = .3 - 1e-6;
        int feet = (int) Math.floor(bottom + 1e-6);
        for (int cx = (int) Math.floor(x - radius); cx <= Math.floor(x + radius); cx++)
            for (int cz = (int) Math.floor(z - radius); cz <= Math.floor(z + radius); cz++)
                for (int cy = feet; cy < Math.ceil(top - 1e-6); cy++) {
                    var cell = cell(cx, cy, cz);
                    if (cell == null || HAZARDS.contains(cell.get("block"))) return false;
                    Object fluid = cell.getOrDefault("fluid", "minecraft:empty");
                    if (!NO_FLUID.contains(fluid) && !waterFluid(fluid)) return false;
                    if (scaffolding(cell)) continue;
                    if (meets(cell, cx, cy, cz, x, z, bottom, top)) return false;
                }
        return true;
    }

    private boolean wet(int x, int y, int z) {
        var cell = cell(x, y, z);
        return cell != null && waterFluid(cell.get("fluid"));
    }
    /** Whether the cell at that point holds water. */
    boolean wetAt(double x, double y, double z) {
        return wet((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    @Override public double waterTop(RouteMotor.Pose p) {
        int x = (int) Math.floor(p.x()), y = (int) Math.floor(p.y()), z = (int) Math.floor(p.z());
        if (!wet(x, y, z)) return Double.NaN;
        int top = y;
        while (top - y < RoutePlanner.SURFACE_SCAN && wet(x, top + 1, z)) top++;
        return top + 1;
    }

    @Override public double waterBed(RouteMotor.Pose p) {
        int x = (int) Math.floor(p.x()), y = (int) Math.floor(p.y()), z = (int) Math.floor(p.z());
        if (!wet(x, y, z)) return Double.NaN;
        int bed = y;
        while (y - bed < RoutePlanner.SURFACE_SCAN && wet(x, bed - 1, z)) bed--;
        return bed;
    }

    /** Too deep to stand in with the head out: known water in the feet cell and in the cell above or below it. */
    @Override public boolean deepWater(RouteMotor.Pose p) {
        int x = (int) Math.floor(p.x()), y = (int) Math.floor(p.y()), z = (int) Math.floor(p.z());
        return wet(x, y, z) && (wet(x, y - 1, z) || wet(x, y + 1, z));
    }

    /** Surface stance: known still water below, clear body cell and headroom above it. */
    @Override public boolean swimSurface(RouteMotor.Point p) {
        return p.y() == Math.rint(p.y()) && waterAt((int) p.x(), (int) p.z(), p.y())
                && clear(p.x() + .5, p.z() + .5, p.y(), p.y() + 1.8);
    }

    /** Baritone MovementDescend.dynamicFallCost water branch: still water, then a known solid floor. */
    @Override public boolean waterLanding(RouteMotor.Point p) {
        if (!swimSurface(p)) return false;
        int x = (int) p.x(), z = (int) p.z();
        for (int y = (int) p.y() - 2; y >= (int) p.y() - 18; y--) {
            var cell = cell(x, y, z);
            if (stillWater(cell)) continue;
            return cell != null && admitted(cell) && !boxes(cell).isEmpty();
        }
        return false;
    }

    /** Blocks (besides water) that reset the fall distance while the body is inside them (vanilla checkFallDamage). */
    private static final Set<String> FALL_RESET = Set.of("minecraft:ladder", "minecraft:vine",
            "minecraft:twisting_vines", "minecraft:twisting_vines_plant", "minecraft:weeping_vines",
            "minecraft:weeping_vines_plant", "minecraft:cave_vines", "minecraft:cave_vines_plant", "minecraft:cobweb",
            "minecraft:sweet_berry_bush", "minecraft:bubble_column");

    /**
     * Hit points the body loses falling from source to target. The fall distance is source.y - target.y, except that a
     * cell in the target column that resets it (a ladder or vine, cobweb, berry bush, bubble column, water) caps the
     * fall at the distance from the target up to that cell's top: the reset may happen anywhere in the cell, so the top
     * is the conservative end. Water in the cell the body lands on ends the fall too. Scaffolding resets nothing: a
     * body falling from above lands on its top. The landing block is the one under the feet, cell floor(y - 0.2); an
     * unknown cell prices as a plain block.
     */
    @Override
    public double fallDamage(RouteMotor.Point source, RouteMotor.Point target, FallDamage.Body body) {
        double fall = source.y() - target.y();
        if (fall <= 0) return 0;
        int x = (int) Math.floor(target.x()), z = (int) Math.floor(target.z());
        for (int cy = (int) Math.floor(target.y()); cy <= (int) Math.ceil(source.y()) - 1; cy++) {
            var c = cell(x, cy, z);
            if (c != null && (waterFluid(c.get("fluid")) || FALL_RESET.contains(c.get("block"))))
                fall = Math.min(fall, cy + 1 - target.y());
        }
        var landing = cell(x, (int) Math.floor(target.y() - .2), z);
        if (landing != null && waterFluid(landing.get("fluid"))) return 0;
        return FallDamage.damage(fall, landing == null ? null : (String) landing.get("block"), body);
    }

    private static boolean scaffolding(Map<String, Object> cell) { return cell != null && "minecraft:scaffolding".equals(cell.get("block")); }
    @Override public boolean open(RouteMotor.Point p) {
        return cell((int) p.x(), (int) Math.floor(p.y()), (int) p.z()) != null && !blocked(p.x() + .5, p.z() + .5, p.y(), p.y() + 1.8);
    }
    @Override public boolean scaffolding(RouteMotor.Point p) { return scaffolding(cell((int) p.x(), (int) p.y(), (int) p.z())); }
    /**
     * Scaffolding the world gave its bottom plate: the {@code bottom=true} block state (vanilla sets it
     * when the block is neither grounded nor over scaffolding). A cell whose facts carry no state has
     * no plate: nothing is inferred from the cells around it.
     */
    static boolean plated(Map<String, Object> cell) {
        return scaffolding(cell) && cell.get("properties") instanceof Map<?, ?> state && "true".equals(state.get("bottom"));
    }
    @Override public boolean scaffoldPlate(RouteMotor.Point p) { return plated(cell((int) p.x(), (int) p.y(), (int) p.z())); }
    @Override public boolean scaffoldTop(RouteMotor.Point p) {
        return p.y() == Math.floor(p.y())
                && scaffolding(cell((int) Math.floor(p.x()), (int) p.y() - 1, (int) Math.floor(p.z())));
    }

    /** Body cell is a known ladder/vine and the cell above is known and not a hazard. */
    @Override public boolean climbable(RouteMotor.Point p) {
        var body = cell((int) p.x(), (int) p.y(), (int) p.z());
        var head = cell((int) p.x(), (int) p.y() + 1, (int) p.z());
        return p.y() == Math.rint(p.y()) && body != null && climbs(body) && admitted(body)
                && head != null && admitted(head) && (boxes(head).isEmpty() || climbs(head));
    }
    private static boolean climbs(Map<String, Object> cell) { return CLIMBABLE.contains(cell.get("block")) || HandOpened.isRung(cell); }

    /** Sweep for an edge that touches a water stance: each corner needs known water or support. */
    @Override public boolean swimSafe(RouteMotor.Pose pose, RouteMotor.Point target, double originY,
                                      double distance, boolean jumping) {
        double yaw = Math.toRadians(pose.yaw());
        double low = Math.min(originY, target.y()), high = Math.max(originY, target.y());
        for (int sample = 0; sample <= 4; sample++) {
            double x = pose.x() - Math.sin(yaw) * distance * sample / 4;
            double z = pose.z() + Math.cos(yaw) * distance * sample / 4;
            double bottom = Double.NEGATIVE_INFINITY;
            boolean floating = low == high;  // every corner over water at the stance level
            for (double ox : new double[]{-.299999, .299999}) for (double oz : new double[]{-.299999, .299999}) {
                int cx = (int) Math.floor(x + ox), cz = (int) Math.floor(z + oz);
                // Support first: a ledge overhanging the landing lake (water under it at the
                // landing height) carries the corner at the ledge, not at the water. Cohort 16
                // R5: every 19-block lake drop off a 2-block ledge was refused here.
                double level = support(x + ox, z + oz, low, high);
                if (Double.isFinite(level)) floating = false;  // stands on it
                else if (waterAt(cx, cz, low)) level = low;
                else if (waterAt(cx, cz, high)) level = high;
                else {
                    // Water-landing drop (Baritone MovementFall walks off and falls): a corner may
                    // overhang a neighbouring column that is known open air down to a safe floor.
                    if (!Double.isFinite(level)) {
                        if (high - low < 2 || !openFall(cx, cz, low, high)) return false;
                        floating = false;
                        level = low;
                    }
                }
                bottom = Math.max(bottom, level);
            }
            // A floating body rides lower under a ceiling and still breathes: a level swim needs
            // only the stance cell (companion/20261112T132940952617Z stood 92 s under leaves).
            if (!clear(x, z, bottom, floating ? bottom + 1 : Math.max(bottom + 1.8 + (jumping ? 1.2 : 0), high + 1.8))) return false;
        }
        return true;
    }

    /** Known air/still water from the stance up to the source, then known solid or still water, no hazard. */
    private boolean openFall(int x, int z, double low, double high) {
        for (int y = (int) Math.floor(low); y <= (int) Math.floor(high); y++) {
            var cell = cell(x, y, z);
            if (cell == null || HAZARDS.contains(cell.get("block")) || !boxes(cell).isEmpty()
                    || !(admitted(cell) || stillWater(cell))) return false;
        }
        for (int y = (int) Math.floor(low) - 1; y >= (int) Math.floor(low) - 1 - MAX_FALL_SCAN; y--) {
            var cell = cell(x, y, z);
            if (cell == null || HAZARDS.contains(cell.get("block"))) return false;
            if (stillWater(cell) || (admitted(cell) && !boxes(cell).isEmpty())) return true;
            if (!admitted(cell)) return false;
        }
        return false;
    }
    private static final int MAX_FALL_SCAN = 24;

    @Override public boolean standable(RouteMotor.Point p) {
        double support = support(p.x() + .5, p.z() + .5, p.y(), p.y());
        return Double.isFinite(support) && clear(p.x() + .5, p.z() + .5, p.y(), p.y() + 1.8);
    }

    /**
     * The floor under the middle of cell (x, y, z) topped in that cell, at its bottom or partway up (a bottom slab, a
     * path, a carpet: RoutePlanner's surfaces), with the body's 1.8 clear over it; NaN when there is none. The cell
     * is the one the feet of a body standing there are in.
     */
    @Override public double floorIn(int x, int y, int z) {
        double support = support(x + .5, z + .5, y, y + 1 - 1e-3);
        return Double.isFinite(support) && clear(x + .5, z + .5, support, support + 1.8) ? support : Double.NaN;
    }

    /**
     * The room over the head a jump takes: its peak, 1.25 up, or for a step lower than a whole block a fifth more than the
     * step, as between two layers of a piston door, where the way up is a honey block and the ceiling hangs under three high.
     */
    static double jumpRoom(double rise) {
        return rise > .6 ? Math.min(1.2, rise + .2) : 1.2;
    }

    @Override public boolean safe(RouteMotor.Pose pose, RouteMotor.Point target, double originY,
                                  double distance, boolean jumping, int maxDrop) {
        return sweep(pose, target, originY, distance, jumping, maxDrop, false);
    }

    /**
     * Level diagonal sweep (Baritone MovementDiagonal): the standable source and target
     * columns carry the body, so two supported corners suffice at every sample and the
     * side columns may be holes of any depth. Unsupported corners must not hang over a hazard.
     */
    @Override public boolean safeDiagonal(RouteMotor.Pose pose, RouteMotor.Point target, double originY,
                                          double distance, boolean jumping, int maxDrop) {
        return sweep(pose, target, originY, distance, jumping, maxDrop, true);
    }

    /** The highest top in the body's footprint from {@code low} up to {@code high}; {@code low} with none. */
    double highest(double x, double z, double low, double high) {
        double radius = .3 - 1e-6, top = low;
        for (int cx = (int) Math.floor(x - radius); cx <= Math.floor(x + radius); cx++)
            for (int cz = (int) Math.floor(z - radius); cz <= Math.floor(z + radius); cz++)
                for (int cy = (int) Math.floor(low) - 1; cy < high; cy++) { // a wall or a fence stands half a block out of the cell below
                    var cell = cell(cx, cy, cz);
                    if (!admitted(cell) || scaffolding(cell)) continue;
                    for (var entry : boxes(cell)) {
                        var box = (List<?>) entry;
                        double height = cy + coordinate(box, 4);
                        if (height > top && height <= high + 1e-6 && cx + coordinate(box, 0) < x + radius && cx + coordinate(box, 3) > x - radius
                                && cz + coordinate(box, 2) < z + radius && cz + coordinate(box, 5) > z - radius) top = height;
                    }
                }
        return top;
    }

    /** True when both side columns of a level diagonal have known support within maxDrop (walk-only otherwise). */
    @Override public boolean cornerSprintOk(RouteMotor.Point source, RouteMotor.Point target, int maxDrop) {
        return supportedWithin((int) target.x(), (int) source.y(), (int) source.z(), maxDrop)
                && supportedWithin((int) source.x(), (int) source.y(), (int) target.z(), maxDrop);
    }

    private boolean supportedWithin(int x, int y, int z, int maxDrop) {
        for (int k = 0; k <= maxDrop; k++) {
            var cell = cell(x, y - 1 - k, z);
            if (cell != null && admitted(cell) && !boxes(cell).isEmpty()) return true;
        }
        return false;
    }

    private boolean hazardBelow(double worldX, double worldZ, double originY, int maxDrop) {
        int x = (int) Math.floor(worldX), z = (int) Math.floor(worldZ);
        for (int y = (int) Math.floor(originY) - 1; y >= (int) Math.floor(originY) - 1 - maxDrop; y--) {
            var cell = cell(x, y, z);
            if (cell == null) continue;
            if (HAZARDS.contains(cell.get("block")) || String.valueOf(cell.getOrDefault("fluid", "")).contains("lava")) return true;
            if (!boxes(cell).isEmpty()) return false;
        }
        return false;
    }

    /**
     * The hazards a body standing here is already in that do not stop it (fire, a berry bush). It must be let out of
     * them: judged like any other body no way was safe, and it burned to death on the exit portal's fire.
     */
    private Set<Key> touched(double x, double z, double bottom, double top) {
        Set<Key> in = new java.util.HashSet<>();
        any(x, z, bottom, top, (cell, cx, cy, cz) -> {
            if (cell != null && harmful(cell) && boxes(cell).isEmpty()) in.add(new Key(cx, cy, cz));
            return false;
        });
        return in;
    }

    /** A place to stand that is thinner than the body: in the middle of it no corner of the body is over the top (a pane, a rod). */
    private boolean thin(RouteMotor.Point p) {
        if (!standable(p)) return false;
        for (double ox : new double[]{-.299999, .299999}) for (double oz : new double[]{-.299999, .299999}) {
            if (Double.isFinite(support(p.x() + .5 + ox, p.z() + .5 + oz, p.y() - .6, p.y()))) return false;
        }
        return true;
    }

    /** So far from the middle of a cell a body comes to rest at most when it lands there, hops there or turns there. */
    private static final double SLIDE = .4;

    /**
     * Feet at {@code y} in column (x, z) are on something so narrow that a body a little off its middle is off it, and on
     * that side it falls deeper than it may without harm (a glass pane, a chain). A body comes there with the speed of its
     * walk and slides on: the bots on the tower ran down the panes between two flights of stairs and fell to their death
     * twenty-two times in two hours (live run, December 31). What is climbed is held on to.
     */
    public boolean slippery(int x, double y, int z) {
        int under = (int) Math.ceil(y - 1e-6) - 1;
        var cell = cell(x, under, z);
        if (cell == null || scaffolding(cell) || boxes(cell).isEmpty() || climbable(new RouteMotor.Point(x, under, z))) return false;
        for (var entry : boxes(cell)) {
            var box = (List<?>) entry;
            if (Math.abs(under + coordinate(box, 4) - y) < 1e-4 && coordinate(box, 0) < 1 - SLIDE && coordinate(box, 3) > SLIDE
                    && coordinate(box, 2) < 1 - SLIDE && coordinate(box, 5) > SLIDE
                    && coordinate(box, 3) - coordinate(box, 0) > .2 && coordinate(box, 5) - coordinate(box, 2) > .2) return false;
        }
        double low = y - FallDamage.SAFE_FALL - 1e-3;
        for (double[] off : new double[][] {{SLIDE, 0}, {-SLIDE, 0}, {0, SLIDE}, {0, -SLIDE}})
            if (highest(x + .5 + off[0], z + .5 + off[1], low, y) <= low && !wetBelow(x + .5 + off[0], z + .5 + off[1], y, low)) return true;
        return false;
    }

    private boolean wetBelow(double x, double z, double from, double low) {
        for (int y = (int) Math.floor(from); y >= Math.floor(low); y--)
            if (stillWater(cell((int) Math.floor(x), y, (int) Math.floor(z)))) return true;
        return false;
    }

    /** Some part of the body here stands on a top at the height of its feet or of where it goes: it does not fall. */
    private boolean rests(double x, double z, double feet, double to) {
        double low = Math.min(feet, to) - .1;
        return highest(x, z, low, Math.max(feet, to)) > low;
    }

    private boolean sweep(RouteMotor.Pose pose, RouteMotor.Point target, double originY,
                          double distance, boolean jumping, int maxDrop, boolean cut) {
        double yaw = Math.toRadians(pose.yaw());
        // Every hitbox corner must be over support, except that a body already
        // overhanging an edge may move as long as the overhang never grows.
        // Requiring all four there froze R5 of run 20261029T134955375284Z at a
        // cliff edge: no move, not even away from the void, could pass.
        // Diagonal cuts (cut) ask for two supported corners instead of four.
        int required = 4;
        boolean onto = thin(target);
        Set<Key> leaving = touched(pose.x(), pose.z(), pose.y(), pose.y() + 1.8);
        Set<Key> grazed = grazed(pose.x(), pose.z(), pose.y(), pose.y() + 1.8);
        for (int sample = 0; sample <= 4; sample++) {
            double x = pose.x() - Math.sin(yaw) * distance * sample / 4;
            double z = pose.z() + Math.cos(yaw) * distance * sample / 4;
            double topSupport = Double.NEGATIVE_INFINITY;
            int supported = 0;
            for (double ox : new double[]{-.299999, .299999}) for (double oz : new double[]{-.299999, .299999}) {
                // A jump lifts the feet over a scaffolding top; a walk stays under one above the feet.
                double h = support(x + ox, z + oz,
                        originY - maxDrop, Math.max(target.y(), originY + .6),
                        jumping ? Double.POSITIVE_INFINITY : pose.y());
                if (!Double.isFinite(h)) {
                    if (cut && hazardBelow(x + ox, z + oz, originY, maxDrop)) return false;
                    continue;
                }
                supported++;
                topSupport = Math.max(topSupport, h);
            }
            if (supported == 0) {
                // On a post thinner than the body (a window pane, a rod) all four corners hang over nothing and it still
                // stands: no way off it was safe, and a bot stood on a pane for good (live run 20261230T144216356966Z).
                double low = originY - maxDrop, middle = highest(x, z, low, Math.max(target.y(), originY + .6));
                if (middle > low) {
                    supported = 1;
                    topSupport = middle;
                }
            }
            if (sample == 0) required = cut ? Math.min(2, Math.max(1, supported)) : Math.max(1, supported);
            if (supported == 0 || supported < required && !(onto && rests(x, z, pose.y(), target.y()))) return false;
            // what stands between the corners lifts the feet too, for it may be thinner than the body: a jump takes them over a railing
            // of bars or the rim of a hopper, a block up, and a step out of its bowl over that rim
            topSupport = Math.max(topSupport, highest(x, z, topSupport, jumping ? Math.max(target.y(), originY + 1) : originY + .6));
            double bottom = Math.max(pose.y(), topSupport);
            // Jump room is measured from the take-off (RoutePlanner.stepClear).
            if (!clear(x, z, bottom, jumping ? Math.max(bottom + 1.8, originY + 1.8 + jumpRoom(target.y() - originY)) : bottom + 1.8, leaving, grazed)) return false;
        }
        return true;
    }
}
