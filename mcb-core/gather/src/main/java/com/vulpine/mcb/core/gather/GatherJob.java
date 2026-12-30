package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.crew.CrewStocks;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.item.SourceFacts.DepositKind;
import com.vulpine.mcb.core.job.DelegatingRoute;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

public final class GatherJob implements Job {
    private static final String TABLE = Station.CRAFTING_TABLE.block();
    /** Further than this a new table costs less than the way to the old one. */
    private static final int TABLE_NEAR = 16;
    /** Of so much of an item half is worth a body going for it, and to the chest with it, once the work is under way. */
    private static final int WORTH_A_TRIP = 8;
    public static final String KIND = "gather";
    /** How far from home a crew's chest still counts as this job's store: further, a body goes and gets it itself. */
    static final int CHEST_RANGE = 64;
    /** How often the job checks lying stray drops against the live world and despawn timer. */
    private static final long STRAY_PRUNE_INTERVAL = 20;
    /** The declared wait of a body that finds nothing to take while another still holds a piece. */
    static final String SHARE_DONE = "share_done";

    final GamePack pack;
    final JobContext context;
    final GatherRequest request;
    final GatherPlanner planner;
    final SupplyLedger supply;
    final Wants wants;
    final FurnaceBook furnaces;
    final DeliveryChest chest;
    final HelpDesk help = new HelpDesk();
    final WalkTurn walks = new WalkTurn();
    /** What bodies left lying when their work was cancelled: the next to work near it follows it on. */
    final Strays strays = new Strays();
    /** The veins and trees the job's scans found, and who is on them. */
    final DepositBook deposits;
    /** Who holds which piece of a raw want. */
    final WorkPool pool = new WorkPool(this);
    /** The ids of the deposits the job's log has been told of. */
    private final Set<String> told = new HashSet<>();
    private final String id;
    private final Function<WorldView, ReachWorld> reach;
    private final Map<String, GatherWorker> workers = new LinkedHashMap<>();
    private final Map<String, Route> routes = new HashMap<>();
    private final Map<String, Map<String, Object>> departed = new LinkedHashMap<>();
    /** The bodies the guard has: still of the job, with no worker until they are handed back. */
    private final Map<String, Parked> parked = new LinkedHashMap<>();
    private record Parked(Body body, Map<String, Object> report) {}
    /** What each body that left held as it left (its inventory as reported); only the report of a job nobody is left in counts it. */
    private final Map<String, Map<String, Integer>> heldWhenLeft = new LinkedHashMap<>();
    private final Map<String, Integer> delivered = new TreeMap<>();
    /** The replacements of worn tools that could not be had: what each lacked and why. It stays when the body leaves. */
    private final Map<Replacement, Map<String, String>> unreplaced = new LinkedHashMap<>();
    private record Replacement(String body, String tool) {}
    private final Map<String, Long> milestones = new LinkedHashMap<>();
    private JobStatus status = JobStatus.RUNNING;
    private String phase = "planning";
    private String stop;
    private Cell home;
    private boolean reassess = true;
    /** What the last look at re-offering saw; null while no body is free. */
    private List<Object> offered;
    final Searched searched = new Searched();
    /** The raw wants the team holds the count of: those at work on them wrap up. */
    private final Set<String> covered = new HashSet<>();
    private final Map<String, Boolean> raws = new HashMap<>();
    /** What took the last body out of the job ("died" or "stalled"), or null while none has been. */
    private String lastStop;
    private long tick;
    private long lastStrayPrune = -STRAY_PRUNE_INTERVAL;
    /** The walk rules and the job's own cells (chest, table, furnaces) they were made with. */
    private WalkRules rules;
    private Set<Cell> ruled;

    /** Gather jobs that share containers with no one (each job its own stock). */
    public static JobFactory factory(GamePack pack, Function<WorldView, ReachWorld> reach) {
        return factory(pack, reach, CrewStocks.own());
    }

