package com.vulpine.mcb.core.arena.design;

import com.vulpine.mcb.core.arena.plan.Grid;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.arena.plan.PlanValidator;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * An arena laid out from the few numbers of the dashboard's "Design an arena" form ({@link CustomSpec}). Floor surface at
 * y=1 (feet y=2), a two-thick shell, red pads at the west end and blue at the east, mob spawns down the middle line, cover
 * between them, a lamp grid in the floor, and a spectator gallery behind glass along the north wall (low z).
 */
final class CustomArena {
    static final String DESCRIPTION = "An arena laid out from its size, teams, mobs, cover and blocks";

    private static final String LAMP = "minecraft:sea_lantern";
    private static final String GLASS = "minecraft:glass";
    private static final String HANGING = "minecraft:lantern[hanging=true]";
    private static final int GALLERY_DEPTH = 3; // inside; the wall with the window is one more
    private static final int GALLERY_RAISE = 3; // the gallery floor stands this far above the arena floor
    private static final int LAMP_SPACING = 5;
    private static final int SPAWN_STEP = 5;
    private static final int COVER_GAP = 3; // a ravager fits between two pieces of cover

    /** A rectangle of floor cells, all four edges included. */
    private record Area(int x0, int z0, int x1, int z1) {
        boolean apart(Area other, int margin) {
            return x1 + margin < other.x0 || x0 - margin > other.x1 || z1 + margin < other.z0 || z0 - margin > other.z1;
        }

        boolean holds(int x, int z) {
            return x0 <= x && x <= x1 && z0 <= z && z <= z1;
        }
    }

    private final CustomSpec spec;
    private final int sx, sy, sz;
    private final int top; // the highest open layer
    private final int xLo = 2, xHi, zLo = 2, zHi; // the walkable inside
    private final int cx;
    private final int galleryHalf, front; // half the gallery's width; the z of its window wall
    private final Area gallery;
    private final List<Plan.Fill> fills = new ArrayList<>();
    private final List<Area> reserved = new ArrayList<>(); // cover keeps clear of these

    private CustomArena(CustomSpec spec) {
        this.spec = spec;
        sx = spec.width() + 4;
        sy = spec.height();
        sz = spec.depth() + 4;
        top = sy - 3;
        xHi = sx - 3;
        zHi = sz - 3;
        cx = sx / 2;
        galleryHalf = Math.min(6, (spec.width() - 8) / 2);
        front = zLo + GALLERY_DEPTH;
        gallery = new Area(cx - galleryHalf - 1, zLo, cx + galleryHalf + 1, front);
    }

    static Plan plan(CustomSpec spec) {
        return new CustomArena(spec).build();
    }

    private Plan build() {
        // as many as fit in two columns at the wall; StartPads finds the rest around them
        int most = (zHi - front - 2) / 2 + 1, drawn = Math.min(spec.perTeam(), 2 * Math.min(6, most));
        int rows = drawn <= Math.min(6, most) ? drawn : (drawn + 1) / 2;
        int cols = drawn == rows ? 1 : 2;
        int lo = front + 2 + (rows - 1), hi = zHi - (rows - 1);
        int middle = Math.min(Math.max(sz / 2, lo), hi);
        Map<String, Plan.Team> teams = new LinkedHashMap<>();
        teams.put("red", team(xLo + 2, 1, rows, cols, middle));
        teams.put("blue", team(xHi - 2, -1, rows, cols, middle));
        List<Cell> spawns = spawns(teams);

        shell();
        gallery();
        reserve(teams, spawns);
        List<Cell> targets = new ArrayList<>(spawns);
        for (Plan.Team team : teams.values()) targets.addAll(team.pads());
        List<Area> cover = cover();
        Cell spectator = spectator(cover, targets);
        while (spectator == null) {
            cover = opened(cover, targets);
            spectator = spectator(cover, targets);
        }
        lamps(cover);
        fills.addAll(blocks(cover));
        for (Cell spawn : spawns) fill(spawn.x(), 1, spawn.z(), spawn.x(), 1, spawn.z(), LAMP);
        FloorLamps.topUp(fills, () -> grid(List.of()), LAMP, PlanLimits.MIN_LIGHT, 12, spec.name());

        String description = spec.description() != null ? spec.description()
                : spec.width() + "x" + spec.depth() + " designed arena (" + spec.cover() + " cover)";
        return new Plan(PlanLimits.SCHEMA, spec.name(), new Cell(sx, sy, sz), List.copyOf(fills), teams, spawns, spectator,
                new Plan.Capacity(2, spec.perTeam(), spec.mobs()), description);
    }

