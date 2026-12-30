package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.companion.PortalBook.Gate;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * One body's way to another dimension: to the portal that leads closest to where it is going (one it remembers, or one in
 * sight), in, and out of the way on the other side. What the game did with it goes in the {@link PortalBook}, so the
 * body finds back. It has the body's walk from the tick {@link #tick} says so until it does not.
 */
final class Journey {
    static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    /** A portal takes a body after 80 ticks in it; the rest is for a world that is slow to load. */
    static final long WAIT_TICKS = 200;
    /** How long it has to have stood still after a crossing before it goes on. */
    static final int LAND_TICKS = 6;
    /** Out of a portal this long, a body can be taken by it again (the game asks 10). */
    static final long COOL_TICKS = 20;
    /** How far a body is aware of a portal, as of people. */
    private static final int SIGHT = (int) Target.SIGHT;
    /** A remembered portal is loaded, and so seen to be there or gone, from this near. */
    private static final double NEAR = 16;
    /** The eight blocks of overworld to one of the nether. */
    private static final int SCALE = 8;
    private static final int MAX_PORTAL_CELLS = 512;
    /** How far from the portal a body steps out of its way. */
    private static final int ASIDE = 3;

    private enum Stage { IDLE, SEEK, APPROACH, ENTER, WAIT, LAND, OUT, COOL }

    private final Walker walker;
    private final WalkRules rules;
    private final Gates gates;
    private final Players players;
    private Stage stage = Stage.IDLE;
    /** Where the journey started and which portal it takes; null while there is none. */
    private String from;
    private String to;
    private Gate gate;
    /** The portal the next way through is to be by, whatever others there are; null for the one that costs least. */
    private Gate asked;
    private double within = Double.MAX_VALUE;
    private Set<Cell> portal = Set.of();
    private long since;
    private Pose still;
    private boolean again;
    private String reason = "", detail = "";

    /** {@code rules} are those of every walk of the body. */
    Journey(Walker walker, WalkRules rules, Gates gates, Players players) {
        this.walker = walker;
        this.rules = rules;
        this.gates = gates;
        this.players = players;
    }

    /** The dimension the body is in; {@code otherwise} while it has no player. */
    String here(String otherwise) {
        return players.body(walker.body().id()).map(Players.Player::dimension).orElse(otherwise);
    }

    /** No portal further away than this is worth the walk. */
    void within(double blocks) {
        within = blocks;
    }

    /** The next crossing is by this portal. */
    void through(Gate by) {
        reset();
        asked = by;
    }

    /** Why it cannot get there; empty while it can. */
    String reason() { return reason; }

    String detail() { return detail; }

    /** What to add to where the body is going; empty when that is in this dimension. */
    String leg() {
        if (stage == Stage.IDLE || stage == Stage.LAND || stage == Stage.OUT && !again) return "";
        if (gate == null) return ", looking for a portal to " + named(to);
        return ", through the portal at " + gate.cell().x() + " " + gate.cell().y() + " " + gate.cell().z() + " to " + named(to);
    }

    /** {@code minecraft:the_nether} as said: the nether. */
    static String named(String dimension) {
        String bare = dimension.substring(dimension.indexOf(':') + 1).replace('_', ' ');
        return bare.startsWith("the ") ? bare : "the " + bare;
    }

    /** Starts over at the next tick, whatever went wrong or was under way. The walk is the caller's to end. */
    void reset() {
        stage = Stage.IDLE;
        from = null;
        gate = null;
        portal = Set.of();
        again = false;
        reason = "";
        detail = "";
    }

    /**
     * One tick on the way to dimension {@code target}; true while the body is on it (or has failed, see {@link #reason}), false when the
     * body is there and free to walk on.
     *
     * @param goal where it goes in {@code target}, null when nobody knows
     * @param lead where in this dimension somebody it follows was last seen, null for none: the portal is by there
     */
    boolean tick(long tick, String target, Cell goal, Cell lead) {
        if (!reason.isEmpty()) {
            if (!here(target).equals(target)) return true;
            reset();
        }
        String here = here(null);
        if (here == null) return stage != Stage.IDLE;  // dead, or on its way between the worlds
        if (from != null && !here.equals(from)) arrive(here, tick);
        if (stage == Stage.LAND && !landed(here, tick)) return true;
        if (stage == Stage.OUT || stage == Stage.COOL) {
            if (aside(tick)) return true;
        }
        if (here.equals(target)) {
            if (from != null) {  // called off: whoever it went after came back
                walker.stop();
                reset();
            }
            return false;
        }
        to = target;
        if (stage == Stage.IDLE) begin(here, goal, lead);
        else if (stage == Stage.SEEK) seek(tick, here, goal);
        if (stage == Stage.APPROACH) approach(here, goal);
        else if (stage == Stage.ENTER) enter(tick, here, goal);
        else if (stage == Stage.WAIT) await(tick, here, goal);
        return true;
    }