    /** Gather jobs that read and write their crew's stock. */
    public static JobFactory factory(GamePack pack, Function<WorldView, ReachWorld> reach, CrewStocks stocks) {
        return (request, context) -> new GatherJob(request, context, pack, reach, stocks.of(request, context));
    }

    private GatherJob(JobRequest job, JobContext context, GamePack pack, Function<WorldView, ReachWorld> reach,
                      CrewStock stock) {
        this.id = job.id();
        this.context = context;
        this.pack = pack;
        this.reach = reach;
        this.request = GatherRequest.read(job.payload());
        this.planner = new GatherPlanner(pack);
        this.home = request.home();
        this.wants = new Wants(planner::members);
        this.deposits = new DepositBook(pack, context::world, wants, this::kept, () -> request.exploreCap() == 0 ? home : null);
        var recipes = new RecipeBook();
        for (var recipe : pack.recipes().all()) {
            if (GatherSources.STATIONS.contains(recipe.station())) recipes.add(recipe);
        }
        supply = new SupplyLedger(id, context.hub().claims(), stock, pack.items(), recipes, StationSpots.reach(this::reach));
        supply.scope(this::nearHome);
        supply.walkRules(this::rules);
        supply.protect(this::kept);
        furnaces = new FurnaceBook(supply.furnaces(FurnaceBook.owner(id)), pack);
        chest = new DeliveryChest(id, context, supply, this::base);
        if (request.container() != null) chest.set(request.container());
    }

    @Override public String id() { return id; }
    @Override public String kind() { return KIND; }
    @Override public JobStatus status() { return status; }
    ReachWorld reach() { return reach.apply(context.world()); }
    Cell home() { return home; }
    long now() { return tick; }

    /** The middle of the base, where what is delivered goes: as the order says, else the chest it names, else home. */
    private Cell base() {
        return request.base() != null ? request.base() : request.container() != null ? request.container() : home;
    }

    /** The crew's containers this job takes from: those within {@link #CHEST_RANGE} of home (none before it has one). */
    private boolean nearHome(Cell cell) {
        return home != null && cell.distanceSquared(home) <= (long) CHEST_RANGE * CHEST_RANGE;
    }

    /** Blocks no body of this job takes or builds on: those it was told to leave and those of another running job. */
    boolean kept(Cell cell) {
        return request.protectedCells().contains(cell) || context.hub().ownedByOther(id, context.dimension(), cell);
    }

    /**
     * What every walk of the job is made under: the told cells and its own stations are not edited, and nor is what
     * another running job owns (asked live, so a job that starts or ends in between counts). The told cells
     * are layered over with them when the chest, the table or a furnace changes, not at every walk.
     */
    WalkRules rules() {
        var own = new TreeSet<Cell>();
        if (chest.chosen() != null) own.add(chest.chosen());
        own.addAll(chest.filled());
        supply.station(Station.CRAFTING_TABLE).ifPresent(own::add);
        own.addAll(furnaces.cells());
        if (rules == null || !own.equals(ruled)) {
            rules = WalkRules.OPEN.withProtected(FixedCells.with(request.protectedCells(), own)).withNoFallDamage()
                .withOthers(cell -> context.hub().ownedByOther(id, context.dimension(), cell));
            ruled = own;
        }
        return rules;
    }

    /** A scan found this block: the deposit it is part of is recorded, and the job's log told of one that is new. */
    void found(Cell cell, String block) {
        if (deposits.at(cell).filter(d -> d.matches(block)).isPresent()) return;
        // A block can turn out to be part of a deposit the log knows already, so it is the id that says what is new.
        deposits.note(cell).filter(d -> told.add(d.id())).ifPresent(d -> {
            var data = new LinkedHashMap<String, Object>();
            data.put("deposit", d.id());
            data.put("kind", d.kind().name().toLowerCase(Locale.ROOT));
            data.put("item", d.item());
            data.put("cells", d.cells().size());
            data.put("open", d.open());
            context.hub().emit(id, "job_deposit_found", data);
        });
    }

