package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Scaffolding towers to stand on beside a cell, and the distance rule the bridges lean on. */
public final class Towers {
    /**
     * A tower from the ground to one below the cell. 8 left the gable-end lanterns and the gable's top
     * stair of the large house (10-13 up) without a stance (run 20261118T070135016043Z); a scaffolding
     * column may be any height, a stack is 64.
     */
    public static final int MAX_TOWER = 16;
    private static final int RADIUS = 3;
    /** Beyond {@link #RADIUS}: a body on a tower this far out still reaches a cell about level with its feet. */
    private static final int FAR_RADIUS = 4;

    private Towers() {}

    /**
     * Scaffolding column, bottom up, to stand on beside {@code pos}: in a horizontal neighbour's
     * column, from the ground to a height whose top leaves headroom free. When {@code canReach} is
     * given, tries heights bottom-up across columns within reach (radius 3) and picks the shortest
     * sound tower whose top can actually reach/click pos (so hanging chains stand below the down face
     * and towers never go up on the wrong side of a wall). Without it, stands at pos's height in an
     * immediate neighbour. Template cells ({@code reserved}) are never used. With {@code roof} and
     * {@code allowRoofLift}, falls back to a nearby open column up to pos's height so the body can step
     * onto roof level. Empty if none fits.
     */
    public static List<Cell> towerCells(Cell pos, WorldView world, BlockFacts facts, Set<Cell> reserved,
                                        boolean roof, boolean scaffolding, TowerReach canReach,
                                        boolean allowRoofLift) {
        Column column = new Column(world, facts, reserved, scaffolding, pos);
        if (canReach != null) {
            List<Cell> best = reaching(pos, column, canReach);
            if (best != null) return best;
        } else {
            for (String d : Dirs.CW) {
                int[] v = Dirs.VEC.get(d);
                Built built = column.build(pos.x() + v[0], pos.z() + v[2], pos.y(), false);
                if (built != null) return built.cells;
            }
        }
        if (!(roof && allowRoofLift)) return List.of();
        // Every immediate horizontal neighbour is reserved/blocked (e.g. an interior ceiling cell):
        // raise a tower up to y in a nearby open column to reach roof level.
        for (int[] d : offsets(Comparator.<int[]>comparingInt(o -> Math.abs(o[0]) + Math.abs(o[1]))
            .thenComparingInt(o -> o[0] * o[0] + o[1] * o[1]).thenComparingInt(o -> o[0]).thenComparingInt(o -> o[1]))) {
            Built built = column.build(pos.x() + d[0], pos.z() + d[1], pos.y() + 1, true);
            if (built != null) return built.cells;
        }
        return List.of();
    }

    /**
     * As {@link #towerCells} with {@code canReach}, among the columns just beyond its radius (within 4): where every
     * nearer column stands under an overhang. The chimney on the large house's roof is reached from a column at the
     * eave's edge, four out from it (run 20261207T102309873028Z): a player puts the tower where the sky is open.
     * Empty when none reaches.
     */
    public static List<Cell> farTowerCells(Cell pos, WorldView world, BlockFacts facts, Set<Cell> reserved, boolean scaffolding,
                                           TowerReach canReach) {
        List<Cell> best = reaching(pos, new Column(world, facts, reserved, scaffolding, pos), canReach, RADIUS, FAR_RADIUS);
        return best == null ? List.of() : best;
    }

    /**
     * As {@link #towerCells} with {@code canReach}, for stances 2–3 blocks above {@code pos}
     * (e.g., reaching down past a gable or ledge when every lower stance is blocked).
     */
    public static List<Cell> highTowerCells(Cell pos, WorldView world, BlockFacts facts, Set<Cell> reserved,
                                            boolean scaffolding, TowerReach canReach) {
        List<Cell> best = reaching(pos, new Column(world, facts, reserved, scaffolding, pos), canReach,
            0, FAR_RADIUS, pos.y() + 2, pos.y() + 3);
        return best == null ? List.of() : best;
    }

    /** The shortest sound tower among columns within reach, or null when none reaches. */
    private static List<Cell> reaching(Cell pos, Column column, TowerReach canReach) {
        return reaching(pos, column, canReach, 0, RADIUS, pos.y() - 4, pos.y() + 1);
    }