    /** The arena as laid so far, with {@code cover} in it. */
    private Grid grid(List<Area> cover) {
        List<Plan.Fill> all = new ArrayList<>(fills);
        all.addAll(blocks(cover));
        return Grid.of(new Plan(PlanLimits.SCHEMA, spec.name(), new Cell(sx, sy, sz), all, Map.of(), List.of(), null, null, null));
    }

    private List<Plan.Fill> blocks(List<Area> cover) {
        List<Plan.Fill> out = new ArrayList<>();
        for (Area piece : cover) {
            boolean wall = piece.x0() == piece.x1() || piece.z0() == piece.z1();
            out.add(new Plan.Fill(new Cell(piece.x0(), 2, piece.z0()), new Cell(piece.x1(), wall ? 2 : top, piece.z1()), spec.wall()));
        }
        return out;
    }

    /** The gallery cell nearest its middle that sees a pad or a mob spawn past the cover; null when none does. */
    private Cell spectator(List<Area> cover, List<Cell> targets) {
        Grid grid = grid(cover);
        int feet = 2 + GALLERY_RAISE;
        List<Cell> spots = new ArrayList<>();
        for (int x = cx - galleryHalf; x <= cx + galleryHalf; x++) {
            for (int z = zLo; z < front; z++) spots.add(new Cell(x, feet, z));
        }
        spots.sort(Comparator.comparingInt((Cell c) -> Math.abs(c.x() - cx) + Math.abs(c.z() - (zLo + 1)))
                .thenComparing(Comparator.naturalOrder()));
        for (Cell spot : spots) {
            for (Cell target : targets) if (PlanValidator.clearSight(grid, spot, target)) return spot;
        }
        return null;
    }

    /** The cover without the one piece that hides the floor from the gallery, or without its first when several do. */
    private List<Area> opened(List<Area> cover, List<Cell> targets) {
        if (cover.isEmpty()) throw new IllegalStateException("the gallery cannot see the floor");
        for (Area piece : cover) {
            List<Area> rest = cover.stream().filter(p -> p != piece).toList();
            if (spectator(rest, targets) != null) return rest;
        }
        return cover.subList(1, cover.size());
    }

    private void fill(int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        fills.add(new Plan.Fill(new Cell(x0, y0, z0), new Cell(x1, y1, z1), block));
    }

    /** A team's pads in one or two columns from {@code x} inwards ({@code inward} is +1 or -1), its entry in front. */
    private Plan.Team team(int x, int inward, int rows, int cols, int middle) {
        List<Cell> pads = new ArrayList<>();
        for (int c = 0; c < cols; c++) {
            for (int r = 0; r < rows; r++) pads.add(new Cell(x + 2 * c * inward, 2, middle - (rows - 1) + 2 * r));
        }
        return new Plan.Team(List.copyOf(pads), new Cell(x + (2 * (cols - 1) + 3) * inward, 2, middle));
    }

