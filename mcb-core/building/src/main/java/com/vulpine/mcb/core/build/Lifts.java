package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Columns of scaffolding from one floor up to another, where the way there is a long one. The drawing of a tower has no
 * stairs, and what its crew climbs by stands where it happened to be put up: on the site of 157 by 87 blocks at its two
 * ends, so that a body walked 230 to 480 cells to get six blocks up (live, December 30). It puts a column up beside where
 * it wants to go and climbs that, as a player would, and the whole crew has it until the clean-up.
 */
final class Lifts {
    /** Cells of a way that is no long one. */
    private static final int LONG = 100;
    /** Cells of walking a column has to save the body that puts it up; everybody after it saves them again. */
    private static final int GAIN = 50;
    /** Ticks until the crew looks for a place again. */
    private static final long EVERY = 100;
    /** Places looked at closely, and of those the ones whose walks are measured. */
    private static final int LOOKS = 400, MEASURED = 4;
    /** Cells of walking a block of climbing takes, and one of putting the column up. */
    private static final int CLIMB = 2, PLACE = 2;
    /** A stand this much higher is on another floor. */
    private static final int FLOOR = 3;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private record Place(Cell exit, Cell side, int least) {}

    private final Crew crew;
    private long again = Long.MIN_VALUE;

    Lifts(Crew crew) {
        this.crew = crew;
    }

    /** True when {@code body}, about to walk up to {@code stand}, is to put up a column that saves it most of the way. */
    boolean plan(Body body, Cell stand, long tick) {
        Cell feet = body.pose().cell();
        if (stand.y() - feet.y() <= FLOOR || tick < again || !crew.wide() || crew.phase() != Phase.STRUCTURE) return false;
        if (crew.scaffolding.of(body.id()) != null || crew.scaffolding.lifting()) return false;
        int held = body.inventory().count(ScaffoldPlans.ITEM);
        if (held < stand.y() - feet.y()) return false;
        List<Cell> way = crew.siteWalks.across(feet, stand);
        if (way == null || way.size() < LONG) return false;
        again = tick + EVERY;
        List<Cell> column = null;
        Cell exit = null;
        int best = way.size() - GAIN, measured = 0, free = 0;
        List<Place> places = places(feet, stand, best);
        for (Place p : places) {
            if (p.least() >= best || measured >= MEASURED) break;
            List<Cell> cells = column(p, feet);
            if (cells == null) continue;
            free++;
            int missing = (int) cells.stream().filter(c -> !States.isScaffolding(crew.board.world().state(c))).count();
            if (missing == 0 || missing > held) continue;
            measured++;
            List<Cell> to = crew.siteWalks.across(feet, cells.getFirst()), on = crew.siteWalks.across(p.exit(), stand);
            if (to == null || on == null) continue;
            int all = to.size() + CLIMB * cells.size() + PLACE * missing + on.size();
            if (all >= best) continue;
            best = all;
            column = cells;
            exit = p.exit();
        }
        if (column == null) {
            crew.ctx.hub().emit(crew.jobId, "job_no_lift", Map.of("body", body.id(), "from", feet.text(), "to", stand.text(), "way", way.size(),
                "scaffolding", held, "places", places.size(), "free", free, "measured", measured));
        }
        return column != null && Scaffolder.register(crew, ScaffoldPlans.Plan.lift(body.id(), exit, column), tick);
    }

    /** The cells beside the edge of the floor {@code stand} is on, the least way over them first. */
    private List<Place> places(Cell feet, Cell stand, int most) {
        List<Place> out = new ArrayList<>();
        for (int y = stand.y() - 1; y <= stand.y() + 1; y++) {
            for (Cell exit : crew.siteWalks.level(y)) {
                int on = flat(exit, stand);
                if (on >= most) continue;
                for (int[] d : SIDES) {
                    Cell side = exit.offset(d[0], 0, d[1]);
                    int least = on + flat(feet, side) + (CLIMB + PLACE) * (y - feet.y());
                    if (least < most && open(side) && open(side.offset(0, 1, 0)) && open(side.offset(0, -1, 0))) out.add(new Place(exit, side, least));
                }
            }
        }
        out.sort(Comparator.comparingInt(Place::least).thenComparing(Place::exit).thenComparing(Place::side));
        return out.size() > LOOKS ? out.subList(0, LOOKS) : out;
    }

    /** The column under {@code p}, its foot first, down to the floor the body is on; null when something is in its way. */
    private List<Cell> column(Place p, Cell feet) {
        List<Cell> cells = new ArrayList<>();
        Cell c = p.side().offset(0, -1, 0);
        while (c.y() >= feet.y() - 1 && open(c)) {
            cells.add(c);
            c = c.offset(0, -1, 0);
        }
        if (cells.isEmpty() || cells.getLast().y() > feet.y() + 1 || !crew.siteWalks.known(cells.getLast())) return null;
        Collections.reverse(cells);
        return cells;
    }

    /** Free for the column or a body on it, now and when the build is done; scaffolding that stands there is part of it. */
    private boolean open(Cell c) {
        String state = crew.board.world().state(c);
        if (state == null || !crew.board.watch().contains(c) || crew.reserved().contains(c) || crew.ownedByOther(c)) return false;
        return States.isScaffolding(state) || States.AIR.contains(States.parse(state).name());
    }

    private static int flat(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z());
    }
}
