package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Pure decision for a body that is inside a solid block (after a teleport or pearl landing, a piston, or a
 * block placed on it): clear the way out the way a player would. A player stuck in a wall steps out toward the
 * nearest open space when one touches the body, and otherwise mines the cheapest way to the nearest open space,
 * clearing the cell their head is in first so they can breathe.
 *
 * <p>The body is a two-high column (feet cell and the cell above). The search runs over feet positions; a move
 * costs the sum of its two cells (open 1, solid 10, unbreakable or hazardous: not passable). The radius bounds
 * the search, it is not a retry cap.
 */
final class EntombedLogic {
    /** What a cell is, as the runtime reads it from the world. */
    enum Kind {
        /** Nothing in the way: air, water, a plant. */
        OPEN,
        /** Blocks the body and can be broken. */
        SOLID,
        /** Cannot be passed or broken (bedrock, lava, unknown). */
        BLOCKED
    }

    enum Type { NONE, WALK, DIG }

    /** The break request for a DIG target, in the shape the break op reads ({@code pos} is an array). */
    static com.google.gson.JsonObject digRequest(int x, int y, int z) {
        var request = new com.google.gson.JsonObject();
        var pos = new com.google.gson.JsonArray();
        pos.add(x);
        pos.add(y);
        pos.add(z);
        request.add("pos", pos);
        request.addProperty("drops_optional", true);
        return request;
    }

    /** {@code x,y,z} is the target cell: where to step (WALK) or which cell to break (DIG). */
    record Decision(Type type, int x, int y, int z) {
        static final Decision NONE = new Decision(Type.NONE, 0, 0, 0);
    }

    interface Probe {
        Kind kind(int x, int y, int z);
    }

    /** Search bound in blocks around the body (Chebyshev), generous enough for a pearl's landing error. */
    static final int RADIUS = 12;
    private static final int SOLID_COST = 10;
    private static final int OPEN_COST = 1;
    private static final int[][] STEPS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    private EntombedLogic() { }

    private record Node(int x, int y, int z, int cost) { }

    static Decision decide(Probe world, int fx, int fy, int fz) {
        Kind feet = world.kind(fx, fy, fz);
        Kind head = world.kind(fx, fy + 1, fz);
        if (feet != Kind.SOLID && head != Kind.SOLID) {
            return Decision.NONE;
        }
        // An eye in stone is what chokes the body, and the game's own push-out fights any step it takes
        // meanwhile: clear the head cell first, whatever lies beside it.
        if (head == Kind.SOLID) {
            return new Decision(Type.DIG, fx, fy + 1, fz);
        }
        Decision path = routeOut(world, fx, fy, fz);
        if (path != null) {
            // The eye sits in the head cell, and the body's own solid feet cell lies between it and any
            // neighbouring cell, so a neighbour dig has no line of sight. Clear the feet cell first.
            boolean neighbourDig = path.type() == Type.DIG
                    && !(path.x() == fx && path.y() == fy && path.z() == fz);
            if (neighbourDig && feet == Kind.SOLID) {
                return new Decision(Type.DIG, fx, fy, fz);
            }
            return path;
        }
        // No way out within reach (the head is already clear): clear the feet.
        if (feet == Kind.SOLID && head == Kind.OPEN) {
            return new Decision(Type.DIG, fx, fy, fz);
        }
        return Decision.NONE;
    }

    private static int cost(Kind kind) {
        return switch (kind) {
            case OPEN -> OPEN_COST;
            case SOLID -> SOLID_COST;
            case BLOCKED -> -1;
        };
    }

    private static int columnCost(Probe world, int x, int y, int z) {
        int low = cost(world.kind(x, y, z));
        int high = cost(world.kind(x, y + 1, z));
        return low < 0 || high < 0 ? -1 : low + high;
    }

    /** First move of the cheapest way out, or null when no open space is reachable within {@link #RADIUS}. */
    private static Decision routeOut(Probe world, int fx, int fy, int fz) {
        Map<Long, Integer> best = new HashMap<>();
        Map<Long, Long> from = new HashMap<>();
        PriorityQueue<Node> queue = new PriorityQueue<>((a, b) -> Integer.compare(a.cost, b.cost));
        best.put(key(fx, fy, fz, fx, fy, fz), 0);
        queue.add(new Node(fx, fy, fz, 0));
        while (!queue.isEmpty()) {
            Node node = queue.poll();
            long nodeKey = key(node.x, node.y, node.z, fx, fy, fz);
            if (node.cost > best.getOrDefault(nodeKey, Integer.MAX_VALUE)) {
                continue;
            }
            boolean start = node.x == fx && node.y == fy && node.z == fz;
            if (!start && world.kind(node.x, node.y, node.z) == Kind.OPEN
                    && world.kind(node.x, node.y + 1, node.z) == Kind.OPEN) {
                return firstMove(world, from, nodeKey, fx, fy, fz);
            }
            for (int[] step : STEPS) {
                int nx = node.x + step[0];
                int ny = node.y + step[1];
                int nz = node.z + step[2];
                if (Math.abs(nx - fx) > RADIUS || Math.abs(ny - fy) > RADIUS || Math.abs(nz - fz) > RADIUS) {
                    continue;
                }
                int move = columnCost(world, nx, ny, nz);
                if (move < 0) {
                    continue;
                }
                int total = node.cost + move;
                long nextKey = key(nx, ny, nz, fx, fy, fz);
                if (total < best.getOrDefault(nextKey, Integer.MAX_VALUE)) {
                    best.put(nextKey, total);
                    from.put(nextKey, nodeKey);
                    queue.add(new Node(nx, ny, nz, total));
                }
            }
        }
        return null;
    }

    private static Decision firstMove(Probe world, Map<Long, Long> from, long goal, int fx, int fy, int fz) {
        long startKey = key(fx, fy, fz, fx, fy, fz);
        long at = goal;
        while (true) {
            Long previous = from.get(at);
            if (previous == null || previous == startKey) {
                break;
            }
            at = previous;
        }
        int[] cell = unkey(at, fx, fy, fz);
        int x = cell[0];
        int y = cell[1];
        int z = cell[2];
        Kind low = world.kind(x, y, z);
        Kind high = world.kind(x, y + 1, z);
        if (low == Kind.OPEN && high == Kind.OPEN) {
            return new Decision(Type.WALK, x, y, z);
        }
        // Digging: the head cell first so the body can breathe, else the lowest solid cell of the next column.
        if (world.kind(fx, fy + 1, fz) == Kind.SOLID) {
            return new Decision(Type.DIG, fx, fy + 1, fz);
        }
        if (low == Kind.SOLID) {
            return new Decision(Type.DIG, x, y, z);
        }
        return new Decision(Type.DIG, x, y + 1, z);
    }

    private static final int SPAN = 2 * RADIUS + 1;

    private static long key(int x, int y, int z, int fx, int fy, int fz) {
        long dx = x - fx + RADIUS;
        long dy = y - fy + RADIUS;
        long dz = z - fz + RADIUS;
        return (dx * SPAN + dy) * SPAN + dz;
    }

    private static int[] unkey(long key, int fx, int fy, int fz) {
        long dz = key % SPAN;
        long rest = key / SPAN;
        long dy = rest % SPAN;
        long dx = rest / SPAN;
        return new int[] {(int) (dx - RADIUS) + fx, (int) (dy - RADIUS) + fy, (int) (dz - RADIUS) + fz};
    }
}
