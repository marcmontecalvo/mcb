package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceRules;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.Pool;
import com.vulpine.mcb.core.build.order.PourCell;
import com.vulpine.mcb.core.build.order.Stock;
import com.vulpine.mcb.core.build.order.TendCell;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.TemplateCells;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.build.scaffold.Footing;
import com.vulpine.mcb.core.build.scaffold.Cleanup;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.build.site.Fill;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.site.SitePlan;
import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.consume.TeammateFood;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.DropTable;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.Loot;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.build.herd.Herd;
import com.vulpine.mcb.core.build.herd.Yard;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.job.HandoffSite;
import com.vulpine.mcb.core.job.Spare;
import com.vulpine.mcb.core.supply.SmeltPlan;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.tend.Latches;
import com.vulpine.mcb.core.tend.Machines;
import com.vulpine.mcb.core.tend.Power;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.trees.Tree;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.AbstractSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * What every worker of one job shares: the board, the claims, the ledger, the deferrals and the
 * current ready work. The plan is worked out again only when something it depends on changed (the
 * board version, the deferred set, the job's stock, the phase), so three workers deciding on one tick
 * evaluate the rules at most once between edits.
 */
final class Crew {
    /** The ready work at one moment: the plan, its pool, what each zone has left and the cells the pool has a task for. */
    record Work(Plan plan, Pool pool, boolean siting, Map<Zone, ZoneLeft> zones, Set<Cell> poolCells,
                WantList wants, Map<Column, Integer> left) {
        /** The cell as the plan still has it to place; null when it has not, and while the site is prepared. */
        PlaceCell place(Cell c) {
            return siting ? null : plan.place(c);
        }
    }

    /**
     * The cells a zone still has to place (given-up ones aside) and what they cost: structure items only
     * while structure is left there, because details cannot go in before it and would only fill slots.
     * {@code unit} is the most of each item one cell takes (a double slab takes two).
     */
    record ZoneLeft(Zone zone, List<Cell> cells, boolean structureLeft, Map<String, Integer> cost,
                    Map<String, Integer> unit) {}

    /** A body walking to a spot: where from, where to and what the walk costs (walking-blocks), for the others to judge covers by. */
    record Walking(Cell from, Cell stand, double cost) {}

    private static final List<String> CLAIMS =
        List.of(ClaimKey.CELL, ClaimKey.STAND, ClaimKey.ZONE, ClaimKey.CONTAINER, Supplies.SURVEY, Scout.COVER,
        ClaimKey.TREE);

    final String jobId;
    final BuildBoard board;
    /** Every item the template needs to place, which a creative body has in any quantity. */
    final Set<String> templateItems;
    final BuildContext ctx;
    final BuildOptions options;
    final Deferrals deferrals = new Deferrals(this::wide);
    /** The way each body that found its stand held by another means to walk: what stands on it makes room. */
    private final Map<String, Set<Cell>> wants = new HashMap<>();
    /** The last walk of each body, and the way it was last held up on that the others were asked to leave. */
    private final Map<String, Action> walks = new HashMap<>();
    private final Map<String, List<Cell>> askedThrough = new HashMap<>();
    /** How far round the chest the idle ones stand, and how far off nobody walks there only to wait. */
    private static final int MEETING = 4, MEETING_FAR = 48;
    /** So many steps ahead a body looks for somebody it would shove off a narrow way. */
    private static final int NEXT_STEPS = 4;
    /**
     * For each body, the stands its walks for no cell (stepping off a cell, surveying) failed to reach, with the
     * board version they failed at: no such walk asks for the stand again until a block changes.
     */
    private final Map<String, Map<Cell, Long>> deadEnds = new HashMap<>();
    final ScaffoldPlans scaffolding = new ScaffoldPlans();
    final WaysOut waysOut;
    final SiteWalks siteWalks;
    final LostBags lostBags = new LostBags(this);
    final Lifts lifts;
    final Entrance entrance;
    final Haul haul;
    final DigIns digIns;
    final Trails trails = new Trails();
    final Pace.Common thinking = new Pace.Common();
    final Ledges ledges = new Ledges(this);
    final WaysOutLeft waysOutLeft = new WaysOutLeft();
    private final LastWays lastWays = new LastWays(this);
    final Openings openings = new Openings(this);
    final BreakOuts breakOuts = new BreakOuts(this);
    final Supplies supplies = new Supplies(this);
    /** Part of a carrier's stack handed to a body with nothing to place. */
    final Shares shares = new Shares(this);
    final Waits waits = new Waits(this);
    final Smelting smelting = new Smelting(this);
    private final PlaceRules rules;
    /** The rules {@link #whole} asks: its own, because rules update the plan they last made. */
    private final PlaceRules wholeRules;
    final SpecialItems specials;
    /** Who brings the animals and golems, once all else stands. */
    final Herd herd;
    private boolean specialsLeft;
    private final WantKeeper wantKeeper = new WantKeeper();
    private final ZoneKeeper zoneKeeper = new ZoneKeeper();
    /** What another running job owns in this job's dimension: the same answer for every walk of the job. */
    private final Predicate<Cell> others;
    private final Map<Phase, TaskSource> sources;
    final Felling felling = new Felling(this);
    /** The ground the job's own walks dug out round the house: filled in cleanup. */
    final Restores restores;
    /** Who was asked to take which part. */
    final Parts parts;
    /** Scaffolding a tower let fall, followed until it is picked up. */
    final Fallen fallen;
    /** Filler items broken during SITE (hill dirt and site cuts), followed until picked up for holes. */
    final Fallen siteDrops;
    private final SiteTasks site;
    private SiteTasks.Result siteResult;
    /** The tool the breaks need, nobody carries and somebody can get. */
    private String wantedTool;
    /** The breaks left out because nobody has or can get the tool, with what each needs. */
    private Map<Cell, String> toolless = Map.of();
    private final Map<String, Body> members = new LinkedHashMap<>();
    private final Set<String> borrowers = new HashSet<>();
    /** The boxes each body found no place for. */
    private final Map<String, List<String>> stuckBoxes = new HashMap<>();
    /** Bodies under way (see {@link #moving(String, boolean)}). */
    private final Set<String> moving = new HashSet<>();
    /** Bodies currently executing work (walking, editing, picking up, fetching, eating). */
    private final Set<String> active = new HashSet<>();
    /** Temporary scaffolds placed by walking bodies (kept until that walk ends). */
    private final Map<String, Set<Cell>> walkScaffolds = new HashMap<>();
    private long walkScaffoldsVersion;
    /** Temporary blocks placed during Phase.SITE (kept separate from adopted stage scaffolds). */
    private final Set<Cell> siteScaffolds = new HashSet<>();
    private boolean siteScaffolded;
    private static final int[][] SIX = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};
    /** How near (blocks, horizontally) a body under way holds a door shut for it. */
    private static final double DOORWAY = 2.5;
    private Phase phase = Phase.SITE;
    private Work work;
    private long workVersion = -1;
    private long workGeneration = -1;
    private Phase workPhase;
    private boolean abandoned;
    private boolean workAbandoned;
    private long workPlans = -1;
    private long workWalkScaffolds = -1;
    private long workTrees = -1;
    private long workOpenings = -1;
    private long workBreakOuts = -1;
    private long workRestores = -1;
    private Map<String, Integer> workLying = Map.of();
    private boolean workAnyEmpty;
    private Map<String, Integer> workReserve = Map.of();
    private long reserveVersion = -1;
    private long reserveOpenings = -1;
    private long reserveBreakOuts = -1;
    private Map<String, Integer> reserveStock = Map.of();
    private Map<String, Integer> reserveLying = Map.of();
    private int reserveFurnaces = -1;
    /** What the pond fill leaves alone for crafting and smelting, as of the last {@link #work}. */
    private Map<String, Integer> siteReserve = Map.of();
    /** Nothing is left to do (of the structure; at all) in the work as it is. */
    private List<Boolean> quiet = List.of(false, false);
    private FixedCells reserved;
    /** {@link #reserved} and the cells on the lids of the crew's boxes. */
    private FixedCells noScaffold;
    /** {@link #reserved} as it is whenever it is asked: what the site is given once. */
    private final Set<Cell> reservedNow = new AbstractSet<>() {
        @Override
        public boolean contains(Object o) {
            return kept().contains(o);
        }

        @Override
        public java.util.Iterator<Cell> iterator() {
            return kept().iterator();
        }

        @Override
        public int size() {
            return kept().size();
        }
    };
    private Set<Cell> guarded;
    /** What the walks leave alone while nothing has grown into it: the template's blocks and the air they close in. */
    private FixedCells built;
    /** The cells of {@link #built} with leaves grown into them, as of board version {@link #grownAt}. */
    private Set<Cell> grown = Set.of();
    private long grownAt = -1;
    /** Counts the times {@link #reserved} was rebuilt: the rules made from it are good while it stands. */
    private long reservedVersion;
    /** The walk rules last made, and what they were made from: the cells they protect and what they keep back. */
    private WalkRules walkRules;
    private long ruledVersion = -1;
    private Map<String, Integer> ruledItems;
    private Set<Cell> ruledGrown;
    /** The container blocks {@link #guarded} and {@link #reserved} were last built with. */
    private Set<Cell> guardedBoxes;
    /** A tick began since the containers were last read: the next ask reads them again, once. */
    private boolean boxesStale = true;
    /** {@link SupplyLedger#containersVersion} when they were last read: a container learned since is read at once. */
    private long boxesVersion = -1;
    private final Map<String, Walking> walking = new HashMap<>();
    private Map<String, Integer> workStock = Map.of();
    private int plans;
    /** The site plan whose cells that did not read are among those looked at every tick. */
    private SitePlan siteLooked;
    private final Set<Cell> pourAnyway = new HashSet<>();
    private final Latches latches;
    private final Machines machines;
    private final Set<Cell> tnt = new HashSet<>(), late = new HashSet<>(), drawnIn = new HashSet<>();
    final PulseWork pulses;
    final RailWork rails;
    private Cell workPulse;
    private Set<Cell> heldBack = Set.of();
    /** Held back until nobody had anything else to do. */
    private final Set<Cell> freed = new HashSet<>();
    /** What somebody has dug in to and is not in yet. */
    private final Set<Cell> dugFor = new HashSet<>();
    /** When some of it was last let in. */
    private long letIn = Long.MIN_VALUE / 2;
    /** Ticks a latch waits with nothing else to do, and ticks the circuits have to come to rest. */
    private static final int LATCH_WAIT = 40, LATCH_REST = 30, MAX_RESETS = 3, RAIL_WAIT = 55;
    private long restedAt = -1;
    private int resets, relays;
    /** How often in a row bone meal has done nothing for a plant that stands. */
    private final Map<Cell, Integer> fruitless = new HashMap<>();
    private final Set<Cell> barren = new HashSet<>();
    /** A bone meal that is used up without effect is chance (a sapling: 55 in 100); this many are not. */
    private static final int BARREN_AFTER = 40;
    private Plan whole;
    private long wholeVersion;
    /** When {@link #whole(long)} last made it, and for how many ticks that does. */
    private long wholeAt;
    private static final int WHOLE_FOR = 40;
    private long wholeOpenings;
    private long wholeBreakOuts;
    private long wholeStuck;
    private Map<String, Integer> wholeStock = Map.of();

    Crew(String jobId, BuildBoard board, BuildContext ctx, BuildOptions options, Map<Phase, TaskSource> sources) {
        this.jobId = jobId;
        this.board = board;
        this.siteWalks = new SiteWalks(this);
        this.lifts = new Lifts(this);
        this.entrance = new Entrance(this);
        this.haul = new Haul(this);
        this.digIns = new DigIns(this);
        this.parts = new Parts(board.template());
        this.ctx = ctx;
        this.options = options;
        this.waysOut = new WaysOut(this);
        this.sources = sources;
        this.rules = new PlaceRules(board);
        this.wholeRules = rules.sibling();
        rules.unwaited(this::stuck);
        if (wide()) for (PlaceRules r : List.of(rules, wholeRules)) {
            r.layersHeld(LAYERS_HELD);
            r.detailsUnder(() -> phase == Phase.STRUCTURE ? supplies.finished() : Integer.MIN_VALUE);
        }
        wholeRules.unwaited(this::stuck); // or no tower would go up for the details, which are held back in there
        this.pulses = new PulseWork(this);
        this.rails = new RailWork(this);
        this.latches = new Latches(board.template().cells(), board.world());
        this.machines = new Machines(board.template().cells(), latches);
        board.template().cells().forEach((c, state) -> {
            if (Machines.tnt(state)) tnt.add(c);
            if (state.contains("piston[") && "false".equals(BlockState.property(state, "extended"))) drawnIn.add(c);
        });
        late.addAll(latches.parts());
        late.addAll(rails.parts());
        late.addAll(machines.waiting());
        late.addAll(tnt);
        this.specials = new SpecialItems(board);
        this.herd = new Herd(board.template().data(), new Yard(ctx.entities(), ctx.drops(), ctx.ledger(), () -> reach().world(),
            c -> board.index(c) < 0 ? null : board.target(board.index(c)), this::walkRules),
            told -> ctx.hub().emit(jobId, "job_animal", told));
        this.others = cell -> ctx.hub().ownedByOther(jobId, ctx.dimension(), cell);
        // the site is not a TaskSource: its tasks depend on the job's stock and deferrals, which a source is not given
        this.site = new SiteTasks(board.template(), options.margin(), reservedNow, board::changedSince);
        this.restores = new Restores(board, Site.of(board.template(), options.margin()));
        Set<String> uses = new HashSet<>();
        board.template().cells().counts().keySet()
            .forEach(state -> uses.addAll(Materials.uses(state, board.facts())));
        board.template().data().forEach((c, d) -> uses.addAll(Materials.cost(board.template().cells().get(c), d, board.facts()).keySet()));
        ctx.ledger().exact(board.template().exactItems());
        if (wide()) ctx.ledger().ways(new BoxWays(this));
        this.templateItems = Set.copyOf(uses);
        this.fallen = new Fallen(ctx.drops(), ctx.reach()::world, gone -> Materials.cost(gone, board.facts()).keySet()
            .stream().filter(i -> (uses.contains(i) || PulseWork.gives(i)) && !plenty(i)).toList());
        fallen.onItsFloor(() -> wide() && phase == Phase.STRUCTURE, this::wide);
        fallen.notInto(c -> openings.hole(c));
        fallen.reached((from, to) -> !wide() || phase != Phase.CLEANUP || siteWalks.walk(from, to) != Batch.NEVER);
        DropTable drops = GamePack.vanilla().drops();
        String top = drops.tier(drops.harvestTiers().size() - 1);
        Set<String> fillers = Set.copyOf(SiteRules.FILLERS);
        this.siteDrops = new Fallen(ctx.drops(), ctx.reach()::world, false, gone -> {
            String block = States.parse(gone).name();
            List<String> out = new ArrayList<>();
            for (Loot l : drops.of(block, top)) {
                if (fillers.contains(l.item()) && !out.contains(l.item())) out.add(l.item());
            }
            return out;
        });
    }

    /** The site audit as of the last {@link #work}; only meaningful while the phase is SITE. */
    SiteTasks.Audit siteAudit(long tick) {
        work(tick);
        return siteResult.audit();
    }

    /** The cells the site audit cannot put right, with the reasons, as of the last {@link #work}; none once the site is ready. */
    Map<Cell, String> siteBlocked() {
        if (phase != Phase.SITE || siteResult == null) return Map.of();
        Map<Cell, String> out = new LinkedHashMap<>(siteResult.audit().blocked());
        // a fill the pool does not offer has no filler to be had (none carried, none in a chest, none lying about, no
        // hill dirt to borrow): the job ends site_blocked with the hole open and has to say what is missing (#98)
        // (only when no fill is offered at all: some held back for the rim's turn are still to come)
        if (siteFills().isEmpty() && !siteResult.borrowing()) {
            for (Cell c : siteResult.plan().fills()) out.putIfAbsent(c, "no_filler");
        }
        return out;
    }

    /**
     * All the site still lacks is that wrong blocks come out from between what already stands of the house (one that is put
     * right again): the build takes them out through a block beside them ({@link Openings}), which the site does not do.
     */
    boolean onlyWalledIn(long tick) {
        Set<Cell> left = siteBlocked().keySet();
        return !left.isEmpty() && left.stream().allMatch(c -> board.index(c) >= 0 && board.verdict(c) == Verdict.BREAK
            && deferrals.stanceless(c, tick) && harvestable(c));
    }

    /** What stands in the site and must not be touched ({@link SitePlan#inTheWay}). */
    SitePlan.InTheWay inTheWay() {
        return SitePlan.inTheWay(site.site(), board.template(), board.world(), guarded(), ownInSite());
    }

    /** What the site leaves alone though it is not the template's: temporary blocks and the crew's own furnaces and table. */
    private Set<Cell> ownInSite() {
        Set<Cell> keep = new HashSet<>(options.keepCells());
        keep.addAll(board.scaffolds().keySet());
        keep.addAll(ledger().furnaces().cells());
        ledger().station(Recipe.Station.CRAFTING_TABLE).ifPresent(keep::add);
        return keep;
    }

    /** The fill cells the site pool offers, as of the last {@link #work}; none in any other phase. */
    Set<Cell> siteFills() {
        Set<Cell> out = new HashSet<>();
        if (phase == Phase.SITE && siteResult != null) {
            for (BuildTask t : siteResult.pool().tasks()) if (t.kind() == BuildTask.Kind.PLACE) out.add(t.cell());
        }
        return out;
    }

    /** The trees of the site still to come down, as of the last {@link #work}; none in any other phase. */
    List<Tree> trees() {
        return phase == Phase.SITE && siteResult != null ? siteResult.trees() : List.of();
    }

    /**
     * The cells the job has not been able to read (unloaded), as of the last {@link #work}: template cells, and while
     * the phase is SITE the site's ground. The server reports block changes, not chunk loads: these are read again.
     */
    List<Cell> unseen() {
        List<Cell> out = new ArrayList<>(board.cells(Verdict.UNKNOWN));
        if (phase == Phase.SITE && siteResult != null) out.addAll(siteResult.plan().unknown());
        return out;
    }

    /** Reads the {@link #unseen} cells of the chunks that have loaded; false when none has. */
    boolean lookForLoaded() {
        if (phase == Phase.SITE && siteResult != null && siteResult.plan() != siteLooked) {
            siteLooked = siteResult.plan();
            siteLooked.unknown().forEach(board::dark);
        }
        Predicate<Cell> lit = board.lit();
        if (lit == null) return false;
        List<Cell> loaded = unseen();
        loaded.removeIf(lit.negate());
        board.recheck(loaded);
        return true;
    }

    boolean siteHasFills() {
        return phase == Phase.SITE && siteResult != null && !siteResult.plan().fills().isEmpty();
    }

    boolean fillAt(Cell cell) {
        return siteHasFills() && siteResult.plan().fills().contains(cell);
    }

    /**
     * Somebody stands where a block goes, and may yet step aside: not one of {@code stay}, the bodies that nothing gets out
     * of where they are. The whole crew once waited for ever for one that stood in the last cell of a machine.
     */
    boolean occupiedTarget(Set<Body> stay, long tick) {
        Set<Cell> theirs = new HashSet<>();
        for (Body b : stay) theirs.addAll(bodyCells(b.pose()));
        return work(tick).pool().tasks().stream().anyMatch(t -> (t.kind() == BuildTask.Kind.PLACE || t.kind() == BuildTask.Kind.SCAFFOLD)
            && !theirs.contains(t.cell()) && bodyIn(t.cell(), null));
    }

    ClaimTable claims() {
        return ctx.claims();
    }

    SupplyLedger ledger() {
        return ctx.ledger();
    }

    /**
     * What a receiver whose bag is full may do to take the stack it is handed, a share or a bite of food alike: throw
     * away what the job has no use for ({@link Supplies#junk}: never food, a tool, or what is still to be placed), and
     * tell the drop watches, so that nobody collects it back as a drop of the site.
     */
    Spare handoffSpare() {
        return new Spare(ledger().facts(), supplies::junk, (at, thrown, now) -> {
            fallen.discard(at, thrown, now);
            siteDrops.discard(at, thrown, now);
        });
    }

    /** A hungry body's food from a teammate, made room for with {@link #handoffSpare}. */
    TeammateFood teammateFood() {
        return new TeammateFood(ledger().facts(), () -> List.<Body>copyOf(members().values()),
            () -> new HandoffSite(ctx.hub().handoffs(), ctx.drops(), c -> reach().world().standable(c),
                c -> reach().world().liquid(c), TeammateFood.WALK),
            ctx.hub().agendas(), handoffSpare());
    }

    WorkReach reach() {
        // A crew of creative bodies works from the air; one walker among them keeps the crew on the ground's stands.
        boolean flyers = !members.isEmpty() && members.values().stream().allMatch(Body::creative);
        return flyers ? ctx.reach().flying() : ctx.reach();
    }

    void phase(Phase p) {
        phase = p;
    }

    /**
     * The job gave the house up: it raises nothing more, its clean-up only takes its blocks down. What stood by then stays
     * its work: a body on its way to the last scaffolds goes through the build's own blocks, and those are put back.
     */
    void abandoned(boolean v) {
        abandoned = v;
        unbuilt = v ? Set.copyOf(board.cells(Verdict.PLACE)) : Set.of();
        if (v) scaffolding.abandon(claims());
    }

    /** What the build still lacked when it was given up. */
    private Set<Cell> unbuilt = Set.of();

    /** Blocks that stood when the build was given up and were taken out since. */
    boolean holesLeft() {
        return abandoned && board.cells(Verdict.PLACE).stream().anyMatch(c -> !unbuilt.contains(c));
    }

    boolean abandoned() {
        return abandoned;
    }

    Phase phase() {
        return phase;
    }

    void add(Body body) {
        members.put(body.id(), body);
    }

    /** The walk body {@code id} is on, or null. */
    Walking walking(String id) {
        return walking.get(id);
    }

    void walking(String id, Walking w) {
        if (w == null) walking.remove(id);
        else walking.put(id, w);
    }

    private final Map<String, Cell> errands = new HashMap<>();

    /** The body goes for the box in this cell, and out again from there; null: it has been there. */
    void errand(String id, Cell box) {
        if (box == null) errands.remove(id);
        else errands.put(id, box);
    }

    Cell errand(String id) {
        return errands.get(id);
    }

    /** Body {@code id} is (or is no longer) under way: on a walk it may take through a door. */
    void moving(String id, boolean active) {
        if (active) moving.add(id);
        else {
            moving.remove(id);
            if (walkScaffolds.remove(id) != null) walkScaffoldsVersion++;
        }
    }

    /** Body {@code id} has work in flight (walking, editing, picking up, fetching, eating): do not pull scaffolds out from under it. */
    void active(String id, boolean busy) {
        if (busy) active.add(id);
        else active.remove(id);
    }

    /** {@code owner} placed a temporary scaffold while walking: keep its structure up until that walk stops. */
    void walkScaffold(String owner, Cell c) {
        if (walkScaffolds.computeIfAbsent(owner, k -> new HashSet<>()).add(c)) walkScaffoldsVersion++;
    }

    /** A door or fence gate a hand opens (no iron door), in the state text of a block. */
    static boolean handDoor(String state) {
        String name = BlockState.name(state);
        return name != null && !name.equals("minecraft:iron_door") && (name.endsWith("_door") || name.endsWith("_fence_gate"));
    }

    /**
     * The template keeps this door shut and another body is under way within {@value #DOORWAY} blocks of it (at about
     * its height): it may be walking through, and a door shut now is shut in its face (a use toggles it, so the other
     * body would then have to open it again).
     */
    boolean doorwayBusy(Cell c, String self) {
        String state = board.template().cells().get(c);
        if (state == null || !handDoor(state) || !"false".equals(BlockState.property(state, "open"))) return false;
        for (String id : moving) {
            Body b = members.get(id);
            if (b == null || id.equals(self)) continue;
            Pose p = b.pose();
            double dx = p.x() - (c.x() + 0.5), dz = p.z() - (c.z() + 0.5);
            if (dx * dx + dz * dz <= DOORWAY * DOORWAY && p.y() >= c.y() - 1 && p.y() <= c.y() + 2) return true;
        }
        return false;
    }

    /**
     * Another body is active and standing on or climbing a scaffold connected to {@code c}: breaking {@code c}
     * could collapse the support from under that teammate.
     */
    boolean scaffoldBusy(Cell c, String self) {
        // now that all of them come down: who has nothing to do just now still has to get down
        if (clearing() && members.keySet().stream().anyMatch(id -> !id.equals(self) && lastWays.needs(id, c))) return true;
        if (active.isEmpty()) return false;
        if (wide()) return active.stream().anyMatch(id -> !id.equals(self) && members.get(id) != null
            && (leansOn(id, members.get(id).pose(), c) || phase != Phase.CLEANUP && board.scaffolds().containsKey(c) && trails.leads(id, c)));
        if (!board.scaffolds().containsKey(c)) return false;
        Set<Cell> roots = new HashSet<>();
        for (String id : active) {
            if (id.equals(self)) continue;
            Body b = members.get(id);
            if (b == null) continue;
            for (Cell s : supportCells(b.pose())) {
                if (!board.scaffolds().containsKey(s)) continue;
                if (s.equals(c)) return true;
                roots.add(s);
            }
        }
        if (roots.isEmpty()) return false;
        // asked of a thousand scaffolds by one decision, and the answer is one set for them all
        if (joined == null || joinedVersion != board.version() || !roots.equals(joinedRoots)) {
            joined = joinedScaffolds(roots, Integer.MAX_VALUE);
            joinedRoots = roots;
            joinedVersion = board.version();
        }
        return joined.contains(c);
    }

    private record Leaning(Cell feet, long version, Map<Cell, Set<Cell>> on, Set<Cell> tower) {}

    /** Scaffolding of no more pieces than this is a tower or a shaft of its own: who is on it needs all of it, to get down or out. */
    private static final int OWN_TOWER = 64;

    private final Map<String, Leaning> leaning = new HashMap<>();
    private static final int[][] STEPS = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * The body would come down with {@code c}, where it is or a step on. On a wide site all scaffolds hang together: with one bot anywhere on them
     * nothing came down, and nine others walked up to what they then had to leave (live tower, January 1). What they need to get down stays by
     * {@link LastWays}.
     */
    private boolean leansOn(String id, Pose pose, Cell c) {
        Cell feet = pose.cell();
        Leaning l = leaning.get(id);
        if (l == null || !l.feet().equals(feet) || l.version() != board.version()) {
            Map<Cell, Set<Cell>> on = new HashMap<>();
            for (int[] s : STEPS) {
                Cell at = feet.offset(s[0], 0, s[1]);
                Set<Cell> pieces = Footing.leansOn(board.world(), at);
                if (!pieces.isEmpty()) on.put(at, pieces);
            }
            Set<Cell> under = new HashSet<>();
            for (Cell s : supportCells(pose)) if (board.scaffolds().containsKey(s)) under.add(s);
            Set<Cell> tower = under.isEmpty() ? under : joinedScaffolds(under, OWN_TOWER);
            l = new Leaning(feet, board.version(), on, tower.size() > OWN_TOWER ? Set.of() : tower);
            leaning.put(id, l);
        }
        if (l.tower().contains(c)) return true;
        for (var e : l.on().entrySet()) if (e.getValue().contains(c) && Footing.drops(board.world(), e.getKey(), c)) return true;
        return false;
    }

    /** The cells the crew stands on and in. */
    List<Cell> stoodOn() {
        return members.values().stream().flatMap(b -> supportCells(b.pose()).stream()).toList();
    }

    /** The scaffolds that hang together with these, as the board was at that version. */
    private Set<Cell> joined, joinedRoots;
    private long joinedVersion;

    /** The scaffolds that hang together with these; no longer looked for with more than {@code most} of them. */
    private Set<Cell> joinedScaffolds(Set<Cell> roots, int most) {
        Set<Cell> seen = new HashSet<>(roots);
        ArrayDeque<Cell> todo = new ArrayDeque<>(roots);
        while (!todo.isEmpty() && seen.size() <= most) {
            Cell at = todo.poll();
            for (int[] d : SIX) {
                Cell next = at.offset(d[0], d[1], d[2]);
                if (board.scaffolds().containsKey(next) && seen.add(next)) todo.add(next);
            }
        }
        return seen;
    }

    private static List<Cell> supportCells(Pose p) {
        List<Cell> out = new ArrayList<>();
        int feetY = (int) Math.floor(p.y());
        for (int x = (int) Math.floor(p.x() - BODY_HALF); x <= (int) Math.floor(p.x() + BODY_HALF); x++) {
            for (int z = (int) Math.floor(p.z() - BODY_HALF); z <= (int) Math.floor(p.z() + BODY_HALF); z++) {
                out.add(new Cell(x, feetY, z));
                out.add(new Cell(x, feetY - 1, z));
                if (!p.onGround()) out.add(new Cell(x, feetY - 2, z));
            }
        }
        return out;
    }

    void remove(String id) {
        moving.remove(id);
        active.remove(id);
        leaning.remove(id);
        if (walkScaffolds.remove(id) != null) walkScaffoldsVersion++;
        walking.remove(id);
        errands.remove(id);
        members.remove(id);
        borrowers.remove(id);
        deadEnds.remove(id);
        scaffolding.drop(id);
        supplies.gone(id);
        smelting.gone(id);
        breakOuts.gone(id);
    }

    /** The body carries full boxes that it can set down for the crew ({@link Unpack}). */
    boolean hasBoxes(Body body) {
        List<String> boxes = Unpack.boxes(this, body);
        return !boxes.isEmpty() && !boxes.equals(stuckBoxes.get(body.id()));
    }

    /** Somebody on the site still does. */
    boolean boxesCarried() {
        for (Body b : members.values()) if (supplies.onSite(b.id()) && hasBoxes(b)) return true;
        return false;
    }

    /** It found no place for its boxes: it does not try again with the same ones. */
    void noRoomForBoxes(Body body) {
        stuckBoxes.put(body.id(), Unpack.boxes(this, body));
        ctx.hub().emit(jobId, "job_boxes_kept", Map.of("body", body.id(), "why", "no free ground beside the site"));
    }

    /** Another running job owns the cell. */
    boolean ownedByOther(Cell c) {
        return others.test(c);
    }

    /** Blocks dug until it is counted again whether there is ground enough: the count goes over all that is still to be built. */
    private static final int COUNTED = 400;
    /** Of each kind so many a body are over what the drawing takes: it climbs on them, and fills with them what it had to dig besides. */
    private static final int OVER = 128;
    private final Map<String, Boolean> plenty = new HashMap<>();
    private int asked;

    /**
     * Ground dug on a wide site that the crew has enough of without: it stays where it falls. Of the 54,000 blocks of the hole for the base dome
     * the build needs 10,000 dirt, which its boxes hold; ten bots went after each piece, and dug for a quarter of their time (live, December 31).
     */
    private boolean plenty(String item) {
        if (!wide() || !SiteRules.FILLERS.contains(item)) return false;
        if (++asked % COUNTED == 0) plenty.clear();
        return plenty.computeIfAbsent(item, i -> spare(i) >= OVER * members.size());
    }

    /** How many of the item the job has beyond what it still has to place. */
    int spare(String item) {
        return stock().getOrDefault(item, 0) - whole().unbuilt().getOrDefault(item, 0);
    }

    /**
     * Cells the job must not edit: its protected cells and every block of the crew's containers it reads and of its
     * furnaces, which come and go as the crew learns of them (a chest it fetches from is kept standing like a supply chest).
     */
    Set<Cell> guarded() {
        refresh();
        return guarded;
    }

    /** On a wide site the last scaffolds come down after those who still need them ({@link LastWays}). */
    boolean comingDown() {
        return clearing() && !board.scaffolds().isEmpty() && lastWays.changing();
    }

    /** Nothing but scaffolds is left to do on a wide site, for now or for good. */
    private boolean clearing() {
        return wide() && (phase == Phase.CLEANUP || phase == Phase.DETAILS && nothingLeft);
    }

    private boolean nothingLeft;

    /** What the template builds (not its air) and what the job must not edit. */
    FixedCells kept() {
        refresh();
        return reserved;
    }

    /** Cells no scaffold may use: those {@link #kept}, and the lids of the crew's boxes. A box with a tower on it does not open. */
    FixedCells reserved() {
        refresh();
        return noScaffold;
    }

    /** Scaffolding the crew put up, with nobody on it: it may go when it is in the way of something. */
    boolean spareScaffold(Cell c) {
        return board.scaffolds().containsKey(c) && !States.isScaffolding(board.template().cells().get(c))
            && States.isScaffolding(board.world().state(c)) && !scaffoldBusy(c, null);
    }

    /** A new tick of the job: what the crew's containers are is read again on the next ask, and only then. */
    void newTick() {
        boxesStale = true;
        ledger().newTick();
        if (!wide()) return;
        trails.keep(members.keySet());
        members.forEach((id, b) -> trails.step(id, b.pose().cell()));
    }

    /**
     * Makes both sets anew when the containers change.
     * The containers are read at most once a tick (every cell a walk or the hub asks about would read them all),
     * and at once when the crew learns of a new one, or loses one, in between.
     */
    private void refresh() {
        if (reserved != null && !boxesStale && ctx.ledger().containersVersion() == boxesVersion) return;
        boxesStale = false;
        Set<Cell> boxes = ctx.ledger().containerCells();
        if (!haul.closedIn().isEmpty()) {
            boxes = new HashSet<>(boxes);
            boxes.removeAll(haul.closedIn());
        }
        Set<Cell> lids = new TreeSet<>();
        for (Cell box : boxes) lids.add(box.offset(0, 1, 0));
        boxesVersion = ctx.ledger().containersVersion(); // after the read: settling it may drop a broken one
        // the crew's furnaces are kept standing like its chests: what cooks in them is the build's
        boxes.addAll(ctx.ledger().furnaces().cells());
        if (reserved != null && boxes.equals(guardedBoxes)) return;
        guardedBoxes = boxes;
        reservedVersion++;
        guarded = new TreeSet<>(options.protectedCells());
        guarded.addAll(boxes);
        reserved = board.template().blocks().but(Set.of(), guarded);
        noScaffold = reserved.but(Set.of(), lids);
        if (site != null) site.protectedChanged();
    }

    /**
     * What the job adds to a walk of any of its bodies: what it builds and protects is not edited, nor is what
     * another running job owns (asked live), and what it still has to place is not spent on the way. The rules
     * are made again only when those cells or what is still to place change, not at every walk: every walk between
     * hands out the same object. The template's cells in them are never copied, only what differs is laid over them. Leaves grown into a cell of the
     * house are not protected: they are cut like any leaves. The house's own blocks are never priced for a walk to
     * break: a body walled in breaks out through them only as the last resort ({@link BreakOut}).
     */
    WalkRules walkRules(long tick) {
        refresh();
        Map<String, Integer> items = work(tick).plan().unbuilt();
        Set<Cell> leaves = grown();
        // a change elsewhere in the watch box (a walk's own dig, a block of the house going in) keeps the object
        if (walkRules == null || ruledVersion != reservedVersion || !items.equals(ruledItems) || !leaves.equals(ruledGrown)) {
            walkRules = WalkRules.OPEN.withProtected(built.but(leaves, guarded)).withReserved(items).withOthers(others);
            if (wide()) walkRules = walkRules.withOnFootFirst().withKeepShut(shelves());
        }
        ruledVersion = reservedVersion;
        ruledGrown = leaves;
        ruledItems = items;
        return walkRules;
    }

    private Set<Cell> shelves;

    /** The shut trapdoors at the top of their cells that the drawing makes shelves and tables of: a floor to whoever stands on them. One over a ladder is a hatch. */
    private Set<Cell> shelves() {
        if (shelves == null) {
            Set<Cell> out = new HashSet<>();
            board.template().cells().forEach((c, state) -> {
                if (!state.contains("_trapdoor[") || !state.contains("half=top") || !state.contains("open=false")) return;
                String under = board.template().cells().get(c.offset(0, -1, 0));
                if (under == null || !under.startsWith("minecraft:ladder")) out.add(c);
            });
            shelves = Set.copyOf(out);
        }
        return shelves;
    }

    /**
     * The cells a walk leaves alone as far as nothing has grown into them. With the template's blocks goes the template
     * air the finished shell closes in (an attic gap under a ridge): a walk's foothold there is sealed in where no
     * stance reaches it (run 20261218T163307282653Z; Python's {@code build_air} left sealed air out of the cells a
     * foothold may take). Not in {@link #reserved}: the site still clears it. Read again only where the board changed.
     */
    private Set<Cell> grown() {
        if (built == null) {
            FixedCells blocks = board.template().blocks(), sealed = board.sealedAir();
            TemplateCells cells = board.template().cells();
            built = sealed.isEmpty() ? blocks : cells.where(i -> {
                Cell c = cells.cell(i);
                return blocks.contains(c) || sealed.contains(c);
            });
        }
        if (grownAt == board.version()) return grown;
        Set<Cell> now = new TreeSet<>();
        Set<Cell> looked = new HashSet<>();
        if (grownAt >= 0 && board.changedSince(grownAt, looked::add)) {
            now.addAll(grown);
            for (Cell c : looked) {
                if (built.contains(c) && grownIn(c)) now.add(c);
                else now.remove(c);
            }
        } else {
            for (Verdict v : List.of(Verdict.BREAK, Verdict.USE, Verdict.PLACE, Verdict.POUR)) {
                BitSet at = board.indices(v);
                for (int i = at.nextSetBit(0); i >= 0; i = at.nextSetBit(i + 1)) {
                    Cell c = board.cell(i);
                    if (built.contains(c) && grownIn(c)) now.add(c);
                }
            }
        }
        grownAt = board.version();
        if (!now.equals(grown)) grown = now;
        return grown;
    }

    /** Leaves standing where the house wants something else: they are in the way, not the house, and are cut. */
    private boolean grownIn(Cell c) {
        String now = board.world().state(c);
        return now != null && States.parse(now).name().endsWith("_leaves") && board.verdict(c) != Verdict.OK;
    }

    Map<String, Body> members() {
        return members;
    }

    /** Times the rules were evaluated (for the bench: the cache must keep this near the edit count). */
    int plans() {
        return plans;
    }

    /** The current ready work, recomputed only when an input changed. */
    /** Ticks for which those that only look whether a walk or a trip still has a purpose go by the work as it was, on a wide site. */
    private static final int LATELY = 5;
    /** The tick at which {@link #work} was last known to be up to date. */
    private long workAt = Long.MIN_VALUE;

    /**
     * The work as of a moment ago. On a wide site something changes on every tick, and to go through 20,000 cells for each body
     * that walks or fetches took a third of the server's time (live tower, December 30). Who decides asks {@link #work}.
     */
    Work lately(long tick) {
        return work != null && workPhase == phase && wide() && tick >= workAt && tick - workAt < LATELY ? work : work(tick);
    }

    /** The tick the work was last asked for. */
    long workedAt() {
        return workAt;
    }

    /** The work as it was last made out, or null before that. */
    Work known() {
        return work;
    }

    /** Ground that was dug away on a walk and that something has to stand on: the rest of it waits for the clean-up. */
    private List<BuildTask> groundToFill(Map<String, Integer> stock) {
        return restores.due(stock, board.template()).tasks().stream().filter(t -> stoodOnBySomethingMissing(t.cell())).toList();
    }

    /** What is drawn on the cell needs something under it, and is not there. */
    private boolean stoodOnBySomethingMissing(Cell ground) {
        Cell on = ground.offset(0, 1, 0);
        String drawn = board.template().cells().get(on);
        if (drawn == null || board.verdict(on) != Verdict.PLACE) return false;
        BlockState s = States.parse(drawn);
        String kind = States.supportKind(s, board.facts());
        return board.facts().of(s.name()).gravity() || kind != null && ground.equals(States.supportCell(kind, s, on));
    }

    /**
     * What was reckoned at that version of the board holds: nothing but machines at work has changed since, and that is looked at again now and then. With a
     * clock running on the site the plan of 200,000 cells was made anew twice in every tick, and the server ran at a fifth of its speed (live base, January 1).
     */
    private boolean standsAt(long version, long then, long tick) {
        return version == board.version() || board.lasting() <= version && tick - then < RUNNING;
    }

    private static final int RUNNING = 40;
    private long workTick, wholeTick;

    Work work(long tick) {
        workAt = tick;
        if (phase == Phase.SITE) {
            releaseVacated(tick);
            siteDrops.look(tick);
        }
        Map<String, Integer> stock = stock();
        Map<String, Integer> lying = phase == Phase.SITE ? siteDrops.lyingCounts(tick) : Map.of();
        // the pond is filled from what the furnaces and the crafting of the house do not need
        Map<String, Integer> reserve = phase == Phase.SITE ? siteReserve(stock, lying) : Map.of();
        boolean anyEmpty = phase == Phase.SITE && anyEmptyForFill(stock);
        List<Object> rest = List.of(board.lasting(), stock, quiet);
        if (wide() && abandoned) scaffolding.settledNear(board, stock, tick);
        else scaffolding.settledAt(rest);
        openings.askedAt(rest);
        openings.review(tick);
        breakOuts.review(tick);
        restores.review();
        Set<Cell> deferred = deferrals.active(tick);
        deferred.addAll(openings.held());
        deferred.addAll(breakOuts.held());
        long generation = deferrals.generation();
        Cell pulse = pulses.holds(tick);
        boolean waysOld = clearing() && !board.scaffolds().isEmpty() && lastWays.old(tick);
        if (waysOld) lastWays.look(tick);
        if (work != null && !waysOld && Objects.equals(workPulse, pulse) && standsAt(workVersion, workTick, tick) && workGeneration == deferrals.generation()
            && workPhase == phase && workAbandoned == abandoned && workStock.equals(stock) && workPlans == scaffolding.version()
            && workWalkScaffolds == walkScaffoldsVersion && workTrees == felling.version()
            && workOpenings == openings.version() && workBreakOuts == breakOuts.version()
            && workRestores == restores.version() && workLying.equals(lying) && workAnyEmpty == anyEmpty && workReserve.equals(reserve)) {
            return work;
        }
        // no work waits for a wrong block that nobody can take out: the trapdoors are opened and the pots filled without it
        Map<Cell, String> stuck = phase == Phase.SITE ? Map.of() : stuck(tick);
        deferred.addAll(stuck.keySet());
        // first: it drops the plans that are done, and the pool rests on what is left of them
        List<BuildTask> planned = scaffolding.tasks(this, tick);
        rules.opened(openings.out());
        wholeRules.opened(openings.out());
        Plan plan = rules.plan(obtainable(stock), deferred, board.scaffolds().keySet());
        plans++;
        Pool pool;
        if (phase == Phase.SITE) {
            Set<Cell> keep = ownInSite();
            siteResult = withTools(site.evaluate(board.world(), deferred, keep, carried(), stock, lying,
                Math.max(1, members.size()), anyEmpty, reserve, felling::open, plan.version()), tick);
            pool = siteResult.pool();
            if (!siteResult.borrowing()) borrowers.clear();
            Set<Cell> cleanup = siteScaffolds();
            if (!cleanup.isEmpty() && pool.tasks().isEmpty() && !towersPending(deferred, tick)) {
                List<Cell> roots = Cleanup.actions(board.template(), board.world(), cleanup);
                if (!roots.isEmpty()) {
                    List<BuildTask> tasks = new ArrayList<>(roots.size());
                    int rank = -roots.size();
                    for (Cell c : roots) {
                        tasks.add(new BuildTask(BuildTask.Kind.BREAK, c, null, null, Map.of(),
                            Zones.zoneOf(board.template(), c), false, rank++, false, false, false, false));
                    }
                    pool = new Pool(pool.version(), tasks, pool.needs(), pool.needScaffoldItem());
                }
            }
        } else {
            borrowers.clear();
            TaskSource source = sources.get(phase);
            pool = phase == Phase.CLEANUP && abandoned ? TaskSource.cleanupOnly(plan, board, unbuilt)
                : source == null ? new Pool(plan.version(), List.of(), new LinkedHashMap<>(), false)
                : source.tasks(plan, board, c -> deferred.contains(c),
                    phase == Phase.STRUCTURE ? structureTowerToCome(tick) : towersPending(deferred, tick), this::towered);
        }
        Set<Cell> held = new HashSet<>(heldScaffolds(tick));
        if (pulse != null) held.add(pulse);
        held.addAll(rails.holds());
        held.addAll(waysOutLeft.kept());
        if (scaffoldsWait()) for (Cell c : board.scaffolds().keySet()) if (deferrals.stuck(c)) held.add(c);
        workPulse = pulse;
        if (!held.isEmpty()) {
            List<BuildTask> left = new ArrayList<>(pool.tasks());
            left.removeIf(t -> t.kind() == BuildTask.Kind.BREAK && held.contains(t.cell()));
            pool = new Pool(pool.version(), left, pool.needs(), pool.needScaffoldItem());
        }
        nothingLeft = false;
        if (phase == Phase.DETAILS && !towersPending(deferred, tick)) {
            List<Cell> left = TaskSource.left(pool, plan, deferred::contains).stream().filter(c -> !board.scaffolds().containsKey(c)).toList();
            nothingLeft = left.isEmpty();
            List<Cell> spare = new ArrayList<>(lastWays.spare(left, held, tick));
            for (BuildTask t : pool.tasks()) spare.remove(t.cell());
            pool = TaskSource.with(pool, spare);
        } else if (phase == Phase.STRUCTURE && wide()) {
            Set<Cell> all = new HashSet<>();
            plan.places().forEach(c -> all.add(c.cell()));
            plan.pours().forEach(c -> all.add(c.cell()));
            plan.tends().forEach(c -> all.add(c.cell()));
            plan.uses().forEach(c -> all.add(c.cell()));
            pool = TaskSource.with(pool, lastWays.spare(all, held, tick));
        }
        // the column beside a floating cell is in the pool only while no tower is to come, and so are the details: counted as they
        // come and go, they would call back the towers nobody could put up, which take them out of the pool again, and so on for ever
        Pool open = phase == Phase.STRUCTURE ? sources.get(phase).tasks(plan, board, c -> deferred.contains(c), false, this::towered) : pool;
        Pool lasting = new Pool(open.version(), open.tasks().stream().filter(t -> !TaskSource.temporary(t)).toList(), open.needs(), open.needScaffoldItem());
        quiet = List.of(Openings.quiet(lasting, board, true), Openings.quiet(lasting, board, false));
        planned = new ArrayList<>(planned);
        planned.addAll(openings.tasks(tick));
        List<BuildTask> offered = pool.tasks();
        for (BuildTask t : openings.freed(tick)) if (offered.stream().noneMatch(o -> o.cell().equals(t.cell()))) planned.add(t);
        Map<String, Integer> restoreNeed = Map.of();
        if (phase == Phase.CLEANUP) {
            Restores.Due due = restores.due(stock, board.template());
            for (BuildTask t : due.tasks()) if (!deferred.contains(t.cell())) planned.add(t);
            restoreNeed = due.need();
        } else if (phase != Phase.SITE && wide()) {
            Map<String, Integer> need = new HashMap<>();
            for (BuildTask t : groundToFill(stock)) {
                if (deferred.contains(t.cell())) continue;
                planned.add(t);
                need.merge(t.item(), 1, Integer::sum);
            }
            restoreNeed = need;
        }
        if (!planned.isEmpty()) {
            List<BuildTask> all = new ArrayList<>(pool.tasks());
            all.addAll(planned);
            pool = new Pool(pool.version(), all, pool.needs(), pool.needScaffoldItem());
        }
        if (phase != Phase.SITE) {
            Map<Cell, String> before = toolless;
            pool = withTools(pool, tick);
            if (!stuck.isEmpty()) {
                Map<Cell, String> all = new LinkedHashMap<>(stuck);
                all.putAll(toolless);
                toolless = all;
            }
            if (abandoned && toolless.isEmpty()) toolless = before; // its pool has the towers alone: why it ends is still to be told
        }
        Set<Cell> poolCells = new HashSet<>();
        for (BuildTask t : pool.tasks()) poolCells.add(t.cell());
        boolean siting = phase == Phase.SITE;
        // while the site is prepared nothing of the structure is loaded: a body fetches the filler, not the walls
        WantKeeper.Profile profile = wantKeeper.of(plan, pool, phase);
        work = new Work(plan, pool, siting, siting ? Map.of() : zones(plan), poolCells, profile.wants(), profile.left());
        workVersion = board.version();
        workTick = tick;
        workGeneration = generation;
        workPhase = phase;
        workAbandoned = abandoned;
        workStock = stock;
        workPlans = scaffolding.version();
        workWalkScaffolds = walkScaffoldsVersion;
        workTrees = felling.version();
        workOpenings = openings.version();
        workBreakOuts = breakOuts.version();
        workRestores = restores.version();
        workLying = lying;
        workAnyEmpty = anyEmpty;
        workReserve = reserve;
        Map<String, Integer> need = siting ? siteResult.need() : plan.remaining();
        if (!restoreNeed.isEmpty()) {
            Map<String, Integer> all = new LinkedHashMap<>(need);
            restoreNeed.forEach((item, n) -> all.merge(item, n, Integer::sum));
            need = all;
        }
        if (!siting && wantedTool != null) {
            Map<String, Integer> all = new LinkedHashMap<>(need);
            all.merge(wantedTool, 1, Math::max);
            need = all;
        }
        ledger().setNeed(need);
        return work;
    }

    void siteScaffold(Cell c) {
        siteScaffolds.add(c);
        siteScaffolded = true;
    }

    void siteScaffoldGone(Cell c) {
        siteScaffolds.remove(c);
    }

    /** Temporary blocks placed during SITE (excluding {@link BuildOptions#keepCells}) still standing. */
    Set<Cell> siteScaffolds() {
        if (siteScaffolds.isEmpty() || board.scaffolds().isEmpty()) return Set.of();
        Set<Cell> out = new HashSet<>();
        for (Cell c : siteScaffolds) {
            if (board.scaffolds().containsKey(c) && !options.keepCells().contains(c)) out.add(c);
        }
        return out;
    }

    /** Site temporary blocks still stand, or fallen drops from site scaffolding still wait to be picked up. */
    boolean siteCleanupLeft(long tick) {
        return !siteScaffolds().isEmpty() || siteScaffolded && fallen.open(tick);
    }

    /**
     * Until the clean-up of a wide site a scaffold that nobody gets to stays where it is: nothing is put up to take it
     * down. Two hundred of them under the floors of the mansion kept ten bodies looking for a way there, and the
     * job from coming to rest and shutting its doors.
     */
    private boolean scaffoldsWait() {
        return wide() && (phase == Phase.STRUCTURE || phase == Phase.DETAILS);
    }

    /** Held build scaffolds plus any temporary scaffold structures placed by currently walking workers. */
    Set<Cell> heldScaffolds(long tick) {
        Set<Cell> out = scaffolding.held(this, tick);
        if (walkScaffolds.isEmpty()) return out;
        Set<Cell> all = new HashSet<>(out);
        ArrayDeque<Cell> todo = new ArrayDeque<>();
        for (Set<Cell> cells : walkScaffolds.values()) todo.addAll(cells);
        while (!todo.isEmpty()) {
            Cell c = todo.poll();
            if (!board.scaffolds().containsKey(c) || !all.add(c)) continue;
            for (int[] d : SIX) todo.add(c.offset(d[0], d[1], d[2]));
        }
        return all;
    }

    /** What the pond fill leaves alone for crafting and smelting, cached until board, stock, lying or furnaces change. */
    private Map<String, Integer> siteReserve(Map<String, Integer> stock, Map<String, Integer> lying) {
        int furnaces = ledger().furnaces().cells().size();
        if (reserveVersion == board.version() && reserveOpenings == openings.version()
            && reserveBreakOuts == breakOuts.version() && reserveFurnaces == furnaces
            && reserveStock.equals(stock) && reserveLying.equals(lying)) {
            return siteReserve;
        }
        Map<String, Integer> available = stock;
        if (!lying.isEmpty()) {
            Map<String, Integer> combined = new TreeMap<>(stock);
            lying.forEach((item, n) -> combined.merge(item, n, Integer::sum));
            available = combined;
        }
        siteReserve = SmeltPlan.craftingReserve(ledger(), whole().unbuilt(), available);
        reserveVersion = board.version();
        reserveOpenings = openings.version();
        reserveBreakOuts = breakOuts.version();
        reserveStock = stock;
        reserveLying = lying;
        reserveFurnaces = furnaces;
        return siteReserve;
    }

    /** What the crew leaves alone for crafting and smelting (furnace cobblestone and smelted-item inputs). */
    Map<String, Integer> craftingReserve() {
        return phase == Phase.CLEANUP ? Map.of() : siteReserve(stock(), Map.of());
    }

    /**
     * The tool a body should go and get so that the breaks can be done, or null: some body carries what every such break
     * needs, or there is no such break.
     */
    String wantedTool() {
        return wantedTool;
    }

    /** The blocks that stand because nobody has the tool for them or can get it: cell -> "needs minecraft:...". */
    Map<Cell, String> toolless() {
        return toolless;
    }

    /**
     * A block stands where the template wants another or none, and is only set aside or not to be taken out: the plan leaves
     * those out, so it calls such a house finished. What is left of the scaffolding is told of by itself.
     */
    boolean wrongLeft(long tick) {
        for (Cell c : deferrals.active(tick)) {
            if (board.verdict(c) == Verdict.BREAK && !board.scaffolds().containsKey(c)) return true;
        }
        return phase != Phase.SITE && toolless.keySet().stream().anyMatch(c -> !board.scaffolds().containsKey(c));
    }

    /** Somebody at work can break the block in the cell with what they carry. */
    private boolean harvestable(Cell c) {
        return breakers().can(c);
    }

    /** {@link #harvestable} for a pass over many cells. */
    private BreakCheck breakers() {
        return new BreakCheck(reach(), () -> members.values().stream().map(Body::inventory).toList());
    }

    /** The body can break the block in the cell with what it carries (the bare hand where that harvests it). */
    boolean canBreak(com.vulpine.mcb.core.body.Inventory inventory, Cell c) {
        List<String> tools = Tools.harvesting(reach(), board.world().state(c));
        return tools.isEmpty() || Tools.carries(inventory, tools);
    }

    /**
     * A break the hand does not do needs a tool (the body refuses it {@code wrong_tool} without). Where some body
     * carries one it is that body's; where none does, the tool is to be got from the chests or made from what the crew
     * has ({@link #wantedTool}); where nobody can get it the break leaves the pool, with the tool named, so the job ends
     * with the reason instead of offering the cell again and again. A site is blocked on it.
     */
    private SiteTasks.Result withTools(SiteTasks.Result r, long tick) {
        Pool pool = withTools(r.pool(), tick);
        if (toolless.isEmpty() && wantedTool == null) return r;
        Map<String, Integer> need = new LinkedHashMap<>(r.need());
        if (wantedTool != null) need.merge(wantedTool, 1, Math::max);
        Map<Cell, String> blocked = new LinkedHashMap<>(r.audit().blocked());
        blocked.putAll(toolless);
        SiteTasks.Audit audit = toolless.isEmpty() ? r.audit()
            : new SiteTasks.Audit(SiteTasks.Stop.BLOCKED, blocked, r.audit().open(), r.audit().unknown());
        boolean borrowing = r.borrowing() && pool.tasks().stream().anyMatch(t -> t.kind() == BuildTask.Kind.BREAK);
        return new SiteTasks.Result(pool, audit, need, r.plan(), r.trees(), borrowing, r.collectDrops());
    }

    /** The wrong blocks of the house that nobody has, or gets, the tool for, with the tool. */
    private Map<Cell, String> stuck(long tick) {
        if (members.isEmpty() || board.count(Verdict.BREAK) == 0) return Map.of();
        boolean unopened = unopened();
        Map<Cell, String> out = new LinkedHashMap<>();
        BreakCheck breakers = breakers();
        for (Cell c : board.cells(Verdict.BREAK)) {
            if (breakers.can(c)) continue;
            List<String> tools = Tools.harvesting(reach(), board.world().state(c));
            if (obtainable(tools, unopened, tick) == null) out.put(c, needs(tools));
        }
        return out;
    }

    private static String needs(List<String> tools) {
        return "needs " + tools.getFirst();
    }

    private boolean unopened() {
        return ledger().containers().stream().anyMatch(c -> !c.known());
    }

    private Pool withTools(Pool pool, long tick) {
        wantedTool = null;
        toolless = Map.of();
        if (members.isEmpty()) return pool;
        boolean unopened = unopened();
        List<BuildTask> kept = new ArrayList<>();
        Map<Cell, String> none = new LinkedHashMap<>();
        BreakCheck breakers = breakers();
        for (BuildTask t : pool.tasks()) {
            if (t.kind() != BuildTask.Kind.BREAK || breakers.can(t.cell())) {
                kept.add(t);
                continue;
            }
            List<String> tools = Tools.harvesting(reach(), board.world().state(t.cell()));
            String get = obtainable(tools, unopened, tick);
            if (get != null) {
                kept.add(t);
                if (wantedTool == null) wantedTool = get;
                continue;
            }
            none.put(t.cell(), needs(tools));
        }
        toolless = none;
        return none.isEmpty() ? pool : new Pool(pool.version(), kept, pool.needs(), pool.needScaffoldItem());
    }

    private boolean anyEmptyForFill(Map<String, Integer> stock) {
        if (members.isEmpty()) return true;
        Map<String, Integer> filler = Fill.stock(SiteTasks.minus(stock, siteReserve), board.template());
        if (filler.isEmpty()) return true;
        return members.values().stream().anyMatch(b -> !carriesFiller(b, filler));
    }

    private boolean carriesFiller(Body body, Map<String, Integer> filler) {
        for (Map.Entry<String, Integer> e : filler.entrySet()) {
            if (e.getValue() > 0 && body.inventory().count(e.getKey()) > 0) return true;
        }
        return false;
    }

    boolean carriesFiller(Body body) {
        return carriesFiller(body, Fill.stock(SiteTasks.minus(stock(), siteReserve), board.template()));
    }

    boolean siteBorrowing() {
        return phase == Phase.SITE && siteResult != null && siteResult.borrowing();
    }

    boolean borrowing(String id, Body body) {
        if (!siteBorrowing()) return false;
        if (!carriesFiller(body)) borrowers.add(id);
        return borrowers.contains(id);
    }

    boolean collectSiteDrops(long tick) {
        if (phase != Phase.SITE) return false;
        work(tick);
        return siteResult != null && siteResult.collectDrops();
    }

    boolean waitingForSiteDrops(long tick) {
        return collectSiteDrops(tick) && siteDrops.waiting(tick);
    }

    boolean hasRoom(Inventory inv, String item) {
        if (inv.freeSlots() > 0) return true;
        int size = ledger().facts().stackSize(item);
        if (!inv.stacks().isEmpty()) {
            return inv.stacks().stream().anyMatch(s -> s.item().equals(item) && s.count() < size);
        }
        int held = inv.count(item);
        return held > 0 && held % size != 0;
    }

    /** The lowest tool of these that a body of the crew can get (an unopened chest may hold it), or null. */
    private String obtainable(List<String> tools, boolean unopened, long tick) {
        if (unopened) return tools.getFirst();
        for (String tool : tools) {
            for (String id : members.keySet()) {
                if (ledger().cannotGet(id, Map.of(tool, 1), tick).isEmpty()) return tool;
            }
        }
        return null;
    }

    /**
     * A fill cell set aside because a body stood in it is back as soon as nobody does: the site's bodies move
     * all the time, and waiting out the backoff idled the whole crew at the end of the bench.
     */
    private void releaseVacated(long tick) {
        for (Map<String, Object> d : deferrals.snapshot(tick)) {
            if (!"entity_in_way".equals(d.get("reason"))) continue;
            Cell c = Cell.parse((String) d.get("cell"));
            if (!bodyIn(c, null)) deferrals.release(c);
        }
    }

    /** A tower is up or still to go up: a plan stands, or a cell no stance reaches has not had its turn. */
    boolean towersPending(Set<Cell> deferred, long tick) {
        if (phase == Phase.SITE) {
            if (scaffolding.building()) return true;
            return stanceless(tick).stream().anyMatch(t -> !board.scaffolds().containsKey(t.cell())
                && scaffolding.pending(t.cell(), members.keySet()));
        }
        if (scaffolding.building() || openings.live() || breakOuts.live()) return true;
        // the tower a scaffold is taken down from holds nothing up
        for (Cell c : deferred) {
            if (deferrals.stanceless(c, tick) && towerPending(c) && !board.scaffolds().containsKey(c)) return true;
        }
        return false;
    }

    /** On a wide site no more bodies than this look for a tower to a cell before nothing waits for it any longer. */
    private static final int ENOUGH_LOOKED = 3;

    /**
     * Somebody may still put something up for the cell. On a small site each body looks for itself: one that is shut in, or far off, finds other towers.
     * On a wide one the redstone of the whole base waited until ten bodies had been to each of 44 cells (live, January 1).
     */
    private boolean towerPending(Cell c) {
        if (!wide()) return scaffolding.pending(c, members.keySet());
        if (members.keySet().stream().filter(m -> !scaffolding.pending(c, Set.of(m))).count() >= Math.min(ENOUGH_LOOKED, members.size())) return false;
        // who is floors away does not come for it ({@link ScaffoldMoves#comesFor}), and never looks: the tower's ten stood by 3,400 scaffolds for two fittings
        return members.entrySet().stream().anyMatch(m -> ScaffoldMoves.comesFor(this, m.getKey(), m.getValue().pose().cell(), c)
            && scaffolding.pending(c, Set.of(m.getKey())));
    }

    /** As {@link #towersPending}, of the cells a body would plan for now: what their layer waits for does not count. */
    boolean towerToCome(long tick) {
        return scaffolding.any() || stanceless(tick).stream().anyMatch(t -> towerPending(t.cell()));
    }

    /** As {@link #towerToCome}, for the cells of the structure alone. */
    boolean structureTowerToCome(long tick) {
        return scaffolding.building(this::awaited) || openings.live(this::awaited) || breakOuts.live(this::awaited)
            || stanceless(tick).stream().anyMatch(t -> t.structure() && !stuck(t.cell()) && towerPending(t.cell()));
    }

    /**
     * Layers over a missing block that wait for it on a wide site. With four, what a body on the floor under them reaches, bodies walked past
     * thousands of blocks to single ones far off.
     */
    private static final int LAYERS_HELD = 1;

    boolean wide() {
        return board.wide();
    }

    /**
     * Nobody finds a way to the cell ({@link Deferrals#stuck}), and the rest of a wide site does not wait for it. On a
     * small one it does: half a machine that already runs takes itself apart.
     */
    boolean stuck(Cell c) {
        return wide() && deferrals.stuck(c);
    }

    /** Since when each body that cannot walk out of where it stands has been there. */
    private final Map<String, Long> maroonedSince = new HashMap<>();
    /** Ticks a body may take to find its way out of a pocket before its share of the work goes to the others. */
    private static final long OUT_SOON = 200;
    private long maroonedAt;

    void marooned(String id, boolean is, long tick) {
        maroonedAt = tick;
        if (is) maroonedSince.putIfAbsent(id, tick);
        else maroonedSince.remove(id);
    }

    /**
     * The body has been shut in for a while: on a wide site nothing is kept for it. It held the logs that two cells at
     * the other end of the mansion were short of, and nobody else ever looked at them.
     */
    boolean keptIn(String id) {
        Long since = maroonedSince.get(id);
        return since != null && maroonedAt - since > OUT_SOON && wide() && maroonedSince.size() < members.size();
    }

    /**
     * Everybody stands idle, and what is left of the structure of a wide site holds up its details: they go in without
     * it, and once they are in as far as they go the doors do without the rest. False when nothing is held up any more.
     */
    boolean goOnWithoutStuck(Plan plan) {
        if (!wide()) return false;
        List<Cell> structure = plan.places().stream().filter(PlaceCell::structure).map(PlaceCell::cell).toList();
        List<Cell> others = plan.places().stream().filter(p -> !States.isDoor(p.state())).map(PlaceCell::cell).toList();
        return deferrals.stick(structure) || deferrals.stick(others);
    }

    /** Nobody finds anything to do in the part of a large build the plans look at: they look at more of it. */
    boolean lookFurther() {
        boolean more = rules.lookFurther() | wholeRules.lookFurther();
        if (more) deferrals.look();
        return more;
    }

    private boolean awaited(Cell c) {
        return structure(c) && !stuck(c);
    }

    /** An active tower of the crew holds the cell: its scaffold is the tower's, not one to take down. */
    private boolean towered(Cell c) {
        return scaffolding.ownerOf(c) != null;
    }

    private boolean structure(Cell c) {
        String state = board.template().cells().get(c);
        return state != null && States.isStructure(state);
    }

    /**
     * The layer tasks the job has set aside because no stance reaches them, as the rules see them with
     * nothing set aside (a deferred cell is given up in the plan, so its task is not in {@link #work}).
     */
    List<BuildTask> stanceless(long tick) {
        Set<Cell> active = deferrals.active(tick);
        if (active.isEmpty()) return new ArrayList<>();
        if (phase == Phase.SITE) return siteStanceless(active, tick);
        TaskSource source = sources.get(phase);
        if (source == null) return new ArrayList<>();
        List<BuildTask> out = new ArrayList<>();
        boolean wait = scaffoldsWait();
        BreakCheck breakers = breakers();
        for (BuildTask t : source.tasks(whole(), board, c -> false, false, this::towered).tasks()) {
            // a scaffold to put up is no reason for one; somebody else's block in the drawing's way is, up a wall or walled in
            // and in the clean-up a few looks are enough: a tower for one goes up beside the next one nobody gets to
            // but not before somebody has tried to dig in to it: two bots at work beside the last one in a shaft looked at it thrice within a second
            boolean given = stuck(t.cell()) && (phase != Phase.CLEANUP || digIns.tried(t.cell()));
            if ((wait || given || waysOutLeft.kept().contains(t.cell())) && t.kind() == BuildTask.Kind.BREAK && board.scaffolds().containsKey(t.cell())
                && !instead(t.cell()) && (wait && !keepsOpen(t.cell()) || !board.sealedAir().contains(t.cell()))) continue; // out of a closed gap it comes through the floor, one by one
            if (t.kind() != BuildTask.Kind.SCAFFOLD && !t.reachOnly() && deferrals.stanceless(t.cell(), tick)
                && (t.kind() != BuildTask.Kind.BREAK || board.scaffolds().containsKey(t.cell()) || breakers.can(t.cell()))) out.add(t);
        }
        if (wide() && phase != Phase.CLEANUP) for (BuildTask t : groundToFill(stock())) if (deferrals.stanceless(t.cell(), tick)) out.add(t);
        return out;
    }

    /** A block beside it is still to go in, and would shut it in: it waits for the scaffold to go. */
    boolean keepsOpen(Cell c) {
        for (int[] d : SIX) if (board.verdict(c.offset(d[0], d[1], d[2])) == Verdict.PLACE) return true;
        return false;
    }

    /** A block of the drawing goes there: what stands there now is no leftover that may stay. */
    private boolean instead(Cell c) {
        String drawn = board.template().cells().get(c);
        return drawn != null && !BlockState.isAir(drawn);
    }

    private List<BuildTask> siteStanceless(Set<Cell> active, long tick) {
        List<Cell> candidates = new ArrayList<>();
        for (Cell c : active) if (deferrals.stanceless(c, tick)) candidates.add(c);
        if (candidates.isEmpty()) return new ArrayList<>();
        Set<Cell> keep = ownInSite();
        List<BuildTask> out = new ArrayList<>();
        BreakCheck breakers = breakers(); // for each cell anew it read every bag: a second a tick at a hole with 2,000 of them (the dome, simulator)
        for (BuildTask t : site.stancelessBreaks(board.world(), keep, candidates, felling::open)) {
            if (breakers.can(t.cell())) {
                out.add(t);
            }
        }
        Set<Cell> cleanup = siteScaffolds();
        if (!cleanup.isEmpty()) {
            int rank = 0;
            for (Cell c : candidates) {
                if (cleanup.contains(c)) {
                    out.add(new BuildTask(BuildTask.Kind.BREAK, c, null, null, Map.of(),
                        Zones.zoneOf(board.template(), c), false, rank++, false, false, false, false));
                }
            }
        }
        return out;
    }

    private Stock obtainable(Map<String, Integer> stock) {
        return Stock.of(stock, item -> reach().harvests(item, stock.keySet()));
    }

    /** The plan with nothing set aside but the blocks that are out: for another block, or to let a body out. */
    Plan whole() {
        Map<String, Integer> stock = stock();
        if (whole == null || !standsAt(wholeVersion, wholeTick, workAt) || wholeOpenings != openings.version()
            || wholeBreakOuts != breakOuts.version() || wholeStuck != deferrals.stuckVersion() || !wholeStock.equals(stock)) {
            Set<Cell> out = new HashSet<>(openings.held());
            out.addAll(breakOuts.held());
            whole = wholeRules.plan(obtainable(stock), out, board.scaffolds().keySet());
            wholeVersion = board.version();
            wholeTick = workAt;
            wholeOpenings = openings.version();
            wholeBreakOuts = breakOuts.version();
            wholeStuck = deferrals.stuckVersion();
            wholeStock = stock;
        }
        return whole;
    }

    /** {@link #whole()}, on a wide site up to {@link #WHOLE_FOR} ticks old as long as no block is out that was in: for what is asked each tick. */
    Plan whole(long tick) {
        if (wide() && whole != null && wholeOpenings == openings.version() && tick - wholeAt < WHOLE_FOR) return whole;
        wholeAt = tick;
        return whole();
    }

    private Map<Zone, ZoneLeft> zones(Plan plan) {
        // Once every chest has been looked in, a structure cell the job is short for is not coming: it
        // must not keep the zone's details from being fetched (one oak slab short of house-large kept a
        // wing's anvil, stonecutter and pane in the chest while its body stood idle).
        return zoneKeeper.of(plan, ledger().containers().stream().allMatch(CrewStock.Container::known));
    }

    /** The zone a task works in; breaks and uses carry none, so it is the zone of their cell. */
    Zone zoneOf(BuildTask t) {
        return t.zone() != null ? t.zone() : Zones.zoneOf(board.template(), t.cell());
    }

    /** A body put up {@code part}, as much of one of the template's fixtures as could be had; {@code now} is there. */
    void hung(Fixture part, Fixture now) {
        for (Fixture f : board.contents().lacking()) if (f.bare().equals(part.bare())) board.hung(f, now);
    }

    /** Job-wide stock: what every member carries plus what the ledger knows the chests hold. */
    Map<String, Integer> stock() {
        Map<String, Integer> out = new TreeMap<>(ledger().stored());
        carried().forEach((item, n) -> out.merge(item, n, Integer::sum));
        if (haul.up()) haul.carried(members.values()).forEach((item, n) -> out.merge(item, n, Integer::sum));
        return out;
    }

    /**
     * The items of every cell not built yet, those set aside and those the plan has given up for now among them, and
     * what its containers still take.
     */
    Set<String> unbuilt() {
        Set<String> out = new HashSet<>();
        for (Cell c : board.contents().open()) out.addAll(board.contents().cost(c).keySet());
        for (Fixture f : board.contents().lacking()) out.addAll(f.cost(board.contents().now(f)).keySet());
        board.template().cells().forEach((c, state) -> {
            if (board.verdict(c) == Verdict.OK) return;
            out.addAll(Materials.uses(state, board.facts()));
            CellData data = board.template().data().get(c);
            if (data != null) out.addAll(Materials.cost(state, data, board.facts()).keySet());
        });
        return out;
    }

    /**
     * Nobody has anything to do while cells wait to fill from the sources beside them: water takes ticks for that,
     * not seconds, so something keeps it away and they are poured by hand. False when no cell waits so.
     */
    boolean pourUnfilled(Plan plan) {
        List<Cell> dry = plan.pours().stream().filter(p -> p.status() == PourCell.Status.FILLS).map(PourCell::cell).toList();
        if (dry.isEmpty()) return false;
        pourAnyway.addAll(dry);
        rules.pourAnyway(pourAnyway);
        wholeRules.pourAnyway(pourAnyway);
        work = null;
        whole = null;
        return true;
    }

    /** Something was used on the block there: a plant that nothing helps gets no more of it. */
    void tended(BuildTask t) {
        if (!t.state().equals(board.world().state(t.cell()))) {
            fruitless.remove(t.cell());
        } else if (fruitless.merge(t.cell(), 1, Integer::sum) >= BARREN_AFTER && barren.add(t.cell())) {
            ctx.hub().emit(jobId, "job_barren", Map.of("cell", t.cell().text(), "state", t.state()));
            tellBarren();
        }
    }

    /**
     * A repeater that is to be locked, or its lock, waits for the other, what powers a machine for the rest of it, and TNT for
     * everything; but not once nobody has had anything else to do for a while: the power a latch waits for may come from a
     * lever that is thrown last. A crew that has nothing to do because the machine's parts are still to be gotten waits on.
     */
    void orderLatches(long idleTicks, long tick) {
        if (late.isEmpty() && drawnIn.isEmpty()) return;
        // for good: a body that sets out for one of them is not idle any more
        if (idleTicks >= LATCH_WAIT) {
            Set<String> lacking = work(tick).plan().shortfall().keySet();
            List<Cell> due = heldBack.stream().filter(c -> idleTicks >= (machines.early(c) ? LATCH_WAIT : LATCH_WAIT + LATCH_REST / 2)
                && !machines.settling(c) && !toCome(c, lacking)
                && !(rails.early(c) && (rails.toCome(lacking) || idleTicks < RAIL_WAIT && rails.goOn(tick)))).toList();
            // the next in turn only once nobody could do anything with these
            if (!due.isEmpty() && tick - letIn >= LATCH_WAIT) {
                freed.addAll(machines.next(due));
                letIn = tick;
            }
        }
        relay();
        Set<Cell> early = new HashSet<>();
        machines.look(c -> board.verdict(c) == Verdict.PLACE || board.verdict(c) == Verdict.BREAK, c -> board.verdict(c) != Verdict.OK, tick);
        boolean only = board.count(Verdict.PLACE) == tnt.stream().filter(c -> board.verdict(c) == Verdict.PLACE).count()
            && board.count(Verdict.USE) + board.count(Verdict.BREAK) + board.count(Verdict.POUR) + board.count(Verdict.TEND) == 0;
        for (Cell c : late) {
            // a rail that comes out is held already: its place is not to be filled before the last of them is out
            if (board.verdict(c) == Verdict.BREAK && rails.early(c)) early.add(c);
            if (board.verdict(c) == Verdict.PLACE && !freed.contains(c) && (latches.early(c) || rails.early(c) || machines.early(c) || !only && tnt.contains(c))) early.add(c);
        }
        rails.help(tick);
        // never where it would go off at once, and take the build with it
        early.addAll(live());
        // put down under power that the drawing has not, it shoots out, and its head stands where something else is drawn
        for (Cell c : drawnIn) if (board.verdict(c) == Verdict.PLACE && !freed.contains(c) && powered(c, board.world()) && !powered(c, board.template().cells()::get)) early.add(c);
        if (early.equals(heldBack)) return;
        heldBack = early;
        rules.holdBack(early);
        wholeRules.holdBack(early);
        work = null;
        whole = null;
    }

    /**
     * Somebody digs in to the cell, so nothing holds it or what goes in with it any more. His way leads through parts of the same machine, and with them
     * out its power would have to wait for them: he put them back and came again, for hours (live base, January 1).
     */
    void dugInFor(Cell c) {
        dugFor.removeIf(d -> board.verdict(d) == Verdict.OK);
        if (dugFor.add(c)) {
            rules.dugFor(dugFor);
            wholeRules.dugFor(dugFor);
            work = null;
            whole = null;
        }
        if (!late.contains(c)) return;
        freed.add(c);
        for (Cell near : machines.with(c)) if (!heldBack.contains(near)) freed.add(near);
    }

    /** Something the cell waits for is idle for want of a material alone, so it still comes, or the build ends without it. */
    private boolean toCome(Cell c, Set<String> lacking) {
        return !lacking.isEmpty() && machines.awaits(c, left -> board.verdict(left) != Verdict.OK).stream()
            .anyMatch(left -> Materials.uses(board.template().cells().get(left), board.facts()).stream().anyMatch(lacking::contains));
    }

    /** What waits for the rest of a machine, or for all the rest, as of now. */
    Set<Cell> held() {
        return heldBack;
    }

    boolean held(Cell c) {
        return heldBack.contains(c);
    }

    /** The cells of TNT still to come that power reaches as things stand. */
    List<Cell> live() {
        return tnt.stream().filter(c -> board.verdict(c) == Verdict.PLACE && powered(c, board.world())).toList();
    }

    private boolean powered(Cell c, WorldView in) {
        return Power.reaches(c, in, s -> board.facts().of(States.parse(s).name()).fullCube());
    }

    /**
     * All is built: true while the locked repeaters are still looked at, once the circuits are at rest, and one that
     * remembers the wrong signal comes out again, or what locks it does.
     */
    boolean latchesLeft(long tick) {
        if (relay()) return true;
        if (latches.none() || resets >= MAX_RESETS) return false;
        if (restedAt < 0) restedAt = tick + LATCH_REST;
        if (tick < restedAt) return true;
        restedAt = -1;
        List<Cell> wrong = latches.wrong();
        if (wrong.isEmpty()) return false;
        resets++;
        board.takeOut(wrong);
        return true;
    }

    /** Rails that lie wrong when all of theirs are in come out at once and go in in their order: later a cart stands on them. */
    private boolean relay() {
        if (relays >= MAX_RESETS) return false;
        List<Cell> wrong = rails.wrong();
        if (wrong.isEmpty()) return false;
        relays++;
        freed.removeAll(rails.parts());
        board.takeOut(wrong);
        return true;
    }

    private void tellBarren() {
        rules.barren(barren);
        wholeRules.barren(barren);
        work = null;
        whole = null;
    }

    /** The plants that got bone meal enough and did not grow: for the saved job. */
    Set<Cell> barren() {
        return barren;
    }

    /** An earlier run of the job found that nothing helps these. */
    void restoreBarren(Collection<Cell> cells) {
        barren.addAll(cells);
        tellBarren();
    }

    /** The cells where something is still to be used and nothing is now, and why, as of the last {@link #work}. */
    Map<Cell, String> notTended() {
        Map<Cell, String> out = new LinkedHashMap<>();
        if (phase == Phase.SITE || work == null) return out;
        for (TendCell t : work.plan().tends()) {
            if (t.status() != TendCell.Status.READY) out.put(t.cell(), t.status().name().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** The template wants a fire or a portal there. */
    boolean burns(Cell c) {
        int i = board.index(c);
        return i >= 0 && Tend.struck(States.parse(board.target(i)));
    }

    /**
     * Nobody can do anything more while exact items are missing (a named tool, a patterned banner): they are the owner's
     * to bring, so what takes them is left out of the build from now on, and the rest of it goes on. True once, the first
     * time there is such an item.
     */
    boolean leaveSpecials(Plan plan) {
        if (specialsLeft) return false;
        Map<String, Integer> stock = stock();
        if (ItemKey.exactOnly(plan.unbuilt()).entrySet().stream().noneMatch(e -> stock.getOrDefault(e.getKey(), 0) < e.getValue())) return false;
        specialsLeft = true;
        rules.leaveSpecials();
        wholeRules.leaveSpecials();
        work = null;
        whole = null;
        return true;
    }

    /** The cells left out of the build for want of a special item, as of the last {@link #work}. */
    Set<Cell> leftOut() {
        return rules.leftOut();
    }

    /** The cells left out with a missing special block because they hang on it. */
    List<Cell> heldBySpecials() {
        Set<Cell> out = new TreeSet<>(rules.leftOut());
        for (SpecialItems.Missing m : specials.missing()) out.remove(m.cell());
        return List.copyOf(out);
    }

    private Map<String, Integer> carried() {
        Map<String, Integer> out = new TreeMap<>();
        for (Body b : members.values()) b.inventory().counts().forEach((item, n) -> out.merge(item, n, Integer::sum));
        return out;
    }

    /**
     * What an idle decision of {@code self} rests on besides its work, its assignment, where it stands and the avoided
     * (cell, stand) pairings it hit: who holds what, where the others are, and what is spoken for in the chests. A
     * body with nothing to do decides again when this changes, not every so often.
     */
    List<Object> around(String self, long tick) {
        List<Object> out = new ArrayList<>();
        for (String kind : CLAIMS) out.add(claims().ofKind(kind, tick));
        for (Body b : members.values()) if (!b.id().equals(self)) out.add(b.pose().cell());
        out.add(ledger().reservations(tick).stream().map(r -> List.of(r.body(), r.cell(), r.item(), r.count())).toList());
        out.add(supplies.waitsForChest(self, tick));
        out.add(supplies.old(tick));
        out.add(supplies.mayLookRound(tick));
        out.add(wantedByOthers(self));
        out.add(Set.copyOf(moving)); // a door held shut for a body under way is let go when it stops
        out.add(Set.copyOf(active));
        return out;
    }

    /** {@code self} walked for no cell and did not reach {@code stand}: not asked for again until the world changes. */
    void deadEnd(String self, Cell stand) {
        Map<Cell, Long> mine = deadEnds.computeIfAbsent(self, k -> new HashMap<>());
        long now = board.version();
        mine.values().removeIf(v -> v != now);
        mine.put(stand, now);
    }

    /** A walk of {@code self} for no cell failed to reach {@code stand} and no block has changed since. */
    boolean atDeadEnd(String self, Cell stand) {
        Map<Cell, Long> mine = deadEnds.get(self);
        if (mine == null) return false;
        Long at = mine.get(stand);
        return at != null && at == board.version();
    }

    /** {@code self} has no way to its work to keep clear any more. */
    void clearWants(String self) {
        wants.remove(self);
    }

    /** {@code self} cannot walk to its work while another body stands on {@code way}: the cells are asked to be left. */
    void want(String self, Set<Cell> way) {
        wants.put(self, Set.copyOf(way));
    }

    /** The walk the job last sent the body on, whatever for. */
    void sent(String self, Action walk) {
        walks.put(self, walk);
    }

    /**
     * Somebody stands in the way of the body's walk: the crew is asked to leave the way, as a player says "let me
     * through". A builder with nothing to do stood on a ledge for two minutes in front of the one who had the last block
     * and waited for it there. Beside the next steps nobody stays either: from there one is still shoved off a ledge.
     */
    void askThrough(String self) {
        Action walk = walks.get(self);
        List<Cell> way = walk == null || walk.status().terminal() ? List.of() : walk.heldUp();
        if (way.equals(askedThrough.getOrDefault(self, List.of()))) return;
        askedThrough.put(self, way);
        if (way.isEmpty()) return;
        Set<Cell> free = new HashSet<>(way);
        for (Cell c : way.subList(0, Math.min(NEXT_STEPS, way.size()))) {
            for (int[] d : SIX) if (d[1] == 0) free.add(c.offset(d[0], 0, d[2]));
        }
        free.addAll(bodiesOn(self, List.copyOf(free))); // who has only the head in the way is asked by the feet
        want(self, free);
    }

    /**
     * Where a body with nothing to do waits with the others, as players stand together by the chests: a free spot on the
     * ground a few steps from the material chest nearest the house, clear of the house and of anybody's way. Null when it is
     * there already, and when there is no such chest within {@link #MEETING_FAR}.
     */
    Cell meetingStand(String self, Cell feet, long tick) {
        Box house = BuildBoard.box(board.template());
        List<Cell> unreachable = supplies.unreachableChests();
        Cell chest = ledger().containers().stream().map(CrewStock.Container::cell)
            .filter(c -> house.near(c, Supplies.HERE) && board.index(c) < 0 && !unreachable.contains(c))
            .min(Comparator.comparingLong((Cell c) -> outside(house, c)).thenComparing(Comparator.naturalOrder())).orElse(null);
        if (chest == null || flat(chest, feet) > MEETING_FAR) return clearing() ? lastWays.down(self) : null;
        // from the floors of a tower nobody goes down to wait, but for the last scaffolds to come down after him
        if (wide() && !clearing() && Trips.far(feet, chest)) return null;
        if (flat(chest, feet) <= MEETING + 1 && Math.abs(chest.y() - feet.y()) <= 1) return null;
        Set<Cell> taken = taken(self, tick), wanted = wantedByOthers(self);
        List<Cell> stands = new ArrayList<>();
        for (int x = -MEETING; x <= MEETING; x++) {
            for (int z = -MEETING; z <= MEETING; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) < 2) continue; // whoever comes for materials gets to the chest
                for (int y = -1; y <= 1; y++) {
                    Cell c = chest.offset(x, y, z);
                    boolean under = c.x() >= house.min().x() && c.x() <= house.max().x() && c.z() >= house.min().z() && c.z() <= house.max().z();
                    if (!under && !taken.contains(c) && !wanted.contains(c) && reach().world().standable(c)) stands.add(c);
                }
            }
        }
        return stands.stream().min(Comparator.comparingLong((Cell c) -> chest.distanceSquared(c))
            .thenComparing(Comparator.comparingLong((Cell c) -> feet.distanceSquared(c))).thenComparing(Comparator.naturalOrder())).orElse(null);
    }

    private static int flat(Cell a, Cell b) {
        return Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z()));
    }

    /** How far out from the house the cell is, squared. */
    private static long outside(Box house, Cell c) {
        return c.distanceSquared(new Cell(Math.clamp(c.x(), house.min().x(), house.max().x()),
            Math.clamp(c.y(), house.min().y(), house.max().y()), Math.clamp(c.z(), house.min().z(), house.max().z())));
    }

    /** The cells other bodies ask to have left free. */
    Set<Cell> wantedByOthers(String self) {
        Set<Cell> out = new HashSet<>();
        wants.forEach((who, cells) -> {
            if (!who.equals(self)) out.addAll(cells);
        });
        return out;
    }

    /** The cells the other bodies of the crew stand in (feet and head). */
    Set<Cell> bodyCellsOfOthers(String self) {
        Set<Cell> out = new HashSet<>();
        for (Body b : members.values()) {
            if (b.id().equals(self)) continue;
            Cell feet = b.pose().cell();
            out.add(feet);
            out.add(feet.offset(0, 1, 0));
        }
        return out;
    }

    /** The feet cells of the other bodies that stand (feet or head) on one of these cells. */
    Set<Cell> bodiesOn(String self, List<Cell> cells) {
        Set<Cell> out = new HashSet<>();
        for (Body b : members.values()) {
            if (b.id().equals(self)) continue;
            Cell feet = b.pose().cell();
            if (cells.contains(feet) || cells.contains(feet.offset(0, 1, 0))) out.add(feet);
        }
        return out;
    }

    /** Cells another body stands in (feet and head) or holds as its standing spot. */
    Set<Cell> taken(String self, long tick) {
        Set<Cell> out = new HashSet<>();
        for (Body b : members.values()) {
            if (b.id().equals(self)) continue;
            Cell feet = b.pose().cell();
            out.add(feet);
            out.add(feet.offset(0, 1, 0));
            for (ClaimKey k : claims().keysOf(b.id(), tick)) {
                if (k.kind().equals(ClaimKey.STAND)) out.add(Cell.parse(k.value()));
            }
        }
        // Nobody stands in a cell below the ground layer that the site still has to fill: a body at the bottom
        // of a two-deep hole cannot step out again. One step down is fine: that is the surface it made itself
        // (Python's _may_fill_from: work from the lower layer you laid, never fill your own level). A cell of a
        // pond is no such hole: a body in it swims up to the surface and out, so it may wade in (run
        // 20261206T234246389807Z: a seagrass on the pond's floor, the last cut, was out of reach from its bank).
        if (phase == Phase.SITE && siteResult != null) {
            int ground = site.site().groundY();
            for (Cell f : siteResult.plan().fills()) if (f.y() < ground && !swimsOut(f, ground)) out.add(f);
        }
        return out;
    }

    /** Water from {@code feet} up to the ground layer's underside: a body there rises to the surface and climbs out. */
    private boolean swimsOut(Cell feet, int ground) {
        for (int y = feet.y(); y < ground; y++) {
            String state = board.world().state(new Cell(feet.x(), y, feet.z()));
            if (!States.isWet(state) || States.parse(state).name().equals("minecraft:lava")) return false;
        }
        return true;
    }

    /**
     * A body's box is half this wide and this tall: a player's 0.6 by 1.8 and a margin, so that a box the game counts as
     * over a cell's edge is never missed to rounding. Centred in its cell (feet at +0.5) it is strictly inside it.
     */
    static final double BODY_HALF = 0.305, BODY_HEIGHT = 1.805;

    /** The body's box meets the cell's: a block placed there would be placed into the body. */
    static boolean overlaps(Pose p, Cell c) {
        return p.x() + BODY_HALF > c.x() && p.x() - BODY_HALF < c.x() + 1
            && p.y() + BODY_HEIGHT > c.y() && p.y() < c.y() + 1
            && p.z() + BODY_HALF > c.z() && p.z() - BODY_HALF < c.z() + 1;
    }

    /** Every cell the body's box meets (its feet's and head's, and those its box reaches over the edge of). */
    static List<Cell> bodyCells(Pose p) {
        List<Cell> out = new ArrayList<>();
        for (int x = (int) Math.floor(p.x() - BODY_HALF); x <= (int) Math.floor(p.x() + BODY_HALF); x++) {
            for (int y = (int) Math.floor(p.y()); y <= (int) Math.floor(p.y() + BODY_HEIGHT); y++) {
                for (int z = (int) Math.floor(p.z() - BODY_HALF); z <= (int) Math.floor(p.z() + BODY_HALF); z++) {
                    Cell c = new Cell(x, y, z);
                    if (overlaps(p, c)) out.add(c);
                }
            }
        }
        return out;
    }

    /**
     * Some body's box meets the cell (a block cannot go there): that of a body of the job, or of any other player.
     * {@code exceptBodyId} is a body that does not count (it is leaving), null when every body does.
     */
    boolean bodyIn(Cell c, String exceptBodyId) {
        for (Body b : members.values()) {
            if (exceptBodyId != null && exceptBodyId.equals(b.id())) continue;
            if (overlaps(b.pose(), c)) return true;
        }
        return ctx.occupied().test(c, exceptBodyId);
    }
}