    private void fail(String why, String text) {
        walker.stop();
        reason = why;
        detail = text;
    }

    private void begin(String here, Cell goal, Cell lead) {
        from = here;
        walker.stop();
        if (!(here.equals(OVERWORLD) && to.equals(NETHER) || here.equals(NETHER) && to.equals(OVERWORLD))) {
            fail("no_way_to_dimension", "no nether portal leads from " + named(here) + " to " + named(to));
            return;
        }
        Gate found = asked != null ? asked : pick(here, goal, lead);
        asked = null;
        if (found != null) head(found);
        else if (lead != null && !Walker.inside(Goal.near(lead, 2), walker.body().pose())) {
            stage = Stage.SEEK;
            walker.start(Goal.near(lead, 2));
        } else none();
    }

    private void none() {
        fail("no_portal", "I know no portal from " + named(from) + " to " + named(to) + " and see none here");
    }

    /** To where whoever it follows went out of sight: the portal they took is looked for on the way. */
    private void seek(long tick, String here, Cell goal) {
        boolean ended = walker.ended() != null;
        if (!ended && !walker.walking()) {  // the walk was taken from it
            stage = Stage.IDLE;
            return;
        }
        if (!ended && tick % COOL_TICKS != 0) return;
        Gate found = pick(here, goal, null);
        if (found != null) {
            walker.stop();
            head(found);
        } else if (ended) none();
    }

    private void head(Gate found) {
        gate = found;
        stage = Stage.APPROACH;
    }

    /** The portal this way costs least by: the walk to it, and from where it comes out to the goal. */
    private Gate pick(String here, Cell goal, Cell lead) {
        Cell feet = walker.body().pose().cell();
        record Way(Gate gate, Cell exit) {}
        var ways = new ArrayList<Way>();
        for (var link : gates.book().from(here, to)) ways.add(new Way(link.from(), link.to().cell()));
        Gates.Side side = gates.sides().apply(here);
        for (Cell sill : lit(side, feet, SIGHT)) {
            Gate seen = new Gate(here, sill);
            if (ways.stream().noneMatch(w -> w.gate.same(seen))) ways.add(new Way(seen, across(here, sill)));
        }
        ways.removeIf(w -> PortalBook.apart(feet, w.gate.cell()) > within);
        if (lead != null) ways.removeIf(w -> PortalBook.apart(w.gate.cell(), lead) > SIGHT / 2.0);
        return ways.stream().min(Comparator.<Way>comparingDouble(w -> PortalBook.apart(feet, w.gate.cell())
                + (goal != null ? level(w.exit, goal) : 0) + (lead != null ? PortalBook.apart(lead, w.gate.cell()) : 0))
            .thenComparing(w -> w.gate.cell())).map(Way::gate).orElse(null);
    }

    /** The lowest cell of every portal that near, one each, the nearest first. */
    static List<Cell> lit(Gates.Side side, Cell feet, int reach) {
        var found = side.scan().find(new WorldScan.Query(Set.of(PortalFrame.PORTAL), feet, reach, reach, reach, MAX_PORTAL_CELLS));
        var out = new ArrayList<Cell>();
        Set<Cell> known = new TreeSet<>();
        for (var one : found) {
            if (known.contains(one.cell())) continue;
            Set<Cell> cells = PortalFrame.joined(one.cell(), side.world()::state);
            known.addAll(cells);
            if (!cells.isEmpty()) out.add(sills(cells, side.world()).first());
        }
        return out;
    }

    /** Where the game first looks for the other end. */
    private static Cell across(String here, Cell c) {
        return here.equals(NETHER) ? new Cell(c.x() * SCALE, c.y(), c.z() * SCALE)
            : new Cell(Math.floorDiv(c.x(), SCALE), c.y(), Math.floorDiv(c.z(), SCALE));
    }

