package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.companion.PortalBook.Gate;
import com.vulpine.mcb.core.job.DelegatingRoute;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.tend.PortalLinks;
import com.vulpine.mcb.core.tend.PortalSpot;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * One body builds a nether portal and lights it. Payload: {@code at} ({@code {pos: [x, y, z]}} or {@code {place: name}}, with a
 * {@code dimension} for a position; beside the body without it) and {@code to}, the same: where one is to come out.
 *
 * <ul>
 * <li>Without {@code to} it is done when the portal is lit; the game makes the other end when somebody goes through.
 * <li>{@code to} in the other dimension: the body goes through, and where the game's own end is not beside it, builds one that the two
 * lead to and from ({@link PortalLinks}). The one the game made on the way is taken down when it is nearer; one that stood there before is not.
 * <li>{@code to} in the same dimension (the top of a tower): a portal at both, and in the other dimension two that lead to one each. A
 * way is through one, a few steps to the second and through that.
 * </ul>
 *
 * A portal that already stands at a place is used. The body goes through the last one itself to see that it leads where it should.
 */
public final class PortalJob implements Job {
    public static final String KIND = "portal";
    static final String OBSIDIAN = "minecraft:obsidian", LIGHTER = "minecraft:flint_and_steel";
    private static final Set<String> PICKAXES = Set.of("minecraft:diamond_pickaxe", "minecraft:netherite_pickaxe");
    /** Blocks nobody misses, that stay where they are put. */
    private static final List<String> PLAIN = List.of("minecraft:cobblestone", "minecraft:cobbled_deepslate", "minecraft:netherrack", "minecraft:dirt",
        "minecraft:stone", "minecraft:deepslate", "minecraft:andesite", "minecraft:diorite", "minecraft:granite", "minecraft:tuff", "minecraft:basalt",
        "minecraft:blackstone", "minecraft:end_stone");
    /** How far from where it was asked for a portal may stand, on the level and up or down. */
    private static final int REACH = 8, HEIGHT = 6;
    /** The same for the second one in the other dimension, which has to be some way from the first. */
    private static final int FAR_REACH = 32, FAR_HEIGHT = 16;
    /** From this near a body looks for the spot, and builds. */
    private static final double NEAR = 5;
    /** Blocks to have over when it bridges to a place: the way there is seldom straight. */
    private static final int SPARE = 8;
    /** From this near it sees the frame it is to break. */
    private static final double BESIDE = 3;
    /** How far the game reaches for a portal in the nether, less the width of two portals. */
    private static final int LINK = 14;
    /** This far apart on the level, two portals of the overworld can always be told apart from the nether; the game reaches 128 blocks there. */
    private static final int APART = 23;
    /** The bedrock over the nether begins here: a portal stands under it, for nobody gets up on it. */
    private static final int ROOF = 123;
    /** Heights at which there is room for a portal in the nether: under the lower one is the lava sea. */
    private static final int LOW = 32, HIGH = 110;

    /** A place somebody named; the cell is null until it is looked up. */
    private record Wish(String place, String dimension, Cell cell) {}

    /** A lit portal and all its cells. */
    private record Portal(Gate gate, Set<Cell> cells) {
        String dimension() { return gate.dimension(); }
    }

    /** {@code INSTEAD}: takes the place of the one the game made on the way. */
    private enum End { NEAR, FAR, INSTEAD, SECOND }

    private enum Stage { PLAN, GO, STAND, BUILD, BACK, TAKE_DOWN, CROSS }

    private final String id;
    private final JobContext context;
    private final Players players;
    private final PlaceBook places;
    private final Gates gates;
    private Wish at;
    private Wish to;
    private Body body;
    private Walker walker;
    private WalkRules rules;
    private Journey journey;
    private DelegatingRoute route;

