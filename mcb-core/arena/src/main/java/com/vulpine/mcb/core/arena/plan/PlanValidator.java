package com.vulpine.mcb.core.arena.plan;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Every rule the runtime and the bots rely on. {@link #validate} returns the problems in a fixed order; an empty list
 * means the plan is usable. Each problem starts with a short tag ({@code fill-bounds:}, {@code floor-trap:} ...).
 */
public final class PlanValidator {
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]*");
    private static final List<String> FATAL = List.of("schema", "name", "size", "clear-first", "block-format", "fill-order",
            "fill-bounds", "fill-volume", "palette");

    private PlanValidator() {}

    private record Marker(String label, Cell cell) {}

    private static String fmt(Cell c) {
        return "[" + c.x() + ", " + c.y() + ", " + c.z() + "]";
    }

    private static String sample(Collection<Cell> cells) {
        List<Cell> sorted = new TreeSet<>(cells).stream().toList();
        String text = sorted.stream().limit(4).map(PlanValidator::fmt).collect(Collectors.joining(", "));
        return text + (sorted.size() > 4 ? " ..." : "");
    }

    public static List<String> validate(Plan plan) {
        List<String> problems = structure(plan);
        if (problems.stream().anyMatch(PlanValidator::fatal)) return problems;

        List<Marker> markers = new ArrayList<>();
        boolean incomplete = markerProblems(plan, problems, markers);
        capacityProblems(plan, problems);
        Grid grid = Grid.of(plan);
        problems.addAll(sealed(grid));
        problems.addAll(waterOpen(grid));
        if (incomplete) return problems;

        for (Marker m : markers) {
            Cell c = m.cell();
            if (m.label().startsWith("pad") && !fits(grid, c)) {
                problems.add("pad-standable: " + m.label() + " " + fmt(c) + " needs a solid floor and 2 air above");
            } else if (m.label().startsWith("entry") && !fits(grid, c)) {
                problems.add("entry-standable: " + m.label() + " " + fmt(c) + " needs a solid floor and 2 air above");
            } else if (m.label().equals("spectator") && !fits(grid, c)) {
                problems.add("spectator-standable: " + fmt(c) + " needs a solid floor and 2 air above");
            }
        }

        List<Cell> pads = new ArrayList<>();
        for (Plan.Team team : plan.teams().values()) pads.addAll(team.pads());
        spawnProblems(plan, grid, pads, problems);

        Cell start = pads.stream().filter(p -> fits(grid, p)).findFirst().orElse(null);
        Set<Integer> reach = Set.of();
        if (start != null) {
            ReachGraph graph = Reach.graph(grid, Walker.PLAYER, start);
            reach = graph.edges().keySet();
            for (Marker m : markers) {
                if (!m.label().equals("spectator") && fits(grid, m.cell()) && !graph.contains(m.cell())) {
                    problems.add("marker-unreachable: " + m.label() + " " + fmt(m.cell()) + " cannot be walked to from the pads");
                }
            }
            Set<Integer> out = graph.reaching(grid.idx(start.x(), start.y(), start.z()));
            Set<Cell> trapped = new HashSet<>();
            for (int i : reach) if (!out.contains(i)) trapped.add(grid.cell(i));
            if (!trapped.isEmpty()) {
                problems.add("floor-trap: " + trapped.size() + " cells cannot be walked out of, e.g. " + sample(trapped));
            }
        }

        Set<Integer> gallery = Set.of();
        Cell spectator = plan.spectator();
        if (fits(grid, spectator)) {
            gallery = Reach.floodIndexes(grid, Walker.PLAYER, spectator);
            boolean overlap = false;
            for (int i : gallery) if (reach.contains(i)) overlap = true;
            for (Marker m : markers) {
                if (!m.label().equals("spectator") && gallery.contains(grid.idx(m.cell().x(), m.cell().y(), m.cell().z()))) {
                    overlap = true;
                }
            }
            if (overlap) problems.add("spectator-path: the spectator can walk to the fight floor");
            List<Cell> targets = new ArrayList<>(pads);
            targets.addAll(plan.mobSpawns());
            boolean sees = false;
            for (Cell target : targets) {
                if (clearSight(grid, spectator, target)) {
                    sees = true;
                    break;
                }
            }
            if (!sees) problems.add("spectator-view: no clear line of sight through glass from the spectator to the floor");
        }

        if (start != null) {
            Set<Cell> loose = new HashSet<>();
            for (Cell c : grid.standable(Walker.PLAYER)) {
                int i = grid.idx(c.x(), c.y(), c.z());
                if (!reach.contains(i) && !gallery.contains(i)) loose.add(c);
            }
            if (!loose.isEmpty()) {
                problems.add("floor-unreachable: " + loose.size() + " standable cells cannot be reached on foot (perches), e.g. "
                        + sample(loose));
            }
        }

        Set<Integer> walkable = new LinkedHashSet<>(reach);
        walkable.addAll(gallery);
        roofProblems(grid, walkable, problems);
        byte[] light = Light.levels(grid);
        List<Cell> dark = new ArrayList<>();
        for (int i : walkable) if (light[i] < PlanLimits.MIN_LIGHT) dark.add(grid.cell(i));
        if (!dark.isEmpty()) {
            problems.add("light: " + dark.size() + " floor cells are darker than " + PlanLimits.MIN_LIGHT + ", e.g. " + sample(dark));
        }

        ravagerProblems(plan, grid, problems);
        return problems;
    }

    private static boolean fatal(String problem) {
        for (String prefix : FATAL) if (problem.startsWith(prefix)) return true;
        return false;
    }

    private static boolean fits(Grid grid, Cell c) {
        return grid.fits(Walker.PLAYER, c.x(), c.y(), c.z());
    }

    // ---- structure ----

    private static boolean clearsBounds(Plan plan, Cell size) {
        boolean[] covered = new boolean[size.x() * size.y() * size.z()];
        for (Plan.Fill fill : plan.fills()) {
            if (!Blocks.baseName(fill.block()).equals("air")) break;
            Cell a = fill.from(), b = fill.to();
            if (a.x() > b.x() || a.y() > b.y() || a.z() > b.z() || a.x() < 0 || a.y() < 0 || a.z() < 0
                    || b.x() >= size.x() || b.y() >= size.y() || b.z() >= size.z()) {
                return false;
            }
            for (int x = a.x(); x <= b.x(); x++) {
                for (int y = a.y(); y <= b.y(); y++) {
                    int start = (x * size.y() + y) * size.z();
                    java.util.Arrays.fill(covered, start + a.z(), start + b.z() + 1, true);
                }
            }
        }
        for (boolean c : covered) if (!c) return false;
        return true;
    }

    private static List<String> structure(Plan plan) {
        List<String> problems = new ArrayList<>();
        if (plan.schema() != PlanLimits.SCHEMA) problems.add("schema: expected " + PlanLimits.SCHEMA + ", got " + plan.schema());
        String name = plan.name() == null ? "" : plan.name();
        if (!NAME.matcher(name).matches()) {
            problems.add("name: " + Blocks.repr(name) + " must be lowercase letters, digits and underscores");
        }
        Cell size = plan.size();
        if (Math.min(size.x(), Math.min(size.y(), size.z())) < 1 || size.y() > PlanLimits.MAX_HEIGHT
                || Math.max(size.x(), size.z()) > PlanLimits.MAX_FOOTPRINT) {
            problems.add("size: " + fmt(size) + " must be positive, height <= " + PlanLimits.MAX_HEIGHT + ", footprint <= "
                    + PlanLimits.MAX_FOOTPRINT);
            return problems;
        }
        if (plan.fills().isEmpty()) {
            problems.add("clear-first: the plan has no fills");
            return problems;
        }
        if (!clearsBounds(plan, size)) {
            problems.add("clear-first: the leading air fills must clear the whole bounds to minecraft:air");
        }
        Set<String> blocks = new HashSet<>();
        Set<String> banned = new TreeSet<>();
        for (int n = 0; n < plan.fills().size(); n++) {
            Plan.Fill fill = plan.fills().get(n);
            blocks.add(fill.block());
            if (!Blocks.isBlockFormat(fill.block())) {
                problems.add("block-format: fill " + n + " has a malformed block " + Blocks.repr(fill.block()));
                continue;
            }
            String base = Blocks.baseName(fill.block());
            if (Blocks.isBanned(base) && !(name.equals(PlanLimits.LOBBY) && Blocks.isLobbyStationBlock(base))) {
                banned.add(fill.block());
            }
            Cell a = fill.from(), b = fill.to();
            String span = "fill " + n + " " + fmt(a) + ".." + fmt(b);
            if (a.x() > b.x() || a.y() > b.y() || a.z() > b.z()) {
                problems.add("fill-order: " + span + " has from > to");
                continue;
            }
            if (a.x() < 0 || a.y() < 0 || a.z() < 0 || b.x() >= size.x() || b.y() >= size.y() || b.z() >= size.z()) {
                problems.add("fill-bounds: " + span + " leaves the bounds");
                continue;
            }
            if (fill.volume() > PlanLimits.MAX_FILL_VOLUME) {
                problems.add("fill-volume: fill " + n + " covers " + fill.volume() + " blocks (max " + PlanLimits.MAX_FILL_VOLUME + ")");
            }
        }
        for (String block : banned) problems.add("banned: " + block + " may not be used");
        if (blocks.size() > PlanLimits.MAX_PALETTE) {
            problems.add("palette: " + blocks.size() + " distinct blocks (max " + PlanLimits.MAX_PALETTE + ")");
        }
        return problems;
    }

    // ---- markers and capacity ----

    /** Adds marker problems and fills {@code markers}; true when the plan misses a marker or has one out of bounds. */
    private static boolean markerProblems(Plan plan, List<String> problems, List<Marker> markers) {
        boolean incomplete = false;
        List<String> names = PlanLimits.TEAM_NAMES;
        if (plan.teams().isEmpty() || plan.teams().size() > names.size()) {
            problems.add("team: need 1 to " + names.size() + " teams, got " + plan.teams().size());
        }
        Set<Cell> seen = new HashSet<>();
        for (Map.Entry<String, Plan.Team> e : plan.teams().entrySet()) {
            String name = e.getKey();
            Plan.Team team = e.getValue();
            if (!names.contains(name)) problems.add("team: " + Blocks.repr(name) + " is not one of " + String.join(", ", names));
            if (team.pads().isEmpty()) problems.add("team: " + name + " has no pads");
            for (Cell pad : team.pads()) {
                if (!seen.add(pad)) problems.add("team: pad " + fmt(pad) + " is listed twice");
                markers.add(new Marker("pad " + name, pad));
            }
            if (team.entry() == null) {
                problems.add("entry: team " + name + " has no entry marker");
                incomplete = true;
            } else {
                markers.add(new Marker("entry " + name, team.entry()));
            }
        }
        for (Cell spawn : plan.mobSpawns()) markers.add(new Marker("spawn", spawn));
        if (plan.spectator() == null) {
            problems.add("spectator: the plan has no spectator marker");
            incomplete = true;
        } else {
            markers.add(new Marker("spectator", plan.spectator()));
        }
        Cell size = plan.size();
        for (Marker m : markers) {
            Cell c = m.cell();
            if (c.x() < 0 || c.x() >= size.x() || c.y() < 0 || c.y() >= size.y() || c.z() < 0 || c.z() >= size.z()) {
                problems.add("marker-bounds: " + m.label() + " " + fmt(c) + " is outside the bounds");
                incomplete = true;
            }
        }
        return incomplete;
    }

    private static void capacityProblems(Plan plan, List<String> problems) {
        Plan.Capacity cap = plan.capacity();
        if (cap.teams() != plan.teams().size()) {
            problems.add("capacity: teams=" + cap.teams() + " but " + plan.teams().size() + " team markers");
        }
        if (cap.perTeam() < 1) problems.add("capacity: per_team=" + cap.perTeam() + " must be at least 1");
        for (Map.Entry<String, Plan.Team> e : plan.teams().entrySet()) {
            if (e.getValue().pads().size() * PlanLimits.PLAYERS_PER_PAD < cap.perTeam()) {
                problems.add("capacity: " + e.getKey() + " has " + e.getValue().pads().size() + " pads for per_team=" + cap.perTeam());
            }
        }
        if (cap.mobs() < 0) problems.add("capacity: mobs=" + cap.mobs() + " must not be negative");
        if (cap.mobs() > 0 && plan.mobSpawns().isEmpty()) {
            problems.add("capacity: mobs are expected but there are no mob spawn points");
        }
    }

    // ---- geometry ----

    /** Water may only sit in a sealed pool: its sides and floor solid or water, so it can never flow. */
    private static List<String> waterOpen(Grid grid) {
        int[][] around = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};
        List<Cell> leaks = new ArrayList<>();
        for (int x = 0; x < grid.sx; x++) {
            for (int y = 0; y < grid.sy; y++) {
                for (int z = 0; z < grid.sz; z++) {
                    if (!"water".equals(grid.base(x, y, z))) continue;
                    for (int[] d : around) {
                        int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                        if (!grid.inBounds(nx, ny, nz)) continue;
                        if (!grid.isSolid(nx, ny, nz)) {
                            leaks.add(new Cell(x, y, z));
                            break;
                        }
                    }
                }
            }
        }
        List<String> problems = new ArrayList<>();
        if (!leaks.isEmpty()) {
            problems.add("water-open: " + leaks.size() + " water cells touch open air at the side or below, e.g. " + sample(leaks));
        }
        return problems;
    }

    private static List<String> sealed(Grid grid) {
        List<Cell> open = new ArrayList<>();
        List<Cell> topGlass = new ArrayList<>();
        for (int x = 0; x < grid.sx; x++) {
            for (int y = 0; y < grid.sy; y++) {
                for (int z = 0; z < grid.sz; z++) {
                    if (x == 0 || x == grid.sx - 1 || y == 0 || y == grid.sy - 1 || z == 0 || z == grid.sz - 1) {
                        int i = grid.idx(x, y, z);
                        if (!grid.isSolid(i)) open.add(new Cell(x, y, z));
                        else if (y == grid.sy - 1 && grid.isGlass(i)) topGlass.add(new Cell(x, y, z));
                    }
                }
            }
        }
        List<String> problems = new ArrayList<>();
        if (!open.isEmpty()) problems.add("shell-open: " + open.size() + " outer cells are not solid, e.g. " + sample(open));
        if (!topGlass.isEmpty()) problems.add("shell-open: glass in the top face lets sunlight in, e.g. " + sample(topGlass));
        return problems;
    }

    private static void spawnProblems(Plan plan, Grid grid, List<Cell> pads, List<String> problems) {
        for (Cell spawn : plan.mobSpawns()) {
            int x = spawn.x(), y = spawn.y(), z = spawn.z();
            boolean floorOk = y >= 1;
            boolean airOk = true;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (!grid.isSolid(x + dx, y - 1, z + dz)) floorOk = false;
                    for (int yy = y; yy < y + 3; yy++) {
                        if (!grid.inBounds(x + dx, yy, z + dz) || grid.isSolid(x + dx, yy, z + dz)) airOk = false;
                    }
                }
            }
            if (!floorOk) problems.add("spawn-floor: " + fmt(spawn) + " needs a solid 3x3 floor");
            if (!airOk) problems.add("spawn-air: " + fmt(spawn) + " needs a 3x3 column with 3 air above");
            for (Cell pad : pads) {
                if (Math.hypot(x - pad.x(), z - pad.z()) < PlanLimits.MIN_SPAWN_DISTANCE) {
                    problems.add("spawn-distance: " + fmt(spawn) + " is within " + PlanLimits.MIN_SPAWN_DISTANCE + " of pad " + fmt(pad));
                    break;
                }
            }
        }
    }

    private static void roofProblems(Grid grid, Set<Integer> cells, List<String> problems) {
        List<Cell> glassy = new ArrayList<>(), open = new ArrayList<>();
        for (int i : cells) {
            Cell c = grid.cell(i);
            boolean solidRoof = false, hasGlass = false;
            for (int yy = c.y() + 1; yy < grid.sy; yy++) {
                int j = grid.idx(c.x(), yy, c.z());
                if (grid.isGlass(j)) hasGlass = true;
                else if (grid.isSolid(j) && grid.emission(j) == 0) solidRoof = true;
            }
            if (hasGlass) glassy.add(c);
            if (!solidRoof) open.add(c);
        }
        if (!glassy.isEmpty()) problems.add("roof-glass: glass above " + glassy.size() + " floor cells, e.g. " + sample(glassy));
        if (!open.isEmpty()) problems.add("roof-open: no solid roof above " + open.size() + " floor cells, e.g. " + sample(open));
    }

    /** True when the line from an eye above {@code a} to {@code b} passes only air and glass, and through glass. */
    /** Whether someone standing in {@code a} sees a player standing in {@code b} through glass, nothing solid between. */
    public static boolean clearSight(Grid grid, Cell a, Cell b) {
        double sx = a.x() + 0.5, sy = a.y() + 1.62, sz = a.z() + 0.5;
        double ex = b.x() + 0.5, ey = b.y() + 1.0, ez = b.z() + 0.5;
        double length = Math.sqrt((ex - sx) * (ex - sx) + (ey - sy) * (ey - sy) + (ez - sz) * (ez - sz));
        int steps = Math.max(1, (int) (length / 0.2));
        boolean sawGlass = false;
        for (int k = 0; k <= steps; k++) {
            double t = (double) k / steps;
            int x = (int) Math.floor(sx + (ex - sx) * t);
            int y = (int) Math.floor(sy + (ey - sy) * t);
            int z = (int) Math.floor(sz + (ez - sz) * t);
            if (!grid.inBounds(x, y, z)) return false;
            int i = grid.idx(x, y, z);
            if (grid.isGlass(i)) sawGlass = true;
            else if (grid.isSolid(i)) return false;
        }
        return sawGlass;
    }

    private static void ravagerProblems(Plan plan, Grid grid, List<String> problems) {
        List<Cell> starts = new ArrayList<>();
        for (Cell spawn : plan.mobSpawns()) {
            boolean any = false;
            for (int a = 0; a <= 1; a++) {
                for (int b = 0; b <= 1; b++) {
                    if (grid.fits(Walker.RAVAGER, spawn.x() - a, spawn.y(), spawn.z() - b)) {
                        starts.add(new Cell(spawn.x() - a, spawn.y(), spawn.z() - b));
                        any = true;
                    }
                }
            }
            if (!any) problems.add("ravager: no 2x2x4 body fits at spawn " + fmt(spawn));
        }
        if (starts.isEmpty()) return;
        Set<Cell> reach = Reach.flood(grid, Walker.RAVAGER, starts.toArray(Cell[]::new));
        for (Map.Entry<String, Plan.Team> e : plan.teams().entrySet()) {
            for (Cell pad : e.getValue().pads()) {
                boolean near = false;
                for (Cell r : reach) {
                    if (r.x() - 2 <= pad.x() && pad.x() <= r.x() + 3 && r.z() - 2 <= pad.z() && pad.z() <= r.z() + 3
                            && Math.abs(r.y() - pad.y()) <= 1) {
                        near = true;
                        break;
                    }
                }
                if (!near) problems.add("ravager: no ravager path reaches " + e.getKey() + " pad " + fmt(pad) + " from the mob spawns");
            }
        }
    }
}