    /** As above, among the columns more than {@code inner} and at most {@code outer} out. */
    private static List<Cell> reaching(Cell pos, Column column, TowerReach canReach, int inner, int outer) {
        return reaching(pos, column, canReach, inner, outer, pos.y() - 4, pos.y() + 1);
    }

    private static List<Cell> reaching(Cell pos, Column column, TowerReach canReach, int inner, int outer,
                                       int minFeetY, int maxFeetY) {
        List<Cell> best = null;
        int[] bestRank = null;
        Comparator<int[]> byDistance = Comparator.<int[]>comparingInt(o -> o[0] * o[0] + o[1] * o[1])
            .thenComparingInt(o -> Math.abs(o[0]) + Math.abs(o[1])).thenComparingInt(o -> o[0]).thenComparingInt(o -> o[1]);
        for (int[] d : offsets(byDistance, inner, outer)) {
            int nx = pos.x() + d[0], nz = pos.z() + d[1], d2 = d[0] * d[0] + d[1] * d[1];
            for (int feetY = minFeetY; feetY <= maxFeetY; feetY++) {
                Built built = column.build(nx, nz, feetY, feetY > pos.y());
                if (built == null) continue;
                int score = canReach.score(built.foot, built.cells);
                if (score <= 0) continue;
                // Prefer sound stances (higher score) first, then shortest tower, then closer column.
                int[] rank = {-score, built.cells.size(), d2, d[0], d[1]};
                if (bestRank == null || compare(rank, bestRank) < 0) {
                    bestRank = rank;
                    best = built.cells;
                }
                if (score >= 2) break; // any taller column at (nx, nz) only costs more blocks
            }
        }
        return best;
    }

    private static int compare(int[] a, int[] b) {
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return Integer.compare(a[i], b[i]);
        return 0;
    }

    /** Column offsets within radius 3, not (0, 0), in the given order. */
    private static List<int[]> offsets(Comparator<int[]> order) {
        return offsets(order, 0, RADIUS);
    }

    /** Column offsets more than {@code inner} and at most {@code outer} out, not (0, 0), in the given order. */
    private static List<int[]> offsets(Comparator<int[]> order, int inner, int outer) {
        List<int[]> out = new ArrayList<>();
        for (int dx = -outer; dx <= outer; dx++) {
            for (int dz = -outer; dz <= outer; dz++) {
                int d2 = dx * dx + dz * dz;
                if (d2 > 0 && d2 > inner * inner && d2 <= outer * outer) out.add(new int[] {dx, dz});
            }
        }
        out.sort(order);
        return out;
    }

    /**
     * The {@code distance} the standing scaffolding block {@code root} holds (the game's rule,
     * {@link ScaffoldGame}), from the scaffolding connected to it.
     */
    public static int scaffoldDistance(Cell root, WorldView world, BlockFacts facts) {
        // Down a column it stays as it is, a step to the side adds one: the way with the fewest steps to a block that stands on something solid.
        // All the scaffolding that hangs together was gone through for it, thousands of blocks on a tower, for each step out that was
        // looked at: a third of the live server's time (December 31)
        Set<Cell> seen = new HashSet<>();
        List<Cell> level = new ArrayList<>(List.of(root));
        for (int far = 0; far < ScaffoldGame.UNSTABLE && !level.isEmpty(); far++) {
            List<Cell> next = new ArrayList<>();
            for (Cell top : level) {
                for (Cell p = top; seen.add(p); p = p.offset(0, -1, 0)) {
                    for (int[] v : Dirs.FLAT) {
                        Cell n = Dirs.add(p, v);
                        if (!seen.contains(n) && States.isScaffolding(world.state(n))) next.add(n);
                    }
                    String under = world.state(p.offset(0, -1, 0));
                    if (States.isScaffolding(under)) continue;
                    if (States.sturdyUp(under, facts)) return far;
                    break;
                }
            }
            level = next;
        }
        return ScaffoldGame.UNSTABLE;
    }