    private static double level(Cell a, Cell b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z());
    }

    /** The portal cells a body can stand in. */
    private static TreeSet<Cell> sills(Set<Cell> cells, WorldView world) {
        var out = new TreeSet<Cell>();
        for (Cell c : cells) if (!cells.contains(c.offset(0, -1, 0)) && cells.contains(c.offset(0, 1, 0))) out.add(c);
        return out.isEmpty() ? new TreeSet<>(cells) : out;
    }

    /** To a portal it cannot see yet, until it can: then into it, or to another when this one is gone. */
    private void approach(String here, Cell goal) {
        Gates.Side side = gates.sides().apply(here);
        if (side.world().state(gate.cell()) != null) {
            portal = standing(side);
            walker.stop();
            if (portal.isEmpty()) {
                gates.book().forget(gate);
                gate = null;
                Gate other = pick(here, goal, null);
                if (other != null) gate = other;
                else none();
            } else {
                stage = Stage.ENTER;
                walker.start(new Goal.StandOn(sills(portal, side.world())), rules.withPortals(portal));
            }
            return;
        }
        Action ended = walker.ended();
        if (ended != null && ended.status() == Action.Status.FAILED) fail(ended.reason(), ended.detail());
        else if (!walker.walking()) walker.start(Goal.near(gate.cell(), NEAR));
    }

    /** The remembered portal's cells as they are, lit anew a step beside perhaps. */
    private Set<Cell> standing(Gates.Side side) {
        Set<Cell> cells = PortalFrame.joined(gate.cell(), side.world()::state);
        if (!cells.isEmpty()) return cells;
        int near = (int) PortalBook.SAME;
        var found = side.scan().find(new WorldScan.Query(Set.of(PortalFrame.PORTAL), gate.cell(), near, near, near, 1));
        return found.isEmpty() ? Set.of() : PortalFrame.joined(found.getFirst().cell(), side.world()::state);
    }

    private void enter(long tick, String here, Cell goal) {
        Action ended = walker.ended();
        if (ended == null && walker.walking()) return;
        if (ended != null && ended.status() == Action.Status.FAILED) {
            fail(ended.reason(), ended.detail());
            return;
        }
        if (ended == null) {  // the walk was taken from it
            stage = Stage.APPROACH;
            approach(here, goal);
            return;
        }
        stage = Stage.WAIT;
        since = tick;
    }

    private void await(long tick, String here, Cell goal) {
        if (!portal.contains(walker.body().pose().cell())) {  // pushed out of it
            stage = Stage.APPROACH;
            approach(here, goal);
            return;
        }
        if (tick - since < WAIT_TICKS) return;
        if (again) {
            fail("portal_did_nothing", "I stood in the portal and it did not take me");
            return;
        }
        // One it has just come out of takes it only after it has been out.
        again = true;
        stepAside(gates.sides().apply(from).world());
    }

    private void arrive(String here, long tick) {
        Cell feet = walker.body().pose().cell();
        WorldView world = gates.sides().apply(here).world();
        Set<Cell> out = PortalFrame.joined(feet, world::state);
        // One that died on the way and woke at home came through nothing.
        if (gate != null && !out.isEmpty() && (stage == Stage.WAIT || stage == Stage.ENTER)) gates.book().crossed(gate, new Gate(here, feet));
        walker.stop();
        reset();
        portal = out;
        stage = Stage.LAND;
        still = walker.body().pose();
        since = tick;
    }

    /** Set down in another world a body takes no order until it has stood still. */
    private boolean landed(String here, long tick) {
        Pose now = walker.body().pose();
        if (now.x() != still.x() || now.y() != still.y() || now.z() != still.z()) {
            still = now;
            since = tick;
        }
        if (tick - since < LAND_TICKS) return false;
        stage = Stage.IDLE;
        if (!portal.isEmpty()) stepAside(gates.sides().apply(here).world());
        since = tick;
        return true;
    }

    /** Out of the portal: it takes nobody back who stays in it, but the next one through needs the room. */
    private void stepAside(WorldView world) {
        var spots = new TreeSet<Cell>();
        for (Cell sill : sills(portal, world)) {
            for (int x = -ASIDE; x <= ASIDE; x++) for (int y = -1; y <= 1; y++) for (int z = -ASIDE; z <= ASIDE; z++) {
                Cell c = sill.offset(x, y, z);
                if (free(world, c) && free(world, c.offset(0, 1, 0)) && ground(world, c.offset(0, -1, 0))) spots.add(c);
            }
        }
        stage = spots.isEmpty() ? Stage.COOL : Stage.OUT;
        if (!spots.isEmpty()) walker.start(new Goal.StandOn(spots), rules);
    }

    private static boolean free(WorldView world, Cell c) {
        String state = world.state(c);
        return state != null && BlockState.isAir(state);
    }

    private static boolean ground(WorldView world, Cell c) {
        String state = world.state(c);
        if (state == null || BlockState.isAir(state)) return false;
        String name = BlockState.name(state);
        return !name.equals("minecraft:lava") && !name.equals("minecraft:water") && !name.equals("minecraft:magma_block") && !name.equals(PortalFrame.PORTAL);
    }

    /** Still stepping out of a portal's way, or waiting to go in again. */
    private boolean aside(long tick) {
        if (stage == Stage.OUT) {
            if (walker.ended() == null && walker.walking()) return true;
            stage = Stage.COOL;
            since = tick;
        }
        if (again) {
            if (tick - since < COOL_TICKS) return true;
            stage = Stage.APPROACH;
            return false;
        }
        stage = Stage.IDLE;
        return false;
    }
}
