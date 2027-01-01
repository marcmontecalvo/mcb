package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.order.Fallback;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** What a body decides about scaffolding plans: to make one, to go for its blocks, to let it go, to climb out by one. */
final class ScaffoldMoves {
    /** Steps to the next work from which on a tower close by comes first: about what one of six blocks takes to put up and climb. */
    static final int LONG_WALK = 48;

    /**
     * Cells one decision on a wide site looks for a tower for. Each takes searches of the ways on to it, and with the 390 cells a
     * floor of the live tower had set aside one decision held the server for 44 seconds (December 30). The next
     * decision goes on with those whose last look is longest ago: what is settled is forgotten with every block that changes.
     */
    static final int LOOKS = 4;

    private ScaffoldMoves() {}

    /**
     * A marooned body holds a plan whose next cell it cannot reach: it lets go of it, so that a body which can
     * (or this one, once it is out) makes the plan anew. Held, it kept every other body from the cells it serves.
     */
    static boolean leavePlan(Crew.Work work, Scout.Search look) {
        Crew crew = look.crew;
        ScaffoldPlans.Plan own = crew.scaffolding.of(look.self);
        if (own == null || own.out()) return false;
        if (work.pool().tasks().stream().filter(t -> own.cells().contains(t.cell())).allMatch(look::reaches)) return false;
        crew.scaffolding.drop(look.self);
        for (Cell c : own.cells()) crew.claims().release(ClaimKey.cell(c), look.self);
        return true;
    }

    /** The marooned body puts up the scaffolding it can leave from the top of; false when it cannot (or already does). */
    static boolean climbOut(Crew crew, String self, Cell feet, Inventory inv, long tick) {
        ScaffoldPlans.Plan now = crew.scaffolding.of(self);
        if (now != null && now.out()) return false;
        if (!crew.waysOut.columnWorthLooking(feet, tick)) return false;
        List<Cell> column = new Egress(crew).climb(feet);
        if (column.isEmpty()) crew.waysOut.noColumn(feet, tick);
        if (column.isEmpty() || inv.count(ScaffoldPlans.ITEM) < column.size()) return false;
        if (now != null) crew.scaffolding.drop(self); // a plan it can only carry out once it is out
        return Scaffolder.register(crew, ScaffoldPlans.Plan.out(self, column), tick);
    }

    /**
     * Nothing is doable and the only thing set aside is cells no stance reaches: a temporary block gives a cell the
     * face it lacks, scaffolding puts a stance there. The nearest such cell that no plan serves gets it (Python's
     * {@code _tower}, which also ran only when every other action was gone), so a body never builds
     * scaffolding for a cell that the next floor would have made reachable anyway.
     */
    static Scout.Move plan(Scout.Search look, Inventory inv) {
        return plan(look, inv, false);
    }

    /**
     * {@link #plan(Scout.Search, Inventory)}, or with {@code early} before the body's errands for stock: then only the
     * cells that a body of the crew carries what it takes for are served (a tower for a cell nobody can fill yet
     * would stand idle), and no opening is made. A body that holds the scaffolding puts the tower up when the
     * cells it is for are found, not when its own errand to a chest is over: the one they wait for would sit
     * out the whole trip, and the deferral lapse after it, with nothing to do (Python's {@code _tower} asked the
     * body for its own items and never waited on a teammate).
     */
    static Scout.Move plan(Scout.Search look, Inventory inv, boolean early) {
        return plan(look, inv, early, Double.MAX_VALUE);
    }

    /**
     * The other work is {@code walk} steps away: a tower for a cell that this body has the block for, and that is less
     * than half as far, comes before it. On a wide site there is always one more cell to walk to at the other end, so a
     * body that puts up a tower only when it has nothing to walk to walked 160 blocks for each of them and past the wall
     * the roof waited for.
     */
    static Scout.Move beforeWalk(Scout.Search look, Inventory inv, double walk) {
        return look.marooned || walk < LONG_WALK ? null : plan(look, inv, true, walk / 2);
    }

    /** A walk shorter than this comes before a step out over the edge of a floor. */
    private static final double SHORT_WALK = 10;
    /** A walk for no more blocks than this comes after a step out near by that lets twice as many in. */
    private static final int FEW = 3;