    /**
     * Scaffolding to put down, the tower's side first, so that {@code floor} holds a block to stand
     * on: a horizontal run at floor's level off the top of a standing scaffolding tower (or the end of
     * an earlier bridge). Scaffolding hangs up to six blocks sideways from a supported block, so a
     * tower serves every stance within 13 blocks end to end; one block off its top replaces a second
     * tower beside it (house-large run 20261120T141244368734Z). Every cell is empty, outside the
     * template ({@code reserved}), with room above to walk out on it; the top it leaves from has the
     * same room, or with {@code midway} it is some way up a tower that goes on: a body climbs through scaffolding, and steps off it at any height. The shortest that stays up, listed from the tower's side out to floor; empty if none does.
     */
    public static List<Cell> bridgeCells(Cell floor, WorldView world, BlockFacts facts, Set<Cell> reserved,
                                         int maxLen) {
        return bridgeCells(floor, world, facts, reserved, maxLen, false);
    }

    private static List<Cell> bridgeCells(Cell floor, WorldView world, BlockFacts facts, Set<Cell> reserved, int maxLen, boolean midway) {
        int y = floor.y();
        if (!openCell(floor, world, facts, reserved, y)) return List.of();
        Map<Cell, Cell> parent = new HashMap<>();
        parent.put(floor, null);
        List<Cell> frontier = List.of(floor);
        for (int length = 1; length <= maxLen; length++) {
            List<Cell> later = new ArrayList<>();
            for (Cell cell : frontier) {
                for (int[] v : Dirs.FLAT) {
                    Cell n = Dirs.add(cell, v);
                    if (States.isScaffolding(world.state(n)) && (walkRoom(n, world, facts, y) || midway && stepsOff(n, world, facts, y))
                        // A run `length` long out of the root stays under the fall distance.
                        && scaffoldDistance(n, world, facts) + length < ScaffoldGame.UNSTABLE) {
                        List<Cell> path = new ArrayList<>();
                        for (Cell at = cell; at != null; at = parent.get(at)) path.add(at);
                        return path;
                    }
                    if (length < maxLen && !parent.containsKey(n) && openCell(n, world, facts, reserved, y)) {
                        parent.put(n, cell);
                        later.add(n);
                    }
                }
            }
            frontier = later;
        }
        return List.of();
    }

    /** {@link #bridgeCells} with the longest run the game allows. */
    public static List<Cell> bridgeCells(Cell floor, WorldView world, BlockFacts facts, Set<Cell> reserved) {
        return bridgeCells(floor, world, facts, reserved, ScaffoldGame.UNSTABLE - 1);
    }

    /** As the other, also from the middle of a tower that goes on past it. */
    public static List<Cell> midwayBridge(Cell floor, WorldView world, BlockFacts facts, Set<Cell> reserved) {
        return bridgeCells(floor, world, facts, reserved, ScaffoldGame.UNSTABLE - 1, true);
    }

    /**
     * Scaffolding on a floor and out over its edge, so that {@code floor} holds a block to stand on: the first stands on a solid block, the
     * others hang beside it, six at most. From a rim over nothing there is no other place to put a tower. Listed from the floor's side out;
     * empty when nothing solid is that near, or it stands on it itself.
     */
    public static List<Cell> outrigger(Cell floor, WorldView world, BlockFacts facts, Set<Cell> reserved) {
        int y = floor.y();
        if (!openCell(floor, world, facts, reserved, y) || carried(floor, world, facts)) return List.of();
        Map<Cell, Cell> parent = new HashMap<>();
        parent.put(floor, null);
        List<Cell> frontier = List.of(floor);
        for (int length = 1; length < ScaffoldGame.UNSTABLE; length++) {
            List<Cell> later = new ArrayList<>();
            for (Cell cell : frontier) {
                for (int[] v : Dirs.FLAT) {
                    Cell n = Dirs.add(cell, v);
                    if (parent.containsKey(n) || !openCell(n, world, facts, reserved, y)) continue;
                    parent.put(n, cell);
                    if (carried(n, world, facts)) {
                        List<Cell> path = new ArrayList<>();
                        for (Cell at = n; at != null; at = parent.get(at)) path.add(at);
                        return path;
                    }
                    later.add(n);
                }
            }
            frontier = later;
        }
        return List.of();
    }