    /** One spawn for every six mobs, as many as fit down the middle line. */
    private List<Cell> spawns(Map<String, Plan.Team> teams) {
        if (spec.mobs() == 0) return List.of();
        int first = front + 4, last = zHi - 3;
        int want = Math.min(6, (spec.mobs() + 5) / 6);
        int count = Math.max(1, Math.min(want, Math.floorDiv(last - first, SPAWN_STEP) + 1));
        int start = first + Math.max(0, Math.floorDiv(last - first - (count - 1) * SPAWN_STEP, 2));
        List<Cell> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(new Cell(cx, 2, start + SPAWN_STEP * i));
        for (Cell spawn : out) {
            for (Plan.Team team : teams.values()) {
                for (Cell pad : team.pads()) {
                    if (Math.hypot(spawn.x() - pad.x(), spawn.z() - pad.z()) < PlanLimits.MIN_SPAWN_DISTANCE) {
                        throw new IllegalArgumentException("width is too small for mob spawns: they must be "
                                + PlanLimits.MIN_SPAWN_DISTANCE + "+ blocks from every pad");
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    /** Clears the bounds, then the floor, the roof and the four walls, each two thick. */
    private void shell() {
        int slab = Math.max(1, PlanLimits.MAX_FILL_VOLUME / (sy * sz));
        for (int x = 0; x < sx; x += slab) fill(x, 0, 0, Math.min(x + slab, sx) - 1, sy - 1, sz - 1, PlanLimits.AIR);
        fill(0, 0, 0, sx - 1, 1, sz - 1, spec.floor());
        fill(0, sy - 2, 0, sx - 1, sy - 1, sz - 1, spec.wall());
        fill(0, 2, 0, 1, sy - 3, sz - 1, spec.wall());
        fill(sx - 2, 2, 0, sx - 1, sy - 3, sz - 1, spec.wall());
        fill(2, 2, 0, sx - 3, sy - 3, 1, spec.wall());
        fill(2, 2, sz - 2, sx - 3, sy - 3, sz - 1, spec.wall());
    }

    /** A solid box against the north wall, the room carved out of it, a window cut in its front, and its lights. */
    private void gallery() {
        int floor = 1 + GALLERY_RAISE, feet = floor + 1, west = cx - galleryHalf, east = cx + galleryHalf;
        fill(gallery.x0(), 2, zLo, gallery.x1(), top, front, spec.wall());
        fill(west, feet, zLo, east, top, front - 1, PlanLimits.AIR);
        fill(west + 1, feet, front, east - 1, feet + 2, front, GLASS);
        for (int x = west + 1; x < east; x += 4) fill(x, floor, zLo + 1, x, floor, zLo + 1, LAMP);
        for (int x : new int[] {west + 1, east - 1}) fill(x, top, zLo + 1, x, top, zLo + 1, HANGING);
    }

    private void reserve(Map<String, Plan.Team> teams, List<Cell> spawns) {
        reserved.add(new Area(gallery.x0() - 2, zLo, gallery.x1() + 2, front + 2));
        for (Plan.Team team : teams.values()) {
            List<Cell> cells = new ArrayList<>(team.pads());
            cells.add(team.entry());
            reserved.add(new Area(
                    cells.stream().mapToInt(Cell::x).min().orElseThrow() - 2, cells.stream().mapToInt(Cell::z).min().orElseThrow() - 2,
                    cells.stream().mapToInt(Cell::x).max().orElseThrow() + 2, cells.stream().mapToInt(Cell::z).max().orElseThrow() + 2));
        }
        for (Cell spawn : spawns) reserved.add(new Area(spawn.x() - 3, spawn.z() - 3, spawn.x() + 3, spawn.z() + 3));
    }

    /** Pillars two by two from floor to ceiling, and one-high walls three to five long; how many depends on the floor area. */
    private List<Area> cover() {
        int area = spec.width() * spec.depth();
        int pillars = 0, walls = 0;
        switch (spec.cover()) {
            case "pillars" -> pillars = area / 60;
            case "walls" -> walls = area / 45;
            case "mixed" -> {
                pillars = area / 110;
                walls = area / 90;
            }
            default -> { }
        }
        PythonRandom random = new PythonRandom(spec.seed());
        List<Area> placed = new ArrayList<>();
        scatter(random, placed, pillars, true);
        scatter(random, placed, walls, false);
        return placed;
    }

    private void scatter(PythonRandom random, List<Area> placed, int count, boolean pillar) {
        int made = 0;
        for (int tries = 0; made < count && tries < count * 40; tries++) {
            int w = 2, d = 2;
            if (!pillar) {
                boolean along = random.real() < 0.5;
                int length = 3 + random.below(3);
                w = along ? length : 1;
                d = along ? 1 : length;
            }
            int x = random.between(xLo + 3, xHi - 3 - w + 1);
            int z = random.between(front + 3, zHi - 3 - d + 1);
            Area piece = new Area(x, z, x + w - 1, z + d - 1);
            if (reserved.stream().allMatch(r -> piece.apart(r, 2)) && placed.stream().allMatch(p -> piece.apart(p, COVER_GAP))) {
                placed.add(piece);
                made++;
            }
        }
    }

    /** Lamps set flush in the floor on a grid, but not under the gallery or under cover. */
    private void lamps(List<Area> cover) {
        for (int x : spans(xLo, xHi)) {
            for (int z : spans(zLo, zHi)) {
                if (gallery.holds(x, z) || cover.stream().anyMatch(c -> c.holds(x, z))) continue;
                fill(x, 1, z, x, 1, z, LAMP);
            }
        }
    }

    /** Evenly spaced cells of low..high, at most {@link #LAMP_SPACING} apart. */
    private static TreeSet<Integer> spans(int low, int high) {
        int length = high - low + 1, count = Math.max(1, (length + LAMP_SPACING - 1) / LAMP_SPACING);
        TreeSet<Integer> out = new TreeSet<>();
        for (int i = 0; i < count; i++) out.add(low + (int) ((i + 0.5) * length / count));
        return out;
    }
}