    /** What a look round showed is the whole crew's to know of. Stone is everywhere: nobody needs to be told where. */
    void saw(List<WorldScan.Found> found) {
        supply.stock().sightings().note(found.stream().filter(f -> {
            var source = pack.sources().get(f.block());
            return source != null && (source.deposit() != DepositKind.BULK || !"underground".equals(source.where()));
        }).toList(), tick);
    }

    /** The body fells the tree of this log: the tree's one seat is its own, whoever had only set out for it. */
    void takeTree(String body, Cell log) {
        deposits.at(log).filter(d -> d.kind() == DepositKind.TREE)
            .ifPresent(d -> List.copyOf(d.seats().keySet()).stream().filter(other -> !other.equals(body)).forEach(d::unseat));
        takeSeat(body, log);
    }

    /**
     * The body works this block from now on: it is seated on the deposit the block is part of, with its anchor
     * there, and on no other. A bulk block is of no deposit, and a tree another body has takes no second seat.
     */
    void takeSeat(String body, Cell cell) {
        var there = deposits.at(cell);
        deposits.deposits().stream().filter(d -> there.orElse(null) != d).forEach(d -> d.unseat(body));
        alsoTakeSeat(body, cell);
    }

    /** The same for a vein it takes along amid other work: the seat it has there stays its own meanwhile. */
    void alsoTakeSeat(String body, Cell cell) {
        var there = deposits.at(cell);
        there.ifPresent(d -> {
            boolean seated = d.seats().containsKey(body);
            if (!d.seat(body, cell) || seated) return;
            var data = new LinkedHashMap<String, Object>();
            data.put("body", body);
            data.put("deposit", d.id());
            data.put("entry", cell.text());
            context.hub().emit(id, "job_deposit_seat", data);
        });
    }

    /** The stations a body has the use of. A table far off counts only when it cannot have one where it is. */
    Set<Station> stations(Body body) {
        var found = EnumSet.noneOf(Station.class);
        if (furnaces.any(tick).isPresent()) found.add(Station.FURNACE);
        if (supply.station(Station.CRAFTING_TABLE).filter(table -> body.inventory().has(TABLE, 1)
            || body.pose().distanceTo(table) <= TABLE_NEAR || !makesTable(body)).isPresent()) found.add(Station.CRAFTING_TABLE);
        return found;
    }

    private boolean makesTable(Body body) {
        var plan = planner.plan(Map.of(TABLE, 1), body.inventory(), new GatherPlanner.Options(Set.of(), Set.of(), null, 0, false, null));
        return plan.missing().isEmpty() && plan.steps().stream().allMatch(GatherStep.Craft.class::isInstance);
    }

    /** The bodies at work on the job. */
    java.util.Collection<Body> mates() {
        return workers.values().stream().map(GatherWorker::body).toList();
    }

    /**
     * The route of the body's agenda: the worker it has now. One object for the body's whole stay, since a body the guard
     * parks and hands back takes work again as a new worker.
     */
    @Override public Optional<Route> route(String bodyId) {
        return Optional.of(routes.computeIfAbsent(bodyId, id -> new DelegatingRoute(() -> workers.get(id))));
    }

    @Override public void join(Body body) {
        if (home == null) home = body.pose().cell();
        workers.put(body.id(), new GatherWorker(this, body));
        heldWhenLeft.remove(body.id());
        supply.track(body);
        reassess = true;
    }

    @Override public void leave(String bodyId) {
        var away = parked.remove(bodyId);
        if (away != null) {
            departed.put(bodyId, away.report());
            heldWhenLeft.put(bodyId, Map.copyOf(away.body().inventory().counts()));
            supply.untrack(bodyId);
            reassess = true;
            return;
        }
        var worker = workers.remove(bodyId);
        if (worker == null) return;
        worker.cancel();
        departed.put(bodyId, worker.snapshot());
        // What the body holds is what its inventory reports, dead or alive: a body that died with keepInventory off
        // dropped its items (its inventory is empty, they lie on the ground), one that died with it on still has them.
        // Health says nothing of this, and nor does when the body leaves relative to its respawn.
        heldWhenLeft.put(bodyId, Map.copyOf(worker.body().inventory().counts()));
        furnaces.left(bodyId);
        pool.left(bodyId);
        searched.there(bodyId);
        supply.untrack(bodyId);
        reassess = true;
    }