    /** On a wide site the step out over an edge nearer than the other work, {@code walk} steps away; null when there is none. */
    static Scout.Move ledge(Scout.Search look, Inventory inv, double walk, int blocks) {
        // from under a floor two storeys high a body gets one block of it in, from its edge a row
        if (blocks <= FEW && look.crew.wide() && !look.marooned && !look.crew.abandoned()) {
            List<BuildTask> near = look.crew.work(look.tick).pool().tasks().stream().filter(t -> Scout.flat(look.feet, t.cell()) <= SHORT_WALK).toList();
            Scout.Move out = look.crew.ledges.make(look.self, look.feet, near, inv, SHORT_WALK, 2 * FEW, look.tick);
            if (out != null) return out;
        }
        if (!look.crew.wide() || look.marooned || look.crew.abandoned() || walk < SHORT_WALK) return null;
        return look.crew.ledges.make(look.self, look.feet, look.crew.stanceless(look.tick), inv, walk / 2, look.tick);
    }

    /** So far along a glass front a body goes for the next pane: there are more of them where it is, and one block where the other work is. */
    private static final double FRONT = 64;

    /**
     * On a wide site a block behind glass, at the outer side of it, comes before other work that is further off: the pane in the way is taken
     * out, and the next one a step on. Those cells were nobody's until nothing else was left, 3,400 of them on the tower, and ten bots climbed a
     * hundred blocks for each single block they could get at (live, December 31).
     */
    static boolean pane(Scout.Search look, Inventory inv, double walk) {
        Crew crew = look.crew;
        double within = Math.min(FRONT, walk);
        if (!crew.wide() || look.marooned || crew.abandoned() || within < SHORT_WALK) return false;
        List<BuildTask> lost = crew.stanceless(look.tick);
        // every block that goes in has those round it looked at again, and until then a bot right over a ceiling saw nothing to do there
        for (BuildTask t : crew.work(look.tick).pool().tasks()) if (t.kind() == BuildTask.Kind.PLACE && crew.deferrals.wasStanceless(t.cell())) lost.add(t);
        lost.removeIf(t -> t.kind() != BuildTask.Kind.PLACE || Trips.way(look.feet, t.cell()) > within || !LocalOrder.affordable(t, inv));
        lost.sort(Comparator.comparingDouble((BuildTask t) -> Trips.way(look.feet, t.cell())).thenComparing(BuildTask::cell));
        int looks = 0;
        for (BuildTask t : lost) {
            // of a ceiling under a floor only the row beside what stands goes in, and it is seldom the nearest: those that are out of the question are no look
            List<Openings.Cut> blocks = crew.openings.shutters(t, look.tick);
            if (blocks.isEmpty()) continue;
            if (looks++ >= LOOKS / 2) return false;
            if (crew.openings.onFoot(look.self, look.feet, t, blocks, look.tick)) return true;
        }
        return false;
    }

