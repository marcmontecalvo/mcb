package com.vulpine.mcb.core.build.site;

import static com.vulpine.mcb.core.build.site.SiteRules.CONTAINERS;
import static com.vulpine.mcb.core.build.site.SiteRules.FLOWERS;
import static com.vulpine.mcb.core.build.site.SiteRules.MAX_FILL_DEPTH;
import static com.vulpine.mcb.core.build.site.SiteRules.POND_PLANTS;
import static com.vulpine.mcb.core.build.site.SiteRules.UNBREAKABLE;
import static com.vulpine.mcb.core.build.site.SiteRules.ident;
import static com.vulpine.mcb.core.build.site.SiteRules.mentions;

import com.vulpine.mcb.core.build.rules.Grove;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What is still wrong in the site, read from the live world (pure): cells to break, cells to fill (lowest first
 * within a column), cells not loaded, and cells that stay wrong with the reason. {@code held} lists fills a worker
 * set aside (see {@link RoundPlan}); a plain plan has none. The collections are read-only.
 */
public record SitePlan(List<Cell> breaks, List<Cell> fills, List<Cell> unknown, Map<Cell, String> blocked,
                       Set<Cell> held) {
    /** The reason {@link RoundPlan} gives a cell a worker has set aside for a while. */
    public static final String DEFERRED = "deferred";

    public SitePlan {
        breaks = Collections.unmodifiableList(breaks);
        fills = Collections.unmodifiableList(fills);
        unknown = Collections.unmodifiableList(unknown);
        blocked = Collections.unmodifiableMap(blocked);
        held = Collections.unmodifiableSet(held);
    }

    /**
     * Plans the site. {@code face} judges support by real collision boxes (null: by block name). {@code keep}: the
     * build's own standing scaffolding (a run resumed from a stage), as good as empty here: the builder climbs it and
     * takes it back. A null state is an unloaded cell and is reported, never assumed air.
     */
    public static SitePlan plan(Site site, Template template, WorldView world, Set<Cell> protectedCells,
                                FaceTest face, Set<Cell> keep) {
        Parts all = new Parts();
        for (Column col : site.columns()) column(site, template, world, protectedCells, face, keep, col, all);
        return all.plan();
    }

    /** The lists of a plan in the making: of the whole site, or of one column of it. */
    static final class Parts {
        final List<Cell> breaks = new ArrayList<>(), fills = new ArrayList<>(), unknown = new ArrayList<>();
        final Map<Cell, String> blocked = new LinkedHashMap<>();

        boolean isEmpty() {
            return breaks.isEmpty() && fills.isEmpty() && unknown.isEmpty() && blocked.isEmpty();
        }

        void add(Parts more) {
            breaks.addAll(more.breaks);
            fills.addAll(more.fills);
            unknown.addAll(more.unknown);
            blocked.putAll(more.blocked);
        }

        SitePlan plan() {
            return new SitePlan(breaks, fills, unknown, blocked, Set.of());
        }
    }

    /** What is wrong in one column: it depends on the blocks of that column and no other. */
    static void column(Site site, Template template, WorldView world, Set<Cell> protectedCells, FaceTest face, Set<Cell> keep,
                       Column col, Parts out) {
        List<Cell> breaks = out.breaks, fills = out.fills, unknown = out.unknown;
        Map<Cell, String> blocked = out.blocked;
        Map<Cell, String> target = template.cells();
        for (int y = site.topY(); y > site.groundY(); y--) {
            Cell pos = new Cell(col.x(), y, col.z());
            if (template.cells().asIs(pos)) continue;
            String ident = ident(world.state(pos));
            if (ident == null) {
                unknown.add(pos);
                continue;
            }
            String want = target.get(pos);
            String wanted = want == null || want.isEmpty() ? null : ident(want);
            if (States.AIR.contains(ident) || ident.equals(wanted) || keep.contains(pos) || Grove.stands(want, world.state(pos))) continue;
            if (wanted != null && !States.AIR.contains(wanted)) {
                // A house block goes here, so whatever stands in it comes out anyway. Cut ground and vegetation
                // now: its dirt is the fill. Leaving it to the builder kept a mound under the ground floor
                // while the fill ran dry and the body carved the hillside for dirt instead (run
                // 20261117T130121185147Z). Fluids, containers and bedrock stay the builder's business.
                if (!(States.FLUIDS.contains(ident) || mentions(ident, CONTAINERS) || mentions(ident, UNBREAKABLE))) {
                    breaks.add(pos);
                }
            } else if (protectedCells.contains(pos) || mentions(ident, CONTAINERS)) {
                blocked.put(pos, "protected");
            } else if (mentions(ident, UNBREAKABLE)) {
                blocked.put(pos, "unbreakable");
            } else if (States.FLUIDS.contains(ident)) {
                blocked.put(pos, "fluid_above_ground");
            } else {
                breaks.add(pos);
            }
        }
        // nothing of the build stands down there: what the ground is like under it is all the same
        if (template.cells().asIs(new Cell(col.x(), site.groundY(), col.z()))) return;
        fillColumn(site, target, world, face, keep, col, breaks, fills, unknown, blocked);
    }

    /** What the site holds that no job may touch, with the reason, and how many of its cells are not loaded. */
    public record InTheWay(Map<Cell, String> cells, int unknown) {}

    /**
     * Looks for what makes the place the wrong one: above the ground and wherever the template has a cell, a protected
     * cell, or a container that is not the template's own. {@code keep} is as for {@link #plan}.
     */
    public static InTheWay inTheWay(Site site, Template template, WorldView world, Set<Cell> protectedCells, Set<Cell> keep) {
        Map<Cell, String> out = new LinkedHashMap<>();
        int[] unknown = {0};
        for (Column col : site.columns()) {
            for (int y = site.topY(); y > site.groundY(); y--) {
                look(new Cell(col.x(), y, col.z()), template, world, protectedCells, keep, out, unknown);
            }
        }
        for (Cell c : template.cells().keySet()) {
            if (c.y() <= site.groundY() || c.y() > site.topY()) look(c, template, world, protectedCells, keep, out, unknown);
        }
        return new InTheWay(Collections.unmodifiableMap(out), unknown[0]);
    }

    private static void look(Cell c, Template template, WorldView world, Set<Cell> protectedCells, Set<Cell> keep,
                             Map<Cell, String> out, int[] unknown) {
        if (template.cells().asIs(c)) return;
        String ident = ident(world.state(c));
        if (ident == null) {
            unknown[0]++;
            return;
        }
        String want = template.cells().get(c);
        if (States.AIR.contains(ident) || keep.contains(c) || want != null && !want.isEmpty() && ident.equals(ident(want))) return;
        if (protectedCells.contains(c) || mentions(ident, CONTAINERS)) out.put(c, "protected");
    }

    /** True when {@code pos} is a site cell above ground (or a ground stump) that the site plan wants broken. */
    public static boolean needsBreak(Site site, Template template, WorldView world, Set<Cell> protectedCells,
                                     Set<Cell> keep, Cell pos) {
        if (!site.contains(pos) || keep.contains(pos) || template.cells().asIs(pos)) return false;
        String ident = ident(world.state(pos));
        if (ident == null) return false;
        if (pos.y() == site.groundY()) {
            return ident.contains("_log") && !template.cells().containsKey(pos);
        }
        if (pos.y() <= site.groundY() || pos.y() > site.topY()) return false;
        String want = template.cells().get(pos);
        String wanted = want == null || want.isEmpty() ? null : ident(want);
        if (States.AIR.contains(ident) || ident.equals(wanted) || Grove.stands(want, world.state(pos))) return false;
        if (wanted != null && !States.AIR.contains(wanted)) {
            return !(States.FLUIDS.contains(ident) || mentions(ident, CONTAINERS) || mentions(ident, UNBREAKABLE));
        }
        return !(protectedCells.contains(pos) || mentions(ident, CONTAINERS)
            || mentions(ident, UNBREAKABLE) || States.FLUIDS.contains(ident));
    }

    /** The ground cell and what is under it: a stump out, then the run of non-support cells down to real ground. */
    private static void fillColumn(Site site, Map<Cell, String> target, WorldView world, FaceTest face, Set<Cell> keep,
                                   Column col, List<Cell> breaks, List<Cell> fills, List<Cell> unknown, Map<Cell, String> blocked) {
        int y = site.groundY();
        List<Cell> run = new ArrayList<>();
        Cell ground = new Cell(col.x(), y, col.z());
        String top = ident(world.state(ground));
        if (top != null && top.contains("_log") && !target.containsKey(ground)) {
            breaks.add(ground); // a stump in the ground: out, then dirt
        }
        while (true) {
            Cell cell = new Cell(col.x(), y, col.z());
            String ident = ident(world.state(cell));
            if (ident == null) {
                unknown.add(cell);
                run.clear();
                break;
            }
            boolean support = !POND_PLANTS.contains(ident)
                && (face != null ? face.hasFace(cell) : !States.REPLACEABLE.contains(ident) && !FLOWERS.contains(ident));
            if (support && keep.contains(cell)) {
                // The build's own scaffolding is no ground: a tower foot in a pond's ground cell hid the water under
                // it, and that cell left the fill pool unfilled. The cell it stands in is filled after the cleanup.
                y--;
                continue;
            }
            if (support) break;
            run.add(cell);
            y--;
            if (run.size() > MAX_FILL_DEPTH) {
                blocked.put(ground, "no_support_within_depth");
                run.clear();
                break;
            }
        }
        Collections.reverse(run); // lowest first
        fills.addAll(run);
    }
}