    /**
     * The guard has the body: what it was doing is given back as when a stalled body leaves (its piece of the work, its
     * seat on a deposit, its quota, the furnace batches it kept), but it stays of the job. Its inventory still counts.
     */
    @Override public void suspend(String bodyId, String why) {
        var worker = workers.remove(bodyId);
        if (worker == null) return;
        worker.cancel();
        parked.put(bodyId, new Parked(worker.body(), worker.snapshot()));
        furnaces.left(bodyId);
        pool.left(bodyId);
        searched.there(bodyId);
        reassess = true;
    }

    /** The body takes work again like a fresh joiner: the share is divided anew over the bodies at work. */
    @Override public void resume(String bodyId) {
        var away = parked.remove(bodyId);
        if (away == null) return;
        workers.put(bodyId, new GatherWorker(this, away.body()));
        reassess = true;
    }

    /** Each worker eats at its own break, and looks for food when it has none ({@code Consumables}). */
    @Override public boolean feeds(String bodyId) { return true; }

    @Override public void tick(long now) {
        if (status.terminal()) return;
        tick = now;
        if (!strays.isEmpty() && now - lastStrayPrune >= STRAY_PRUNE_INTERVAL) {
            strays.prune(context.drops(), context.world(), now);
            lastStrayPrune = now;
        }
        if (workers.isEmpty() && !parked.isEmpty()) return; // every body is with the guard: the job waits
        if (workers.isEmpty()) {
            end(JobStatus.FAILED, lastStop != null ? lastStop : "missing");
            return;
        }
        furnaces.tick(now);
        if (reassess) allocate();
        for (GatherWorker worker : List.copyOf(workers.values())) {
            worker.tick(now);
            if (worker.ops.stalled != null || worker.body().vitals().health() <= 0) {
                String why = worker.body().vitals().health() <= 0 ? "died" : worker.ops.stalled;
                lastStop = why.equals("died") ? why : "stalled";
                worker.ops.wait = lastStop;
                context.hub().emit(id, "job_worker_stalled", Map.of("body", worker.body().id(), "reason", why));
                // Run on another job's body (a build's restock errand, under the build's id), the body is that job's:
                // the hub would take it out of the build, so the gather lets it go itself (run 20261207T031405937820Z).
                if (context.hub().runs(this)) context.hub().leave(id, worker.body().id());
                else leave(worker.body().id());
            }
        }
        if (workers.isEmpty()) {
            end(JobStatus.FAILED, lastStop != null ? lastStop : "missing");
            return;
        }
        if (!reassess) cover();
        if (!reassess) reoffer();
        pool.deposits();
        // The team holds all that is wanted: whoever is still at work wraps up what is at hand and settles.
        if (!reassess && lacking().isEmpty()) {
            workers.values().stream().filter(w -> !w.settled() && !w.finishing()).forEach(w -> w.reassign(Map.of()));
        }
        if (!reassess && workers.values().stream().allMatch(w -> w.settled() || pool.helps(w.body().id()))) {
            if (lacking().isEmpty()) end(JobStatus.DONE, "done");
            else {
                context.hub().emit(id, "job_missing", Map.of("items", missing()));
                end(JobStatus.FAILED, "missing");
            }
            return;
        }
        // The job goes on, so someone is still at work: a body done with all it was given says so. One that gave up on
        // a want does not.
        if (!reassess) workers.values().stream().filter(w -> w.settled() && w.lost().isEmpty()).forEach(w -> pool.done(w.body().id()));
        phase(!furnaces.batches().isEmpty() ? "smelting" : "gathering");
    }