    private static Scout.Move plan(Scout.Search look, Inventory inv, boolean early, double within) {
        Crew crew = look.crew;
        String self = look.self;
        long tick = look.tick;
        if (crew.scaffolding.of(self) != null) return null;
        List<BuildTask> lost = crew.stanceless(tick);
        if (early) {
            List<Inventory> bags = crew.members().values().stream().map(b -> b.inventory()).toList(); // read once: there may be thousands of cells
            lost.removeIf(t -> bags.stream().noneMatch(bag -> LocalOrder.affordable(t, bag)));
        }
        if (within < Double.MAX_VALUE) lost.removeIf(t -> Scout.flat(look.feet, t.cell()) > within || !LocalOrder.affordable(t, inv));
        if (crew.wide()) lost.removeIf(t -> !comesFor(crew, self, look.feet, t.cell()));
        // a job that gave the house up raises only what takes its own temporary blocks down; on a wide site it closes the walls as well that it opened for that
        if (crew.abandoned() && !crew.wide()) lost.removeIf(t -> t.kind() != BuildTask.Kind.BREAK);
        lost.sort(Comparator.comparingLong((BuildTask t) -> crew.wide() ? crew.scaffolding.lookedAt(t.cell()) : 0)
            .thenComparingDouble(t -> Scout.flat(look.feet, t.cell())).thenComparing(BuildTask::cell));
        Scout.Move out = look.marooned || crew.abandoned() ? null : crew.ledges.make(self, look.feet, lost, inv, within, tick);
        if (out != null) return out;
        PropWork prop = new PropWork(crew);
        List<BuildTask> waiting = new ArrayList<>();
        int looks = 0;
        for (BuildTask t : lost) {
            if (crew.scaffolding.served(t.cell()) || crew.scaffolding.settled(t.cell(), self)) continue;
            // the floors of a wide site hang together: in its late clean-up what two found is so for the others
            if (crew.wide() && crew.abandoned() && !look.marooned && crew.scaffolding.settledBy(t.cell()) >= 2) continue;
            // a body shut in puts up only what it can begin from in there
            Predicate<Cell> mine = begins(look, t);
            boolean lacksFace = prop.lacksFace(t);
            // no tower helps where there is nothing to click: the cells it waits for have their turn first
            if (lacksFace && !prop.needed(t)) {
                waiting.add(t);
                continue;
            }
            if (crew.wide() && looks++ >= LOOKS) {
                if (early) return null;
                // each block a teammate sets makes all of them a new question: with hundreds there is no end to it, and what else there is to do has its turn too
                if (!look.marooned && crew.scaffolding.lookOn(self)) return new Scout.Planned();
                break;
            }
            crew.scaffolding.look(t.cell());
            boolean made = lacksFace ? prop.plan(self, t, inv, mine, tick) : Scaffolder.plan(crew, self, look.feet, t, inv, mine, look.marooned, tick);
            if (made) return new Scout.Planned();
        }
        if (!early) for (BuildTask t : waiting) if (prop.plan(self, t, inv, begins(look, t), tick)) return new Scout.Planned(); // none of those came
        if (!early && !look.marooned && forTheProp(look, inv)) return new Scout.Planned();
        if (!early && !look.marooned && !crew.scaffolding.reclaiming() && (takeBack(crew, tick) || fetch(look, inv))) return new Scout.Planned();
        if (early || look.marooned) return null;
        // an opening is a block put back: not for a house given up, but the scaffolds of a wide site come down before its last blocks are tried again
        if (crew.abandoned()) {
            if (!crew.wide() || crew.fallen.scaffoldsRound(look.feet, tick)) return null;
            return pane(look, inv, within) ? new Scout.Planned() : digIn(look, inv, lost, prop, Double.MAX_VALUE);
        }
        if (crew.phase() == Phase.SITE) {
            for (BuildTask t : lost) {
                Scout.Dig in = crew.scaffolding.served(t.cell()) ? null : crew.digIns.make(self, look.feet, t, tick);
                if (in != null) return in;
            }
            return null;
        }
        if (pane(look, inv, within)) return new Scout.Planned(); // no tower gets there: on foot as long as somebody can walk to it
        // a tower came down for the one it wants: it picks the pieces up, and does not open a wall or go for a teammate's blocks instead
        if (crew.wide() && !lost.isEmpty() && crew.fallen.scaffoldsRound(look.feet, tick)) return new Scout.Idle("waiting_for_scaffolds");
        // what nothing can be put up for may be shut in by what is already built
        for (BuildTask t : lost) {
            if (!crew.scaffolding.served(t.cell()) && !prop.needed(t) && crew.openings.make(self, look.feet, t, inv, tick)) {
                return new Scout.Planned();
            }
        }
        if (!crew.wide()) return digIn(look, inv, lost, prop, Double.MAX_VALUE);
        // near by first: with a pane somewhere on the site for everybody to walk to, nobody ever dug in, and the base kept its closed rooms (live, January 1)
        Scout.Dig near = digIn(look, inv, lost, prop, FRONT);
        if (near != null) return near;
        Scout.Walk there = toPane(look, inv);
        return there != null ? there : digIn(look, inv, lost, prop, Double.MAX_VALUE);
    }

    /** The last way: in through a few of its own blocks, to a cell no further than {@code within}. */
    private static Scout.Dig digIn(Scout.Search look, Inventory inv, List<BuildTask> lost, PropWork prop, double within) {
        Crew crew = look.crew;
        for (BuildTask t : lost) {
            if (within < Double.MAX_VALUE && Trips.way(look.feet, t.cell()) > within) continue;
            if (crew.scaffolding.served(t.cell()) || prop.lacksFace(t) || !LocalOrder.affordable(t, inv) || !crew.openings.quiet(t, look.tick)) continue;
            Scout.Dig in = crew.digIns.make(look.self, look.feet, t, look.tick);
            if (in != null) return in;
        }
        return null;
    }

    /** Blocks up, down and across from a stand to a block that is opened from there. */
    private static final int ARM = 4;