    private Stage stage = Stage.PLAN;
    private End building;
    private PortalSpot spot;
    /** Where to stand before it is built, one after the other, in any cell of each. */
    private final Deque<Set<Cell>> stands = new ArrayDeque<>();
    private Job build;
    private Abroad site;
    private final Map<End, Portal> portals = new LinkedHashMap<>();
    /** The other end of the first way through, and whether the game made it for this body. */
    private Portal first;
    private boolean ours;
    /** The body goes through this one, and where that should lead; null when that is not known. */
    private Portal through;
    private Portal should;
    private boolean checked, down;
    /** The guard has the body: it is not walked. A build under way hears of it itself. */
    private boolean suspended;
    private JobStatus status = JobStatus.RUNNING;
    private String reason = "", detail = "";

    PortalJob(JobRequest request, JobContext context, Players players, PlaceBook places, Gates gates) {
        this.id = request.id();
        this.context = context;
        this.players = players;
        this.places = places;
        this.gates = gates;
        if (request.payload().get("bodies") instanceof List<?> bodies && bodies.size() > 1) throw JobPayload.bad("bodies: one builds a portal");
        at = wish(request.payload(), "at");
        to = wish(request.payload(), "to");
    }

    public static JobFactory factory(Players players, PlaceBook places, Gates gates) {
        return (request, context) -> new PortalJob(request, context, players, places, gates);
    }

    private Wish wish(Map<String, Object> payload, String field) {
        if (payload.get(field) == null) return null;
        var asked = JobPayload.object(payload.get(field), field);
        if (asked.containsKey("pos") == asked.containsKey("place")) throw JobPayload.bad(field);
        if (asked.containsKey("place")) return new Wish(JobPayload.text(asked, "place"), null, null);
        String dimension = asked.containsKey("dimension") ? JobPayload.text(asked, "dimension") : context.dimension();
        if (!dimension.equals(Journey.OVERWORLD) && !dimension.equals(Journey.NETHER)) throw JobPayload.bad(field + ".dimension: no nether portal works there");
        return new Wish(null, dimension, JobPayload.cell(asked.get("pos"), field));
    }

    /** It carries what one portal takes. */
    static boolean able(Body body) {
        return body.inventory().count(OBSIDIAN) >= PortalSpot.OBSIDIAN_NEEDED && body.inventory().count(LIGHTER) > 0 && corner(body, 1) != null;
    }

    /** The block it can spare for a corner of each of so many frames: a plain one, or obsidian it has over; null when it has neither. */
    private static String corner(Body body, int frames) {
        if (body.creative()) return "minecraft:cobblestone";
        var inventory = body.inventory();
        for (String plain : PLAIN) if (inventory.count(plain) >= frames) return plain;
        for (String item : new TreeSet<>(inventory.counts().keySet())) if (item.endsWith("_planks") && inventory.count(item) >= frames) return item;
        return inventory.count(OBSIDIAN) >= frames * (PortalSpot.OBSIDIAN_NEEDED + 1) ? OBSIDIAN : null;
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }

    @Override
    public void join(Body joining) {
        if (body != null) return;
        body = joining;
        rules = Walker.rules(id, context, () -> here()).withPurpose(WalkPurpose.GOTO);
        walker = new Walker(body, rules);
        journey = new Journey(walker, rules, gates, players);
    }

    private String here() {
        return players.body(body.id()).map(Players.Player::dimension).orElse(context.dimension());
    }