    /**
     * A raw want the team holds the count of is done: whoever gathers it wraps up what is at hand (a tree begun comes
     * down whole). One that falls short again, its items lost or thrown away, is given to all anew.
     */
    private void cover() {
        for (String want : rawWants()) {
            if (covered(want)) {
                if (covered.add(want)) workers.values().forEach(w -> w.wrapUp(want));
            } else if (covered.remove(want)) reassess = true;
        }
    }

    /** What the team holds, and has delivered, of the want is what was asked of it. */
    boolean covered(String want) { return shortage(want) == 0; }

    /** What the team still lacks of a raw want. */
    int shortage(String want) {
        // Together with the other wants: a group and its member are not both filled by the same logs.
        return wants.shortage(request.wants(), carried()).getOrDefault(want, 0);
    }

    /** Another body has nothing left to do but wait until the rest of the order is there. */
    boolean waitedFor(String body) {
        return workers.values().stream().anyMatch(w -> !w.body().id().equals(body) && (w.settled() || pool.idles(w.body().id())))
            && !wants.shortage(request.wants(), carried()).isEmpty();
    }

    private List<String> rawWants() { return request.wants().keySet().stream().filter(this::raw).toList(); }

    /** The want is brought in from the world as it is: a body is no better placed for it than another. */
    boolean raw(String want) {
        return raws.computeIfAbsent(want, w -> planner.plan(Map.of(w, 1), Inventory.empty(36), GatherPlanner.Options.DEFAULT).steps().stream()
            .anyMatch(step -> step instanceof GatherStep.Gather && !Collections.disjoint(StepRules.outputs(step), planner.members(w))));
    }

    /** The raw want (of the request) that these items are, if any. */
    Optional<String> rawWant(Collection<String> items) {
        var these = rawWants().stream().filter(w -> !Collections.disjoint(planner.members(w), items)).toList();
        // Of a group and its member that these items fill, the one still short is the one being gathered.
        return these.stream().filter(w -> !covered(w)).findFirst().or(() -> these.stream().findFirst());
    }

    private Map<String, Map<String, Integer>> divide(Map<String, Integer> remaining, List<Body> bodies) {
        return CraftSplit.divide(remaining, bodies, wants, this::owned, body -> makeable(body, remaining),
            (body, want) -> bodies.size() == 1 ? Optional.of(new CraftSplit.Unit(0, 1)) : unit(body, want, remaining.getOrDefault(want, 0)));
    }

    /**
     * The whole units of each crafted want a body can still make from what it holds, with nothing to gather, hunt or
     * shear: the inputs it carries toward its crafts are committed (design 6). A craft under way is counted in
     * {@link #owned}, so its units are taken off.
     */
    private Map<String, Integer> makeable(Body body, Map<String, Integer> wanted) {
        var worker = workers.get(body.id());
        var held = body.inventory();
        var making = worker.making();
        var extra = new TreeMap<String, Integer>();
        wanted.forEach((want, count) -> {
            if (worker.lost().containsKey(want)) return;
            var members = planner.members(want);
            int have = members.stream().mapToInt(held::count).sum();
            int underway = members.stream().mapToInt(item -> making.getOrDefault(item, 0)).sum();
            int low = makeableUnits(worker, held, want, have, Math.max(0, count - have));
            if (low - underway > 0) extra.put(want, low - underway);
        });
        return extra;
    }

    /** The most units, up to {@code cap}, of a want that a plan reaches from what is held without going out for anything. */
    private int makeableUnits(GatherWorker worker, Inventory held, String want, int have, int cap) {
        int low = 0, high = cap;
        while (low < high) {
            int mid = (low + high + 1) / 2;
            var plan = worker.planFor(Map.of(want, have + mid), held);
            if (plan.missing().isEmpty() && plan.steps().stream().noneMatch(GatherJob::fetches)) low = mid;
            else high = mid - 1;
        }
        return low;
    }

