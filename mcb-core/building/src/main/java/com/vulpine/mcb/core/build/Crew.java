package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceRules;
import com.vulpine.mcb.core.build.order.PlaceStatus;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.Pool;
import com.vulpine.mcb.core.build.order.Stock;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.trees.Tree;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.build.site.Fill;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.item.DropTable;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Loot;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    /** The ready work at one moment: the plan, its pool, the plan's cells by position, what each zone has left and the cells the pool has a task for. */
    record Work(Plan plan, Pool pool, Map<Cell, PlaceCell> cells, Map<Zone, ZoneLeft> zones, Set<Cell> poolCells,
                List<Assignment.Want> wants, Map<Column, Integer> left) {}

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
    final BuildContext ctx;
    final BuildOptions options;
    final Deferrals deferrals = new Deferrals();
    /** The way each body that found its stand held by another means to walk: what stands on it makes room. */
    private final Map<String, Set<Cell>> wants = new HashMap<>();
    /**
     * For each body, the stands its walks for no cell (stepping off a cell, surveying) failed to reach, with the
     * board version they failed at: no such walk asks for the stand again until a block changes.
     */
    private final Map<String, Map<Cell, Long>> deadEnds = new HashMap<>();
    final ScaffoldPlans scaffolding = new ScaffoldPlans();
    final Openings openings = new Openings(this);
    final BreakOuts breakOuts = new BreakOuts(this);
    final Supplies supplies = new Supplies(this);
    final Waits waits = new Waits(this);
    private final PlaceRules rules;
    /** What another running job owns in this job's dimension: the same answer for every walk of the job. */
    private final Predicate<Cell> others;
    private final Map<Phase, TaskSource> sources;
    final Felling felling = new Felling(this);
    /** The ground the job's own walks dug out round the house: filled in cleanup. */
    final Restores restores;
    /** Scaffolding a tower let fall, followed until it is picked up. */
    final Fallen fallen;
    /** Filler items broken during SITE (hill dirt and site cuts), followed until picked up for holes. */
    final Fallen siteDrops;
    private final SiteTasks site;
    private SiteTasks.Result siteResult;
    private String siteTool;
    private final Map<String, Body> members = new LinkedHashMap<>();
    private final Set<String> borrowers = new HashSet<>();
    private Phase phase = Phase.SITE;
    private Work work;
    private long workVersion = -1;
    private long workGeneration = -1;
    private Phase workPhase;
    private long workPlans = -1;
    private long workTrees = -1;
    private long workOpenings = -1;
    private long workBreakOuts = -1;
    private long workRestores = -1;
    private Map<String, Integer> workLying = Map.of();
    private boolean workAnyEmpty;
    /** Nothing is left to do (of the structure; at all) in the work as it is. */
    private List<Boolean> quiet = List.of(false, false);
    private Set<Cell> reserved;
    private Set<Cell> guarded;
    /** Counts the times {@link #reserved} was rebuilt: the rules made from it are good while it stands. */
    private long reservedVersion;
    /** The walk rules last made, and what they were made from: the cells they protect and what they keep back. */
    private WalkRules walkRules;
    private long ruledVersion = -1;
    private Map<String, Integer> ruledItems;
    private long ruledBoard = -1;
    /** The container blocks {@link #guarded} and {@link #reserved} were last built with. */
    private Set<Cell> guardedBoxes;
    /** A tick began since the containers were last read: the next ask reads them again, once. */
    private boolean boxesStale = true;
    /** {@link SupplyLedger#containersVersion} when they were last read: a container learned since is read at once. */
    private long boxesVersion = -1;
    private final Map<String, Walking> walking = new HashMap<>();
    private Map<String, Integer> workStock = Map.of();
    private int plans;
    private Plan whole;
    private long wholeVersion;
    private long wholeOpenings;
    private long wholeBreakOuts;
    private Map<String, Integer> wholeStock = Map.of();

    Crew(String jobId, BuildBoard board, BuildContext ctx, BuildOptions options, Map<Phase, TaskSource> sources) {
        this.jobId = jobId;
        this.board = board;
        this.ctx = ctx;
        this.options = options;
        this.sources = sources;
        this.rules = new PlaceRules(board);
        this.others = cell -> ctx.hub().ownedByOther(jobId, ctx.dimension(), cell);
        // the site is not a TaskSource: its tasks depend on the job's stock and deferrals, which a source is not given
        this.site = new SiteTasks(board.template(), options.margin(), reserved());
        this.restores = new Restores(board, Site.of(board.template(), options.margin()));
        Set<String> uses = new HashSet<>();
        board.template().cells().values().stream().distinct()
            .forEach(state -> uses.addAll(Materials.cost(state, board.facts()).keySet()));
        this.fallen = new Fallen(ctx.drops(), ctx.reach()::world, gone -> Materials.cost(gone, board.facts()).keySet()
            .stream().filter(uses::contains).toList());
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
        return phase == Phase.SITE && siteResult != null ? siteResult.audit().blocked() : Map.of();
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

    boolean siteHasFills() {
        return phase == Phase.SITE && siteResult != null && !siteResult.plan().fills().isEmpty();
    }

    boolean fillAt(Cell cell) {
        return siteHasFills() && siteResult.plan().fills().contains(cell);
    }

    boolean occupiedTarget(long tick) {
        return work(tick).pool().tasks().stream().anyMatch(t ->
            (t.kind() == BuildTask.Kind.PLACE || t.kind() == BuildTask.Kind.SCAFFOLD) && bodyIn(t.cell(), null));
    }

    ClaimTable claims() {
        return ctx.claims();
    }

    SupplyLedger ledger() {
        return ctx.ledger();
    }

    WorkReach reach() {
        return ctx.reach();
    }

    void phase(Phase p) {
        phase = p;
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

    void remove(String id) {
        walking.remove(id);
        members.remove(id);
        borrowers.remove(id);
        deadEnds.remove(id);
        scaffolding.drop(id);
        supplies.gone(id);
        breakOuts.gone(id);
    }

    /** Another running job owns the cell. */
    boolean ownedByOther(Cell c) {
        return others.test(c);
    }

    /** How many of the item the job has beyond what it still has to place. */
    int spare(String item) {
        return stock().getOrDefault(item, 0) - whole().unbuilt().getOrDefault(item, 0);
    }

    /**
     * Cells the job must not edit: its protected cells and every block of the crew's containers it reads,
     * which come and go as the crew learns of them (a chest it fetches from is kept standing like a supply chest).
     */
    Set<Cell> guarded() {
        refresh();
        return guarded;
    }

    /** Cells no scaffold may use: what the template builds (not its air) and what the job must not edit. */
    Set<Cell> reserved() {
        refresh();
        return reserved;
    }

    /** A new tick of the job: what the crew's containers are is read again on the next ask, and only then. */
    void newTick() {
        boxesStale = true;
    }

    /**
     * Rebuilds both sets in place when the containers change: the site keeps the reserved set it was given.
     * The containers are read at most once a tick (every cell a walk or the hub asks about would read them all),
     * and at once when the crew learns of a new one, or loses one, in between.
     */
    private void refresh() {
        if (reserved != null && !boxesStale && ctx.ledger().containersVersion() == boxesVersion) return;
        boxesStale = false;
        Set<Cell> boxes = ctx.ledger().containerCells();
        boxesVersion = ctx.ledger().containersVersion(); // after the read: settling it may drop a broken one
        if (reserved != null && boxes.equals(guardedBoxes)) return;
        guardedBoxes = boxes;
        reservedVersion++;
        guarded = new TreeSet<>(options.protectedCells());
        guarded.addAll(boxes);
        if (reserved == null) reserved = new TreeSet<>(); // in cell order: every walk copies it
        else reserved.clear();
        reserved.addAll(guarded);
        board.template().cells().forEach((c, state) -> {
            if (!com.vulpine.mcb.core.build.rules.States.AIR.contains(com.vulpine.mcb.core.build.rules.States.parse(state).name())) reserved.add(c);
        });
    }

    /**
     * What the job adds to a walk of any of its bodies: what it builds and protects is not edited, nor is what
     * another running job owns (asked live), and what it still has to place is not spent on the way. The rules copy
     * the protected cells (a template's worth) so they are made again only when those cells or what is still to
     * place change, not at every walk: every walk between hands out the same object. Leaves grown into a cell of the
     * house are not protected: they are cut like any leaves. The house's own blocks are never priced for a walk to
     * break: a body walled in breaks out through them only as the last resort ({@link BreakOut}).
     */
    WalkRules walkRules(long tick) {
        Set<Cell> cells = reserved();
        Map<String, Integer> items = work(tick).plan().unbuilt();
        long boardVersion = board.version();
        if (walkRules != null && ruledVersion == reservedVersion && ruledBoard == boardVersion && items.equals(ruledItems)) {
            return walkRules;
        }
        Set<Cell> kept = new TreeSet<>();
        for (Cell c : cells) if (guarded.contains(c) || !grownIn(c)) kept.add(c);
        // a change elsewhere in the watch box (a walk's own dig, a block of the house going in) keeps the object
        if (walkRules == null || ruledVersion != reservedVersion || !items.equals(ruledItems)
            || !kept.equals(walkRules.protectedCells())) {
            walkRules = WalkRules.OPEN.withProtected(kept).withReserved(items).withOthers(others);
        }
        ruledVersion = reservedVersion;
        ruledBoard = boardVersion;
        ruledItems = items;
        return walkRules;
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
    Work work(long tick) {
        if (phase == Phase.SITE) {
            releaseVacated(tick);
            siteDrops.look(tick);
        }
        Map<String, Integer> stock = stock();
        Map<String, Integer> lying = phase == Phase.SITE ? siteDrops.lyingCounts(tick) : Map.of();
        boolean anyEmpty = phase == Phase.SITE && anyEmptyForFill(stock);
        List<Object> rest = List.of(board.version(), stock, quiet);
        scaffolding.settledAt(rest);
        openings.askedAt(rest);
        openings.review(tick);
        breakOuts.review(tick);
        restores.review();
        Set<Cell> deferred = deferrals.active(tick);
        deferred.addAll(openings.held());
        deferred.addAll(breakOuts.held());
        long generation = deferrals.generation();
        if (work != null && workVersion == board.version() && workGeneration == deferrals.generation()
            && workPhase == phase && workStock.equals(stock) && workPlans == scaffolding.version()
            && workTrees == felling.version() && workOpenings == openings.version() && workBreakOuts == breakOuts.version()
            && workRestores == restores.version() && workLying.equals(lying) && workAnyEmpty == anyEmpty) {
            return work;
        }
        // first: it drops the plans that are done, and the pool rests on what is left of them
        List<BuildTask> planned = scaffolding.tasks(this, tick);
        Plan plan = rules.plan(Stock.of(stock), deferred, board.scaffolds().keySet());
        plans++;
        Pool pool;
        if (phase == Phase.SITE) {
            Set<Cell> keep = new HashSet<>(options.keepCells());
            keep.addAll(board.scaffolds().keySet());
            siteResult = withTools(site.evaluate(board.world(), deferred, keep, carried(), stock, lying,
                Math.max(1, members.size()), anyEmpty, felling::open, plan.version()), tick);
            pool = siteResult.pool();
            if (!siteResult.borrowing()) borrowers.clear();
        } else {
            borrowers.clear();
            TaskSource source = sources.get(phase);
            pool = source == null ? new Pool(plan.version(), List.of(), new LinkedHashMap<>(), false)
                : source.tasks(plan, board, c -> deferred.contains(c),
                    phase == Phase.STRUCTURE ? structureTowerToCome(tick) : towersPending(deferred, tick));
        }
        Set<Cell> held = phase == Phase.SITE ? Set.of() : scaffolding.held(this, tick);
        if (!held.isEmpty()) {
            List<BuildTask> left = new ArrayList<>(pool.tasks());
            left.removeIf(t -> t.kind() == BuildTask.Kind.BREAK && held.contains(t.cell()));
            pool = new Pool(pool.version(), left, pool.needs(), pool.needScaffoldItem());
        }
        quiet = List.of(Openings.quiet(pool, board, true), Openings.quiet(pool, board, false));
        planned = new ArrayList<>(planned);
        planned.addAll(openings.tasks(tick));
        Map<String, Integer> restoreNeed = Map.of();
        if (phase == Phase.CLEANUP) {
            Restores.Due due = restores.due(stock, board.template());
            for (BuildTask t : due.tasks()) if (!deferred.contains(t.cell())) planned.add(t);
            restoreNeed = due.need();
        }
        if (!planned.isEmpty()) {
            List<BuildTask> all = new ArrayList<>(pool.tasks());
            all.addAll(planned);
            pool = new Pool(pool.version(), all, pool.needs(), pool.needScaffoldItem());
        }
        Map<Cell, PlaceCell> cells = new HashMap<>();
        for (PlaceCell c : plan.places()) cells.put(c.cell(), c);
        Set<Cell> poolCells = new HashSet<>();
        for (BuildTask t : pool.tasks()) poolCells.add(t.cell());
        boolean siting = phase == Phase.SITE;
        // while the site is prepared nothing of the structure is loaded: a body fetches the filler, not the walls
        WorkProfile profile = WorkProfile.of(plan, pool, phase);
        work = new Work(plan, pool, siting ? Map.of() : cells, siting ? Map.of() : zones(plan), poolCells,
            profile.wants(), profile.left());
        workVersion = board.version();
        workGeneration = generation;
        workPhase = phase;
        workStock = stock;
        workPlans = scaffolding.version();
        workTrees = felling.version();
        workOpenings = openings.version();
        workBreakOuts = breakOuts.version();
        workRestores = restores.version();
        workLying = lying;
        workAnyEmpty = anyEmpty;
        Map<String, Integer> need = siting ? siteResult.need() : plan.remaining();
        if (!restoreNeed.isEmpty()) {
            Map<String, Integer> all = new LinkedHashMap<>(need);
            restoreNeed.forEach((item, n) -> all.merge(item, n, Integer::sum));
            need = all;
        }
        ledger().setNeed(need);
        return work;
    }

    /**
     * The tool a body should go and get so that the site's breaks can be done, or null: some body carries what every
     * such break needs, or there is no such break. Meaningful while the phase is SITE.
     */
    String siteTool() {
        return phase == Phase.SITE ? siteTool : null;
    }

    /** The body can break the block in the cell with what it carries (the bare hand where that harvests it). */
    boolean canBreak(com.vulpine.mcb.core.body.Inventory inventory, Cell c) {
        List<String> tools = Tools.harvesting(reach(), board.world().state(c));
        return tools.isEmpty() || Tools.carries(inventory, tools);
    }

    /**
     * A break the hand does not do needs a tool (the body refuses it {@code wrong_tool} without). Where some body
     * carries one it is that body's; where none does, the tool is to be got from the chests or made from what the crew
     * has ({@link #siteTool}); where nobody can get it the break leaves the pool and the site is blocked on it, with the
     * tool named, so the job ends with the reason instead of offering the cell again and again.
     */
    private SiteTasks.Result withTools(SiteTasks.Result r, long tick) {
        siteTool = null;
        if (members.isEmpty()) return r;
        boolean unopened = ledger().containers().stream().anyMatch(c -> !c.known());
        List<BuildTask> kept = new ArrayList<>();
        Map<Cell, String> blocked = null;
        for (BuildTask t : r.pool().tasks()) {
            List<String> tools = t.kind() == BuildTask.Kind.BREAK ? Tools.harvesting(reach(), board.world().state(t.cell())) : List.of();
            if (tools.isEmpty() || members.values().stream().anyMatch(b -> Tools.carries(b.inventory(), tools))) {
                kept.add(t);
                continue;
            }
            String get = obtainable(tools, unopened, tick);
            if (get != null) {
                kept.add(t);
                if (siteTool == null) siteTool = get;
                continue;
            }
            if (blocked == null) blocked = new LinkedHashMap<>(r.audit().blocked());
            blocked.put(t.cell(), "needs " + tools.getFirst());
        }
        if (blocked == null && siteTool == null) return r;
        Map<String, Integer> need = new LinkedHashMap<>(r.need());
        if (siteTool != null) need.merge(siteTool, 1, Math::max);
        Pool pool = new Pool(r.pool().version(), kept, r.pool().needs(), r.pool().needScaffoldItem());
        SiteTasks.Audit audit = blocked == null ? r.audit()
            : new SiteTasks.Audit(SiteTasks.Stop.BLOCKED, blocked, r.audit().open(), r.audit().unknown());
        boolean borrowing = r.borrowing() && kept.stream().anyMatch(t -> t.kind() == BuildTask.Kind.BREAK);
        return new SiteTasks.Result(pool, audit, need, r.plan(), r.trees(), borrowing, r.collectDrops());
    }

    private boolean anyEmptyForFill(Map<String, Integer> stock) {
        if (members.isEmpty()) return true;
        Map<String, Integer> filler = Fill.stock(stock, board.template());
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
        return carriesFiller(body, Fill.stock(stock(), board.template()));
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
        if (phase == Phase.SITE) return false; // no tower is raised for the site: a cell no stance reaches ends it blocked
        if (scaffolding.building() || openings.live() || breakOuts.live()) return true;
        // the tower a scaffold is taken down from holds nothing up
        for (Cell c : deferred) {
            if (deferrals.stanceless(c, tick) && scaffolding.pending(c, members.keySet()) && !board.scaffolds().containsKey(c)) return true;
        }
        return false;
    }

    /** As {@link #towersPending}, of the cells a body would plan for now: what their layer waits for does not count. */
    boolean towerToCome(long tick) {
        return scaffolding.any() || phase != Phase.SITE && stanceless(tick).stream().anyMatch(t -> scaffolding.pending(t.cell(), members.keySet()));
    }

    /** As {@link #towerToCome}, for the cells of the structure alone. */
    boolean structureTowerToCome(long tick) {
        return scaffolding.building(this::structure) || openings.live(this::structure) || breakOuts.live(this::structure)
            || stanceless(tick).stream().anyMatch(t -> t.structure() && scaffolding.pending(t.cell(), members.keySet()));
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
        TaskSource source = sources.get(phase);
        if (source == null || deferrals.active(tick).isEmpty()) return new ArrayList<>();
        List<BuildTask> out = new ArrayList<>();
        for (BuildTask t : source.tasks(whole(), board, c -> false, false).tasks()) {
            boolean placing = t.kind() == BuildTask.Kind.PLACE || t.kind() == BuildTask.Kind.USE; // a scaffold to put up is no reason for one
            if ((placing || board.scaffolds().containsKey(t.cell())) && !t.reachOnly() && deferrals.stanceless(t.cell(), tick)) out.add(t);
        }
        return out;
    }

    /** The plan with nothing set aside but the blocks that are out: for another block, or to let a body out. */
    Plan whole() {
        Map<String, Integer> stock = stock();
        if (whole == null || wholeVersion != board.version() || wholeOpenings != openings.version()
            || wholeBreakOuts != breakOuts.version() || !wholeStock.equals(stock)) {
            Set<Cell> out = new HashSet<>(openings.held());
            out.addAll(breakOuts.held());
            whole = rules.plan(Stock.of(stock), out, board.scaffolds().keySet());
            wholeVersion = board.version();
            wholeOpenings = openings.version();
            wholeBreakOuts = breakOuts.version();
            wholeStock = stock;
        }
        return whole;
    }

    private Map<Zone, ZoneLeft> zones(Plan plan) {
        Map<Zone, List<PlaceCell>> byZone = new TreeMap<>(Comparator.comparingInt(Zone::x).thenComparingInt(Zone::z));
        for (PlaceCell c : plan.places()) {
            if (!c.fluid() && !plan.givenUp().contains(c.cell())) byZone.computeIfAbsent(c.zone(), z -> new ArrayList<>()).add(c);
        }
        // Once every chest has been looked in, a structure cell the job is short for is not coming: it
        // must not keep the zone's details from being fetched (one oak slab short of house-large kept a
        // wing's anvil, stonecutter and pane in the chest while its body stood idle).
        boolean allSeen = ledger().containers().stream().allMatch(CrewStock.Container::known);
        Map<Zone, ZoneLeft> out = new LinkedHashMap<>();
        byZone.forEach((zone, list) -> {
            boolean structure = list.stream().anyMatch(c -> c.structure() && !(allSeen && c.status() == PlaceStatus.SHORT));
            Map<String, Integer> cost = new LinkedHashMap<>();
            Map<String, Integer> unit = new LinkedHashMap<>();
            List<Cell> cells = new ArrayList<>(list.size());
            for (PlaceCell c : list) {
                cells.add(c.cell());
                if (!structure || c.structure()) {
                    c.cost().forEach((item, n) -> {
                        cost.merge(item, n, Integer::sum);
                        unit.merge(item, n, Math::max);
                    });
                }
            }
            out.put(zone, new ZoneLeft(zone, cells, structure, cost, unit));
        });
        return out;
    }

    /** The zone a task works in; breaks and uses carry none, so it is the zone of their cell. */
    Zone zoneOf(BuildTask t) {
        return t.zone() != null ? t.zone() : Zones.zoneOf(board.template(), t.cell());
    }

    /** Job-wide stock: what every member carries plus what the ledger knows the chests hold. */
    Map<String, Integer> stock() {
        Map<String, Integer> out = new TreeMap<>(ledger().stored());
        carried().forEach((item, n) -> out.merge(item, n, Integer::sum));
        return out;
    }

    /** The items of every cell not built yet, those set aside and those the plan has given up for now among them. */
    Set<String> unbuilt() {
        Set<String> out = new HashSet<>();
        board.template().cells().forEach((c, state) -> {
            if (board.verdict(c) != Verdict.OK) out.addAll(Materials.cost(state, board.facts()).keySet());
        });
        return out;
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
        out.add(wantedByOthers(self));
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

    /** The cells other bodies ask to have left free. */
    Set<Cell> wantedByOthers(String self) {
        Set<Cell> out = new HashSet<>();
        wants.forEach((who, cells) -> {
            if (!who.equals(self)) out.addAll(cells);
        });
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

    /** Some body of the job, other than the one standing at {@code except}, has its feet or head in the cell (a block cannot go there). */
    boolean bodyIn(Cell c, Cell except) {
        for (Body b : members.values()) {
            Cell feet = b.pose().cell();
            if (feet.equals(except)) continue;
            if (feet.equals(c) || feet.offset(0, 1, 0).equals(c)) return true;
        }
        return (except == null || !except.equals(c) && !except.offset(0, 1, 0).equals(c)) && ctx.occupied().test(c);
    }
}