    /**
     * Nothing else is left for it, and somewhere on the site a block goes in behind one that comes out: it walks to a place it gets at that one
     * from, by the ways the crew knows. Each body looked round itself only, and the last fifty blocks of the tower, single ones on forty
     * floors, had nobody near them (live, December 31).
     */
    private static Scout.Walk toPane(Scout.Search look, Inventory inv) {
        Crew crew = look.crew;
        List<BuildTask> lost = crew.stanceless(look.tick);
        lost.removeIf(t -> t.kind() != BuildTask.Kind.PLACE || !LocalOrder.affordable(t, inv) || Trips.way(look.feet, t.cell()) <= FRONT
            || crew.openings.goneTo(t.cell(), look.tick));
        lost.sort(Comparator.comparingDouble((BuildTask t) -> Trips.way(look.feet, t.cell())).thenComparing(BuildTask::cell));
        java.util.Set<Cell> taken = crew.taken(look.self, look.tick);
        int looks = 0;
        for (BuildTask t : lost) {
            List<Openings.Cut> cuts = crew.openings.shutters(t, look.tick);
            if (cuts.isEmpty()) continue;
            if (looks++ >= LOOKS) return null;
            Cell best = null;
            int least = Integer.MAX_VALUE;
            boolean through = false;
            for (int y = t.cell().y() - ARM - 1; y <= t.cell().y() + ARM; y++) for (Cell c : crew.siteWalks.level(y)) {
                if (Math.abs(c.x() - t.cell().x()) > ARM + 1 || Math.abs(c.z() - t.cell().z()) > ARM + 1 || taken.contains(c)) continue;
                int walk = crew.siteWalks.walk(look.feet, c);
                if (walk < 0 || through && walk >= least) continue;
                boolean front = false, near = false;
                for (Openings.Cut cut : cuts) {
                    if (crew.reach().check(c, Openings.breaking(cut.lid() != null ? cut.lid() : cut.block())) != null) continue;
                    near = true;
                    front |= crew.reach().with(cut.out()).check(c, t) == null;
                }
                if (!near || through && !front) continue;
                if (front && !through) { // the first one that sees in through the gap: from the others a tower goes up there
                    through = true;
                } else if (walk >= least) continue;
                best = c;
                least = walk;
            }
            crew.openings.goTo(t.cell(), look.tick);
            if (best == null || best.equals(look.feet)) continue;
            return new Scout.Walk(Zones.zoneOf(crew.board.template(), best), new WorkReach.Spot(best, least, List.of()), List.of());
        }
        return null;
    }

    /** Blocks round a cell in which a stand to place in it is looked for. */
    private static final int ROUND = 4;

    /**
     * What is left hangs in the air, and the block it is to be put against goes where nobody stands: a tower goes up to a place
     * to put that one from. Of twelve amounts of scaffolding a big door stayed without its last wire with seven, unless the
     * body happened to be up there still.
     */
    private static boolean forTheProp(Scout.Search look, Inventory inv) {
        Crew crew = look.crew;
        Fallback f = crew.work(look.tick).plan().fallback();
        if (f == null || f.kind() != Fallback.Kind.SCAFFOLD || f.cell() == null || f.forCell() == null || crew.abandoned()
            || !crew.deferrals.stanceless(f.cell(), look.tick) || crew.scaffolding.settled(f.cell(), look.self)) return false;
        BuildTask prop = ScaffoldPlans.task(crew, ScaffoldPlans.Plan.reach(look.self, f.forCell(), List.of(f.cell())), f.cell());
        java.util.Set<Cell> stands = new java.util.TreeSet<>();
        for (int dx = -ROUND; dx <= ROUND; dx++) for (int dy = -ROUND; dy <= ROUND; dy++) for (int dz = -ROUND; dz <= ROUND; dz++) {
            Cell c = f.cell().offset(dx, dy, dz);
            if (crew.reach().check(c, prop) == null) stands.add(c);
        }
        List<Cell> cells = stands.isEmpty() ? List.of() : Scaffolder.beside(crew, look.feet, f.cell(), stands, look.tick);
        boolean made = false;
        if (!cells.isEmpty() && !cells.contains(f.cell())) {
            int need = cells.size() + 1;
            if (Scaffolder.obtainable(crew, inv, need)) {
                made = Scaffolder.register(crew, new ScaffoldPlans.Plan(look.self, f.forCell(), cells, ScaffoldPlans.Kind.REACH, ScaffoldPlans.ITEM), look.tick);
            } else if (Scaffolder.lyingAbout(crew, look.feet, look.tick) || crew.scaffolding.reclaiming()) {
                return false; // some of it lies about or is on its way down: that first
            } else made = crew.scaffolding.reclaim(crew, cells.getFirst(), f.forCell(), need - Scaffolder.inHand(crew, look.feet), look.tick);
        }
        if (!made) crew.scaffolding.settle(f.cell(), look.self);
        return made;
    }