    /** A step that goes out for something instead of working with what the body holds. */
    private static boolean fetches(GatherStep step) {
        return step instanceof GatherStep.Gather || step instanceof GatherStep.Hunt || step instanceof GatherStep.Shear;
    }

    /** One unit of a crafted want, made from what the body holds: empty when its plan misses something or the want is lost for it. */
    private Optional<CraftSplit.Unit> unit(Body body, String want, int wanted) {
        var worker = workers.get(body.id());
        if (worker.lost().containsKey(want)) return Optional.empty();
        var members = planner.members(want);
        // One unit beyond what the body already owns the inputs for: what it holds is committed, not offered again.
        int have = members.stream().mapToInt(body.inventory()::count).sum();
        int held = have + makeableUnits(worker, body.inventory(), want, have, Math.max(0, wanted - have));
        var plan = worker.planFor(Map.of(want, held + 1), body.inventory());
        if (!plan.missing().isEmpty()) return Optional.empty();
        int perCraft = plan.steps().stream().filter(step -> !Collections.disjoint(StepRules.outputs(step), members))
            .reduce((first, last) -> last).map(step -> switch (step) {
                case GatherStep.Craft s -> s.resultCount();
                case GatherStep.Smelt s -> s.resultCount();
                case GatherStep.Transform s -> s.resultCount();
                default -> 1;
            }).orElse(1);
        return Optional.of(new CraftSplit.Unit(plan.cost(), perCraft));
    }

    /** Where the other bodies of the job are and are going to work. */
    List<Cell> others(String body) {
        return workers.values().stream().filter(w -> !w.body().id().equals(body)).flatMap(GatherWorker::whereabouts).toList();
    }

    /**
     * A teammate at work who stands on the ray from {@code eye} to {@code block}: one who will step aside as its work
     * moves on. Not one who waits on {@code body} itself, or the two would wait on each other.
     */
    Optional<GatherWorker> inTheWay(String body, com.vulpine.mcb.core.reach.Vec eye, Cell block) {
        return workers.values().stream()
            .filter(w -> !w.body().id().equals(body) && !w.settled() && !(w.task() instanceof MineBlocks m && m.waitsOn(body)))
            .filter(w -> InTheWay.crosses(eye, block, w.body().pose()))
            .findFirst();
    }

    int bodies() { return workers.size(); }

    GatherWorker worker(String body) { return workers.get(body); }

    private void allocate() {
        // A chest is chosen up front for what is delivered and for helpers to fill; a body alone that delivers
        // nothing looks for one only when it needs room, and meanwhile takes from the crew's chest by home.
        if (request.deliver() || workers.size() > 1) chest.current(ordered(), tick);
        pool.endHelp();
        furnaces.adopt(workers.keySet().iterator().next());
        var allocation = allocation();
        allocation.forEach((body, want) -> workers.get(body).assign(want));
        offerHelp(workers.values().stream().filter(w -> allocation.get(w.body().id()).isEmpty()).toList(), 2);
        reassess = false;
    }

    /** Every item that fills a want, with its count: what the chest up front is to have room for. */
    private Map<String, Integer> ordered() {
        var items = new LinkedHashMap<String, Integer>();
        request.wants().forEach((want, n) -> planner.members(want).forEach(item -> items.put(item, n)));
        return items;
    }

    /** Each body's share of what the team still lacks: a raw want is the whole team's, the crafted rest is divided. */
    private Map<String, Map<String, Integer>> allocation() {
        var remaining = wants.shortage(request.wants(), delivered);
        var bodies = workers.values().stream().map(GatherWorker::body).toList();
        var raw = new LinkedHashMap<>(remaining);
        raw.keySet().removeIf(want -> !raw(want));
        var crafted = new LinkedHashMap<>(remaining);
        crafted.keySet().removeAll(raw.keySet());
        var allocation = new LinkedHashMap<String, Map<String, Integer>>();
        divide(crafted, bodies).forEach((body, share) -> {
            var whole = new LinkedHashMap<>(share);
            whole.putAll(raw);
            allocation.put(body, whole);
        });
        return allocation;
    }