    @Override
    public void leave(String bodyId) {
        if (body == null || !body.id().equals(bodyId) || status.terminal()) return;
        walker.stop();
        String why = "";
        if (build != null) {
            build.leave(bodyId);
            why = said(build);
        }
        end(JobStatus.FAILED, why.isEmpty() ? "no_bodies" : "build_failed", why.isEmpty() ? "nobody is left to build the portal" : "building the portal: " + why);
    }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, why, "stopped");
    }

    @Override
    public void suspend(String bodyId, String stop) {
        suspended = true;
        walker.forget();
    }

    @Override
    public void resume(String bodyId) {
        suspended = false;
    }

    @Override
    public Optional<Route> route(String bodyId) {
        if (route == null) {
            var own = new OwnRoute(this, bodyId);
            route = new DelegatingRoute(() -> build == null ? own : build.route(bodyId).orElse(own));
        }
        return Optional.of(route);
    }

    @Override public boolean feeds(String bodyId) { return build != null && build.feeds(bodyId); }
    @Override public boolean owns(Cell cell) { return build != null && site.dimension().equals(context.dimension()) && build.owns(cell); }
    @Override public long cellsVersion() { return build == null ? 0 : build.cellsVersion(); }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        if (body == null) {
            end(JobStatus.FAILED, "no_bodies", "nobody is there to build the portal");
            return;
        }
        if (suspended) return;
        if (stage == Stage.PLAN) plan();
        if (status.terminal()) return;
        switch (stage) {
            case GO -> go(tick);
            case BUILD, TAKE_DOWN -> built(tick);
            case STAND -> stand(tick);
            case BACK -> back(tick);
            case CROSS -> cross(tick);
            case PLAN -> { }
        }
        if (build == null) walker.clock(tick);
    }

    // ---- what comes next

    private boolean here(Wish one, Wish other) {
        return one.dimension().equals(other.dimension());
    }

    private void plan() {
        if (portals.isEmpty() && !looked()) return;
        Portal near = portals.get(End.NEAR), far = portals.get(End.FAR), second = portals.get(End.SECOND);
        if (near == null) head(End.NEAR);
        else if (to == null) done("lit at " + text(near));
        else if (here(at, to) && far == null) head(End.FAR);
        else if (first == null) through(here(at, to) ? far : near, null);
        else if (portals.containsKey(End.INSTEAD) && !down) {
            first = portals.remove(End.INSTEAD);
            ours = false;
            plan();
        } else if (second == null && !portals.containsKey(End.INSTEAD) && !here(at, to) && beside(first.gate().cell(), to.cell()) && leads(first, near, overOr(near))) {
            done(text(near) + " leads to " + text(first) + " and back");
        } else if (second == null && !down && here(at, to) && !leads(first, near, overOr(near)) && !leads(first, far, overOr(near))) {
            if (!ours) fail("portal_in_the_way", text(first) + " stood there before, and leads to neither of the two");
            else if (!replace()) fail("short_of_materials", text(first) + ", which the game made, leads to neither of the two; another in its place takes "
                + PortalSpot.OBSIDIAN_NEEDED + " obsidian more and a diamond pickaxe");
        } else if (second == null && !down) head(End.SECOND);
        else if (down) {
            stage = Stage.BACK;
            walker.stop();
        } else if (!checked) through(second, here(at, to) ? missing() : near);
        else if (here(at, to)) {
            Portal other = missing() == near ? far : near;
            done("in " + Journey.named(first.dimension()) + ", " + text(second) + " leads to " + text(missing()) + " and " + text(first) + " to " + text(other));
        } else done(text(near) + " leads to " + text(second) + " and back");
    }

    /** The places are found, and what was asked for can be done; false ends the job. */
    private boolean looked() {
        at = at == null ? new Wish(null, here(), body.pose().cell()) : find(at);
        if (at != null && to != null) to = find(to);
        if (status.terminal()) return false;
        if (!at.dimension().equals(Journey.OVERWORLD) && !at.dimension().equals(Journey.NETHER)) {
            return fail("no_way_to_dimension", "a nether portal does not work in " + Journey.named(at.dimension()));
        }
        if (to == null) return true;
        if (here(at, to)) {
            if (!at.dimension().equals(Journey.OVERWORLD)) return fail("too_far_to_link", "in the nether it is shorter to walk");
            if (!apart(at.cell(), to.cell())) {
                return fail("too_far_to_link", "the nether is too low to tell " + where(at.cell()) + " from " + where(to.cell()) + ": they have to be " + APART + " blocks apart on the level");
            }
        } else {
            boolean down = to.dimension().equals(Journey.NETHER);
            Cell above = down ? at.cell() : to.cell(), below = down ? to.cell() : at.cell();
            Cell over = PortalLinks.target(true, above.x(), above.y(), above.z());
            if (Math.abs(over.x() - below.x()) > LINK + REACH || Math.abs(over.z() - below.z()) > LINK + REACH) {
                Cell right = PortalLinks.target(!down, to.cell().x(), at.cell().y(), to.cell().z());
                return fail("too_far_to_link", "from " + where(at.cell()) + " the game does not reach " + where(to.cell()) + " in " + Journey.named(to.dimension())
                    + "; for that the portal has to stand near " + right.x() + " " + right.z());
            }
        }
        int frames = here(at, to) ? 3 : 2, needed = frames * PortalSpot.OBSIDIAN_NEEDED, carried = body.inventory().count(OBSIDIAN);
        boolean lighter = body.inventory().count(LIGHTER) > 0;
        if (body.creative()) return true;
        if (carried >= needed && lighter) {
            return corner(body, frames) != null || fail("short_of_materials", "each frame takes a block for its corner, besides the obsidian: " + frames + " cobblestone would do");
        }
        return fail("short_of_materials", "a portal at both ends takes " + needed + " obsidian and a flint and steel; I carry " + carried + " obsidian and "
            + (lighter ? "a" : "no") + " flint and steel");
    }

    private Wish find(Wish wish) {
        if (wish.place() == null) return wish;
        var known = places.findAnywhere(body.id(), context.dimension(), wish.place());
        if (known != null) return new Wish(wish.place(), known.dimension(), known.cell());
        fail("unknown_place", places.unknown(body.id(), context.dimension(), wish.place()));
        return null;
    }

    /** From somewhere in the nether the one is nearer than the other, and from somewhere else the other. */
    private static boolean apart(Cell a, Cell b) {
        if (Math.abs(a.x() - b.x()) >= APART || Math.abs(a.z() - b.z()) >= APART) return true;
        double middle = (a.y() + b.y()) / 2.0;
        return Math.abs(a.y() - b.y()) >= APART && middle > LOW && middle < HIGH;
    }

    // ---- which leads where

    /** The portals known in the dimension of {@code one}, that one first. */
    private List<Set<Cell>> overOr(Portal one) {
        var out = new ArrayList<Set<Cell>>(List.of(one.cells()));
        var known = new ArrayList<Gate>(List.of(one.gate()));
        for (Portal p : portals.values()) add(p, one.dimension(), known, out);
        if (first != null) add(first, one.dimension(), known, out);
        String other = one.dimension().equals(Journey.NETHER) ? Journey.OVERWORLD : Journey.NETHER;
        for (var link : gates.book().from(one.dimension(), other)) add(portal(link.from()), one.dimension(), known, out);
        return out;
    }

    private static void add(Portal p, String dimension, List<Gate> known, List<Set<Cell>> out) {
        if (!p.dimension().equals(dimension) || known.stream().anyMatch(g -> g.same(p.gate()))) return;
        known.add(p.gate());
        out.add(p.cells());
    }

    /** As it stands; one out of sight is taken to be of the usual size. */
    private Portal portal(Gate gate) {
        var cells = PortalFrame.joined(gate.cell(), gates.sides().apply(gate.dimension()).world()::state);
        return new Portal(gate, cells.isEmpty() ? new PortalSpot(gate.cell(), "x").inside() : cells);
    }

    private static boolean leads(Portal from, Portal to, List<Set<Cell>> there) {
        return PortalLinks.leads(from.cells(), from.dimension().equals(Journey.OVERWORLD), to.cells(), there);
    }

    /** Of the two ends in one world, the one the first portal of the other does not lead to. */
    private Portal missing() {
        Portal near = portals.get(End.NEAR), far = portals.get(End.FAR);
        return leads(first, far, overOr(near)) ? near : far;
    }

    /** What a portal there has to lead to, and from; {@code but} is taken for gone. */
    private Predicate<Set<Cell>> links(Portal but) {
        Portal near = portals.get(End.NEAR), far = portals.get(End.FAR);
        if (building == End.NEAR) return cells -> true;
        if (building == End.FAR) return cells -> apart(near.gate().cell(), new TreeSet<>(cells).first());
        var above = overOr(near);
        var here = overOr(first);
        if (but != null) here.remove(but.cells());
        boolean down = near.dimension().equals(Journey.OVERWORLD);
        if (building == End.INSTEAD) {
            here.remove(first.cells());
            return cells -> {
                var all = new ArrayList<>(here);
                all.add(cells);
                return PortalLinks.leads(cells, !down, near.cells(), above) && PortalLinks.leads(near.cells(), down, cells, all);
            };
        }
        Portal wanted = far == null ? near : missing();
        return cells -> {
            if (!PortalLinks.leads(cells, !down, wanted.cells(), above)) return false;
            var all = new ArrayList<>(here);
            all.add(cells);
            if (far == null) return PortalLinks.leads(near.cells(), down, cells, all);
            // from both ends one gets to one of the two, and need not have the game make a third
            for (Portal end : List.of(near, far)) {
                if (!PortalLinks.leads(end.cells(), down, first.cells(), all) && !PortalLinks.leads(end.cells(), down, cells, all)) return false;
            }
            return true;
        };
    }

    // ---- building one

    private Wish place(End end) {
        return switch (end) {
            case NEAR -> at;
            case FAR -> to;
            case INSTEAD -> {
                Cell c = portals.get(End.NEAR).gate().cell(), over = PortalLinks.target(true, c.x(), c.y(), c.z());
                yield new Wish(null, first.dimension(), new Cell(over.x(), first.gate().cell().y(), over.z()));
            }
            case SECOND -> here(at, to) ? new Wish(null, first.dimension(), first.gate().cell()) : to;
        };
    }

    private void head(End end) {
        building = end;
        spot = null;
        stage = Stage.GO;
        walker.stop();
    }

    private void go(long tick) {
        Wish place = place(building);
        if (there(tick, place.dimension(), place.cell(), NEAR)) choose();
    }

    /** The body is that near the cell; until then it is on its way, or this job has failed over it. */
    private boolean there(long tick, String dimension, Cell cell, double near) {
        if (journey.tick(tick, dimension, cell, null)) {
            if (!journey.reason().isEmpty()) fail(journey.reason(), journey.detail());
            return false;
        }
        Goal.Near goal = Goal.near(cell, near);
        Action ended = walker.ended();
        if (ended != null && ended.status() == Action.Status.FAILED) return fail(ended.reason(), ended.detail());
        if (walker.walking()) return false;
        if (ended != null || Walker.inside(goal, body.pose())) return true;
        walker.start(goal);
        return false;
    }

    private void choose() {
        Wish place = place(building);
        Gates.Side side = gates.sides().apply(place.dimension());
        boolean second = building == End.SECOND && here(at, to), wide = second || building == End.INSTEAD;
        int reach = second ? FAR_REACH : REACH, height = wide ? FAR_HEIGHT : HEIGHT;
        var links = links(null);
        Portal standing = standing(side, place, reach, links);
        if (standing != null) {
            portals.put(building, standing);
            stage = Stage.PLAN;
            return;
        }
        if (!body.creative() && !able(body)) {
            fail("short_of_materials", "a portal takes " + PortalSpot.OBSIDIAN_NEEDED + " obsidian, a block for a corner and a flint and steel");
            return;
        }
        stands.clear();
        spot = best(side.world(), place, reach, height, links, false);
        if (spot == null && wide) {
            // between a first portal and where the other end is there may be no more than a few blocks that will do, and a cave there
            spot = best(side.world(), place, reach, height, links, true);
            if (spot != null) {
                over(side.world());
                return;
            }
        }
        if (spot == null && second && ours && replace()) return;
        if (spot == null && building == End.SECOND && !here(at, to)) {
            // the game's own end is the nearer one
            spot = best(side.world(), place, reach, height, links(first), false);
            if (spot != null) {
                String why = !ours ? "stood there before" : breaks() ? null : "takes a diamond pickaxe to break";
                if (why != null) {
                    fail("portal_in_the_way", "the portal at " + where(first.gate().cell()) + " is nearer and " + why);
                    return;
                }
                down = true;
            }
        }
        if (spot != null) {
            // from there it is dug out of the rock too, where from a few steps off nothing is to be seen of it
            stands.add(spot.fronts(side.world()::state));
            walker.stop();
            stage = Stage.STAND;
        } else fail("no_spot", "there is no place for a portal within " + reach + " blocks of " + where(place.cell()) + (building == End.NEAR ? "" : " that leads where it should"));
    }

    private boolean breaks() {
        return body.creative() || PICKAXES.stream().anyMatch(p -> body.inventory().count(p) > 0);
    }

    /**
     * The game put its end so far aside of where it leads from that no second one can stand anywhere: one right there takes
     * its place. False when the body has not got what that takes, or no place for it.
     */
    private boolean replace() {
        if (!body.creative() && body.inventory().count(OBSIDIAN) < 2 * PortalSpot.OBSIDIAN_NEEDED || !breaks()) return false;
        building = End.INSTEAD;
        down = true;
        choose();
        return true;
    }

    /** Its floor comes first, which the body's walk lays as it lays a bridge to it. */
    private void over(WorldView world) {
        Cell feet = body.pose().cell();
        int takes = spot.lays(world::state) + (int) Math.ceil(PortalBook.apart(feet, spot.sill())) + SPARE;
        int has = PLAIN.stream().mapToInt(body.inventory()::count).sum();
        if (!body.creative() && has < takes) {
            fail("short_of_materials", "the portal has to stand at " + where(spot.sill()) + ", over nothing: the bridge there and its floor take "
                + takes + " cobblestone or the like, and I carry " + has);
            return;
        }
        spot.floor().stream().map(c -> c.offset(0, 1, 0)).sorted(Comparator.comparingLong(feet::distanceSquared)).forEach(c -> stands.add(PortalSpot.feet(c, world::state)));
        walker.stop();
        stage = Stage.STAND;
    }

    /** To each of the {@link #stands}, and then the frame goes up. */
    private void stand(long tick) {
        if (journey.tick(tick, place(building).dimension(), spot.sill(), null)) {
            if (!journey.reason().isEmpty()) fail(journey.reason(), journey.detail());
            return;
        }
        Action ended = walker.ended();
        if (ended != null && ended.status() == Action.Status.FAILED) {
            fail(ended.reason(), "to where the portal goes: " + ended.detail());
            return;
        }
        if (walker.walking()) return;
        if (ended != null) stands.poll();
        boolean rock = spot.cornered(gates.sides().apply(here()).world()::state);
        if (stands.isEmpty()) raise(spot.drawing(rock ? null : corner(body, 1)), spot.origin(), Stage.BUILD);
        else walker.start(new Goal.StandOn(new TreeSet<>(stands.peek())), rules);
    }

    private Portal standing(Gates.Side side, Wish place, int reach, Predicate<Set<Cell>> links) {
        for (Cell sill : Journey.lit(side, place.cell(), reach)) {
            var found = new Portal(new Gate(place.dimension(), sill), PortalFrame.joined(sill, side.world()::state));
            boolean taken = portals.values().stream().anyMatch(p -> p.gate().same(found.gate())) || first != null && first.gate().same(found.gate());
            if (!taken && links.test(found.cells())) return found;
        }
        return null;
    }

    /** The nearest place with the least to dig, or {@code over} nothing the one with the least to lay. */
    private PortalSpot best(WorldView world, Wish place, int reach, int height, Predicate<Set<Cell>> links, boolean over) {
        PortalSpot best = null;
        double least = Double.MAX_VALUE;
        var known = new ArrayList<Portal>(portals.values());
        if (first != null && !down) known.add(first);
        known.removeIf(p -> !p.dimension().equals(place.dimension()));
        for (int x = -reach; x <= reach; x++) for (int z = -reach; z <= reach; z++) for (int y = -height; y <= height; y++) {
            double far = Math.sqrt(x * x + y * y + z * z);
            if (far >= least) continue;
            for (String axis : List.of("x", "z")) {
                var one = new PortalSpot(place.cell().offset(x, y, z), axis);
                if (place.dimension().equals(Journey.NETHER) && (one.corner().y() >= ROOF || one.sill().y() < Math.min(LOW, place.cell().y()))) continue;
                int digs = over ? one.lays(world::state) : one.digs(world::state);
                double cost = far + digs / 2.0;
                if (digs < 0 || cost >= least || known.stream().anyMatch(p -> close(p.cells(), one.inside())) || !links.test(one.inside()) || others(one, place.dimension())) continue;
                best = one;
                least = cost;
            }
        }
        return best;
    }

    /** So near each other that one is taken for the other ({@link PortalBook#SAME}). */
    private static boolean close(Set<Cell> a, Set<Cell> b) {
        return a.stream().anyMatch(x -> b.stream().anyMatch(y -> PortalBook.apart(x, y) <= PortalBook.SAME));
    }

    private boolean others(PortalSpot one, String dimension) {
        return one.border().stream().anyMatch(c -> context.hub().ownedByOther(id, dimension, c));
    }

    private void raise(Map<String, Object> drawing, Cell origin, Stage as) {
        stage = as;
        walker.stop();
        site = new Abroad(context, gates.yard().worlds().apply(here()));
        try {
            build = gates.yard().builds().create(new JobRequest(id, "build", Map.of("bodies", List.of(body.id()), "template", drawing,
                "origin", JobPayload.cellList(origin), "margin", 0, "phase", "set_in")), site);
            build.join(body);
        } catch (IllegalArgumentException refused) {
            fail("build_failed", refused.getMessage());
        }
    }

    private void built(long tick) {
        build.tick(tick);
        if (status.terminal() || !build.status().terminal()) return;  // it may have lost its body, and this job with it
        if (build.status() != JobStatus.DONE) {
            fail("build_failed", (stage == Stage.BUILD ? "building the portal: " : "breaking the portal the game made: ") + said(build));
            return;
        }
        build.leave(body.id());
        build = null;
        site.close();
        if (stage == Stage.TAKE_DOWN) {
            down = false;
            gates.book().forget(first.gate());
        } else {
            var cells = PortalFrame.joined(spot.sill(), gates.sides().apply(here()).world()::state);
            if (cells.isEmpty()) {
                fail("not_lit", "the frame at " + where(spot.sill()) + " stands, but no portal is lit in it");
                return;
            }
            portals.put(building, new Portal(new Gate(here(), spot.sill()), cells));
        }
        stage = Stage.PLAN;
    }

    /** To the portal the game made: it may be a climb from the one that takes its place. */
    private void back(long tick) {
        if (there(tick, first.dimension(), first.gate().cell(), BESIDE)) takeDown();
    }

    /** One block of its frame is enough. */
    private void takeDown() {
        var world = gates.sides().apply(first.dimension()).world();
        Cell sill = first.gate().cell();
        Cell frame = PortalFrame.kept(first.cells(), world::state).stream().filter(c -> !first.cells().contains(c) && c.y() >= sill.y())
            .min(Comparator.<Cell>comparingInt(Cell::y).thenComparing(c -> c)).orElse(null);
        if (frame == null) {
            down = false;  // it has gone out by itself
            stage = Stage.PLAN;
            return;
        }
        raise(PortalSpot.nothing(), frame, Stage.TAKE_DOWN);
    }

    private static String said(Job build) {
        var state = build.snapshot();
        for (String key : List.of("stall_reason", "stop")) if (state.get(key) instanceof String why && !why.isEmpty()) return why + left(state);
        return build.status() == JobStatus.RUNNING ? "" : "it ended " + build.status().name().toLowerCase(java.util.Locale.ROOT);
    }

    /** The first cell it set aside and what kept it from it. */
    private static String left(Map<String, Object> build) {
        if (!(build.get("deferred") instanceof List<?> cells) || cells.isEmpty() || !(cells.getFirst() instanceof Map<?, ?> cell)) return "";
        return " at " + cell.get("cell") + ": " + cell.get("reason") + (cell.get("refusals") == null ? "" : " " + cell.get("refusals"));
    }

    // ---- going through

    private void through(Portal portal, Portal leadsTo) {
        through = portal;
        should = leadsTo;
        stage = Stage.CROSS;
        if (first == null) {
            Cell c = portal.gate().cell();
            boolean down = portal.dimension().equals(Journey.OVERWORLD);
            // what the game finds there it did not make for this body
            ours = gates.yard().standing().near(across(portal.dimension()), PortalLinks.target(down, c.x(), c.y(), c.z()), LINK + REACH).isEmpty();
        }
        journey.through(portal.gate());
    }

    private static String across(String dimension) {
        return dimension.equals(Journey.NETHER) ? Journey.OVERWORLD : Journey.NETHER;
    }

    private void cross(long tick) {
        String there = across(through.dimension());
        if (journey.tick(tick, there, null, null)) {
            if (!journey.reason().isEmpty()) fail(journey.reason(), journey.detail());
            return;
        }
        Gate out = gates.book().from(through.dimension(), there).stream().filter(l -> l.seen() && l.from().same(through.gate())).map(PortalBook.Link::to).findFirst().orElse(null);
        if (out == null) {
            fail("lost_on_the_way", "I did not come out of a portal in " + Journey.named(there));
            return;
        }
        if (first == null) first = portal(out);
        else {
            checked = true;
            if (!out.same(should.gate()) && !should.cells().contains(out.cell())) {
                fail("leads_elsewhere", text(through) + " leads to " + where(out.cell()) + " and not to " + text(should));
                return;
            }
        }
        stage = Stage.PLAN;
    }

    // ---- the end, and what is told

    /** Where it was asked for, on that floor. */
    private static boolean beside(Cell a, Cell b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z()) <= REACH && Math.abs(a.y() - b.y()) <= HEIGHT;
    }

    private static String where(Cell c) {
        return c.x() + " " + c.y() + " " + c.z();
    }

    private static String text(Portal p) {
        return "the portal at " + where(p.gate().cell());
    }

    private void done(String text) {
        end(JobStatus.DONE, "", text);
    }

    private boolean fail(String why, String text) {
        end(JobStatus.FAILED, why, text);
        return false;
    }

    private void end(JobStatus how, String why, String text) {
        if (status.terminal()) return;
        status = how;
        reason = why;
        detail = text;
        if (walker != null) walker.stop();
        if (build != null && !build.status().terminal()) build.cancel(why);
        if (site != null) site.close();
    }

    private String stage() {
        if (status.terminal()) return status == JobStatus.DONE ? "done" : "ended";
        return switch (stage) {
            case PLAN, GO -> "walking";
            case STAND, BUILD -> "building";
            case BACK, TAKE_DOWN -> "breaking";
            case CROSS -> "crossing";
        };
    }

    private String doing() {
        if (status.terminal()) return detail;
        if (stage == Stage.CROSS) return "through " + text(through);
        if (stage == Stage.BACK || stage == Stage.TAKE_DOWN) return "taking down " + text(first);
        if (spot != null) return "a portal at " + where(spot.sill());
        return "looking for a place for a portal";
    }

    @Override
    public Map<String, Object> snapshot() {
        var out = new LinkedHashMap<String, Object>();
        out.put("stage", stage());
        out.put("detail", doing());
        out.put("reason", reason);
        var all = new ArrayList<Map<String, Object>>();
        portals.values().forEach(p -> all.add(told(p)));
        if (first != null && portals.values().stream().noneMatch(p -> p.gate().same(first.gate()))) all.add(told(first));
        out.put("portals", all);
        if (build != null) out.put("build", build.snapshot());
        long idle = walker == null || build != null ? 0 : walker.idle();
        out.put("idle_ticks", idle);
        out.put("stalled", idle >= Walker.STALL_TICKS);
        if (body != null) out.put("bodies", Map.of(body.id(), Map.of("status", stage(), "reason", reason, "end_pose", Walker.at(body.pose()))));
        return out;
    }

    private static Map<String, Object> told(Portal p) {
        return Map.of("dimension", p.dimension(), "pos", JobPayload.cellList(p.gate().cell()));
    }
}