    /** On a wide site nobody comes from another floor to put up a tower for a cell while a teammate is a floor nearer to its height, and is not busy with the boxes. */
    static boolean comesFor(Crew crew, String self, Cell feet, Cell cell) {
        int off = Math.abs(feet.y() - cell.y()) - Trips.FLOOR;
        return off <= 0 || crew.members().entrySet().stream()
            .noneMatch(m -> !m.getKey().equals(self) && Math.abs(m.getValue().pose().cell().y() - cell.y()) < off && !(crew.phase() == Phase.CLEANUP && crew.haul.carries(m.getValue())));
    }

    /** The cells a plan for {@code t} may begin with: any, or for a body that is shut in those it reaches from in there. */
    private static Predicate<Cell> begins(Scout.Search look, BuildTask t) {
        return c -> !look.marooned
            || look.reaches(ScaffoldPlans.task(look.crew, ScaffoldPlans.Plan.reach(look.self, t.cell(), List.of(c)), c));
    }

    /**
     * The build is short of something that fell where nobody gets to it, such as the block taken out for another that came
     * down on a ledge: a tower goes up beside it, as a player would, before the job goes looking for another one.
     */
    private static boolean fetch(Scout.Search look, Inventory inv) {
        Crew crew = look.crew;
        if (crew.abandoned()) return false;
        Map<String, Integer> shortOf = crew.work(look.tick).plan().shortfall();
        for (Drop drop : crew.fallen.beyond(look.tick)) {
            Cell at = drop.cell();
            if (!shortOf.containsKey(drop.item()) || crew.scaffolding.settled(at, look.self)) continue;
            List<Cell> cells = Scaffolder.beside(crew, look.feet, at, crew.fallen.within(drop), look.tick);
            boolean enough = !cells.isEmpty() && Scaffolder.obtainable(crew, inv, cells.size());
            if (enough && Scaffolder.register(crew, new ScaffoldPlans.Plan(look.self, at, cells, ScaffoldPlans.Kind.PICK, ScaffoldPlans.ITEM), look.tick)) return true;
            if (!enough && !cells.isEmpty()
                && crew.scaffolding.reclaim(crew, cells.getFirst(), at, cells.size() - Scaffolder.inHand(crew, look.feet), look.tick)) return true;
            crew.scaffolding.settle(at, look.self);
        }
        return false;
    }

    /** A cell with nothing to go against waits for a column beside it, and what that takes stands about idle: that comes down. */
    private static boolean takeBack(Crew crew, long tick) {
        Fallback f = crew.work(tick).plan().fallback();
        if (f == null || f.kind() != Fallback.Kind.NEED_SCAFFOLD_ITEM || f.cell() == null || crew.abandoned() || Scaffolder.lyingAbout(crew, f.cell(), tick)) return false;
        int lacking = f.column() - crew.stock().getOrDefault(ScaffoldPlans.ITEM, 0);
        return lacking > 0 && crew.scaffolding.reclaim(crew, f.cell(), f.forCell(), lacking, tick);
    }

    /**
     * A body whose plan needs more than it holds goes for it first: a tower of six blocks
     * with three in hand would stop half way. Null when it holds enough or has no plan; a plan the job
     * cannot supply is given up and its target set aside.
     */
    static Scout.Load load(Crew crew, String self, Inventory inv, long tick) {
        ScaffoldPlans.Plan p = crew.scaffolding.of(self);
        if (p == null) return null;
        String item = p.item();
        int need = crew.scaffolding.missing(p, crew);
        int held = inv.count(item);
        if (p.solid()) {
            int spare = Pillars.total(Pillars.spare(crew, inv));
            if (spare >= need) return null;
            need = held + need - spare;
        }
        if (held >= need) return null;
        SupplyLedger ledger = crew.ledger();
        Map<String, Integer> stored = ledger.stored();
        int total = need;
        if (item.equals(ScaffoldPlans.ITEM)) {
            // Topped up to this body's share, as on any chest visit, and never below what the tower needs.
            int share = crew.supplies.scaffoldShare();
            total = Math.max(need, held + SupplyRules.scaffoldTopup(inv, stored.getOrDefault(item, 0), share).getOrDefault(item, 0));
        }
        Map<String, Integer> want = ledger.share(self, Map.of(item, total), tick);
        int missing = want.getOrDefault(item, 0) - held;
        boolean allSeen = ledger.containers().stream().allMatch(CrewStock.Container::known);
        int lacking = need - held - stored.getOrDefault(item, 0);
        if (allSeen && lacking > 0) {
            crew.scaffolding.drop(self);
            crew.scaffolding.lacks(item, lacking);
            crew.deferrals.noStance(p.target(), tick);
            return null;
        }
        if (missing <= 0) return null;
        return new Scout.Load(Zones.zoneOf(crew.board.template(), p.target()), want);
    }
}