    /**
     * A body done with all it was given while another has crafts it has not begun is offered them: the crafted rest is
     * divided anew when that moves a whole craft to the free body. Looked at again only when who is free, what the
     * others are to deliver or what they hold has changed.
     */
    private void reoffer() {
        var free = workers.values().stream().filter(w -> w.settled() && w.lost().isEmpty() && !pool.helps(w.body().id())).toList();
        var key = new ArrayList<Object>();
        workers.values().forEach(w -> Collections.addAll(key, w.body().id(), w.settled(), w.owed(), wants.shortage(request.wants(), owned(w.body()))));
        // The team holding all that is wanted leaves nothing to offer: the shares are being wrapped up.
        if (free.isEmpty() || lacking().isEmpty() || key.equals(offered)) {
            if (free.isEmpty()) offered = null;
            return;
        }
        offered = key;
        var allocation = allocation();
        // Only a whole craft moved to a free body is worth it: its crafted share would grow. Else it helps with one.
        if (free.stream().noneMatch(w -> allocation.get(w.body().id()).entrySet().stream()
            .anyMatch(e -> !raw(e.getKey()) && e.getValue() > w.share().getOrDefault(e.getKey(), 0)))) {
            offerHelp(free, WORTH_A_TRIP);
            return;
        }
        context.hub().emit(id, "job_reoffer", Map.of("free", free.stream().map(w -> w.body().id()).toList(), "shares", allocation));
        allocation.forEach((body, want) -> workers.get(body).reassign(want));
    }

    /**
     * Gives each of these bodies, which have nothing else to do, half of the first thing another has still to gather for
     * its crafts, when that is at least {@code least}. It goes by a chest, so without one there is no help, and what the
     * team wants raw is everybody's already.
     */
    private void offerHelp(List<GatherWorker> free, int least) {
        if (free.isEmpty() || chest.chosen() == null) return;
        var idle = free.iterator();
        for (var owner : workers.values()) {
            if (!idle.hasNext()) break;
            if (free.contains(owner) || owner.settled() || pool.helps(owner.body().id()) || owner.owed().isEmpty()) continue;
            var plan = owner.planFor(owner.owed(), owner.body().inventory());
            var raw = plan.steps().stream().filter(GatherStep.Gather.class::isInstance)
                .map(GatherStep.Gather.class::cast).filter(s -> s.itemCount() >= least
                    && !planner.members(s.item()).isEmpty()).findFirst().orElse(null);
            if (raw == null || pool.outstanding(raw.item()) > 0
                || planner.members(raw.item()).stream().anyMatch(request.wants()::containsKey)) continue;
            var helper = idle.next();
            pool.help(helper.body().id(), raw.item(), Math.max(1, raw.itemCount() / 2));
            helper.helpOut();
        }
    }

    /** What counts as a body's: what it carries and what cooks for it. */
    private Map<String, Integer> owned(Body body) {
        var counts = new TreeMap<>(body.inventory().counts());
        furnaces.keptBy(body.id()).forEach(batch -> counts.merge(batch.result, batch.output(), Integer::sum));
        workers.get(body.id()).making().forEach((item, count) -> counts.merge(item, count, Integer::sum));
        return counts;
    }

    /** Another body's batch came out in this one's inventory, so the shares no longer fit what is held. */
    void collected(Batch batch, String by) {
        if (!by.equals(batch.keeper)) reassess = true;
    }

    void delivered(Map<String, Integer> sent) {
        sent.forEach((item, n) -> delivered.merge(item, n, Integer::sum));
    }

    private Map<String, Integer> carried() {
        var counts = new TreeMap<>(delivered);
        workers.values().forEach(worker -> worker.body().inventory().counts().forEach((i, n) -> counts.merge(i, n, Integer::sum)));
        parked.values().forEach(away -> away.body().inventory().counts().forEach((i, n) -> counts.merge(i, n, Integer::sum)));
        return counts;
    }