    /** Scaffolding put here stands on a solid block. */
    private static boolean carried(Cell p, WorldView world, BlockFacts facts) {
        String under = world.state(p.offset(0, -1, 0));
        return under != null && !States.isScaffolding(under) && States.isSolid(under, facts) && States.sturdyUp(under, facts);
    }

    private static boolean clear(Cell p, WorldView world, BlockFacts facts) {
        String s = world.state(p);
        return s != null && !States.isSolid(s, facts) && !States.FLUIDS.contains(States.parse(s).name());
    }

    private static boolean walkRoom(Cell p, WorldView world, BlockFacts facts, int y) {
        return clear(new Cell(p.x(), y + 1, p.z()), world, facts) && clear(new Cell(p.x(), y + 2, p.z()), world, facts);
    }

    private static boolean stepsOff(Cell p, WorldView world, BlockFacts facts, int y) {
        for (int up = 1; up <= 2; up++) {
            Cell c = new Cell(p.x(), y + up, p.z());
            if (!clear(c, world, facts) && !States.isScaffolding(world.state(c))) return false;
        }
        return true;
    }

    private static boolean openCell(Cell p, WorldView world, BlockFacts facts, Set<Cell> reserved, int y) {
        String s = world.state(p);
        if (reserved.contains(p) || s == null) return false;
        String id = States.parse(s).name();
        return States.REPLACEABLE.contains(id) && !States.FLUIDS.contains(id) && walkRoom(p, world, facts, y);
    }

    /** The scaffolding column that gives a body its feet in {@code foot}, from the ground up; empty when it cannot stand there. */
    public static List<Cell> column(Cell foot, WorldView world, BlockFacts facts, Set<Cell> reserved) {
        Built built = new Column(world, facts, reserved, true, foot).build(foot.x(), foot.z(), foot.y(), true);
        return built == null ? List.of() : built.cells;
    }

    private record Built(Cell foot, List<Cell> cells) {}

    /** One candidate column, judged against the world. */
    private static final class Column {
        private final WorldView world;
        private final BlockFacts facts;
        private final Set<Cell> reserved;
        private final boolean scaffolding;
        private final Cell pos;

        Column(WorldView world, BlockFacts facts, Set<Cell> reserved, boolean scaffolding, Cell pos) {
            this.world = world;
            this.facts = facts;
            this.reserved = reserved;
            this.scaffolding = scaffolding;
            this.pos = pos;
        }

        Built build(int nx, int nz, int feetY, boolean checkHeadReserved) {
            Cell low = Columns.columnScaffold(nx, nz, feetY - 1, world, facts, reserved, scaffolding);
            Cell foot = new Cell(nx, feetY, nz), head = new Cell(nx, feetY + 1, nz);
            if (low == null || feetY <= low.y() || reserved.contains(foot)
                || (checkHeadReserved && reserved.contains(head)) || feetY - low.y() > MAX_TOWER) {
                return null;
            }
            List<Cell> cells = new ArrayList<>();
            for (int h = low.y(); h < feetY; h++) cells.add(new Cell(nx, h, nz));
            if (cells.contains(pos)) return null;
            // The body stands on the top with its feet in foot and its head in head: a tower under a
            // ceiling it cannot get its head into is never climbed (run 20261120T141244368734Z, a
            // hopper under the first floor). A dirt column is pillared by jumping (pillar_to): the last
            // jump starts a cell lower and the planner's pillar edge wants feet+2 and feet+3 empty
            // (RoutePlanner.pillar), one more cell over the head. Scaffolding is climbed, not jumped.
            List<String> above = new ArrayList<>();
            above.add(world.state(foot));
            above.add(world.state(head));
            if (!scaffolding) above.add(world.state(new Cell(nx, feetY + 2, nz)));
            List<String> states = new ArrayList<>();
            for (Cell c : cells) states.add(world.state(c));
            states.addAll(above);
            for (String s : states) {
                if (s == null || States.FLUIDS.contains(States.parse(s).name())) return null;
            }
            String base = world.state(new Cell(nx, low.y() - 1, nz));
            boolean baseOk = scaffolding ? States.sturdyUp(base, facts) : States.isSolid(base, facts);
            if (!baseOk) return null;
            for (String s : above) if (States.isSolid(s, facts)) return null;
            return new Built(foot, cells);
        }
    }
}