    /**
     * What the report counts as got: what the bodies carry, or, once nobody is left in the job, what the bodies held
     * when they left. Nothing that decides reads this; they count only the bodies present ({@link #carried}).
     */
    private Map<String, Integer> reported() {
        if (!workers.isEmpty() || !parked.isEmpty()) return carried();
        var counts = new TreeMap<>(delivered);
        heldWhenLeft.values().forEach(held -> held.forEach((i, n) -> counts.merge(i, n, Integer::sum)));
        return counts;
    }

    /** What the job still owes: wants not held, or not delivered when they are to be. */
    private Map<String, Integer> lacking() {
        return wants.shortage(request.wants(), request.deliver() ? delivered : carried());
    }

    private List<Map<String, Object>> missing() {
        var result = new ArrayList<Map<String, Object>>();
        var lacking = lacking();
        workers.values().forEach(worker -> worker.lost().forEach((item, reason) -> {
            var row = Map.<String, Object>of("item", item, "reason", reason);
            if (lacking.containsKey(item) && !result.contains(row)) result.add(row);
        }));
        // Told whether or not the wants were had: the worn tool was spent where a new one was due.
        unreplaced.forEach((replacement, items) -> items.forEach((item, reason) -> {
            var row = new LinkedHashMap<String, Object>();
            row.put("item", item);
            row.put("reason", reason);
            row.put("replaces", replacement.tool());
            if (!result.contains(row)) result.add(row);
        }));
        return result;
    }

    /** A body's worn tool is spent on its work: these, which its replacement takes, could not be had. */
    void replacementMissing(String body, String tool, Map<String, String> items) {
        var known = unreplaced.computeIfAbsent(new Replacement(body, tool), ignored -> new LinkedHashMap<>());
        // Found nowhere again after looking from elsewhere is nothing new to tell.
        if (known.keySet().containsAll(items.keySet())) return;
        known.putAll(items);
        context.hub().emit(id, "job_replacement_missing", Map.of("body", body, "tool", tool, "items", new TreeMap<>(items)));
    }

    /** The body made one of these after all. */
    void replacementMade(String body, String tool) { unreplaced.remove(new Replacement(body, tool)); }

    @Override public Map<String, Object> snapshot() {
        var bodies = new LinkedHashMap<>(departed);
        parked.forEach((body, away) -> bodies.put(body, away.report()));
        workers.forEach((body, worker) -> bodies.put(body, worker.snapshot()));
        var result = new LinkedHashMap<String, Object>();
        result.put("phase", phase);
        result.put("want", request.wants());
        var reported = reported();
        result.put("have", wants.have(request.wants(), reported));
        result.put("short", wants.shortage(request.wants(), reported));
        result.put("plan", workers.values().stream().flatMap(w -> w.planRows().stream()).toList());
        result.put("bodies", bodies);
        result.put("stations", supply.snapshot(tick).get("stations"));
        result.put("furnaces", furnaces.snapshot());
        result.put("missing", missing());
        var surplus = new TreeMap<String, Integer>();
        workers.values().forEach(w -> w.surplus().forEach((item, n) -> surplus.merge(item, n, Integer::sum)));
        result.put("surplus", surplus);
        result.put("stop", stop);
        result.put("milestones", Map.copyOf(milestones));
        return Collections.unmodifiableMap(result);
    }

    private void phase(String next) {
        if (phase.equals(next)) return;
        phase = next;
        milestones.putIfAbsent(next, tick);
        context.hub().emit(id, "job_phase", Map.of("phase", next));
    }

    @Override public void cancel(String why) {
        if (!status.terminal()) end(JobStatus.CANCELLED, "cancelled");
    }

    private void end(JobStatus finish, String reason) {
        status = finish;
        stop = reason;
        workers.values().forEach(GatherWorker::cancel);
        furnaces.releaseAll();
        if (finish == JobStatus.DONE) phase("done");
    }
}
