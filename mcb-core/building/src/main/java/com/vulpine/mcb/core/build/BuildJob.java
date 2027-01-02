package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceStatus;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.build.order.UseCell;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.site.SitePlan;
import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.consume.Consumables;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.job.DelegatingRoute;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Building one template as one shared job (arch.md "build"). The job owns the board (the single live
 * truth, fed by {@link #changes()}), the deferrals and one {@link Worker} per member body; claims and
 * the supply ledger come from the host. Members join and leave at any tick, mid-phase too; a worker the
 * stall rule stops leaves through the hub and the others take its cells once its claims are gone.
 * The job ends DONE when the board matches the template and no scaffold stands, or at the milestone
 * {@code until} names, and in either case with no body shut in; FAILED when its members stalled out or nobody has
 * had anything to do for {@link #BLOCKED_TICKS} ticks with nothing left to wait for (stop {@link #SHUT_IN} when
 * all that is left is a body nothing gets out); CANCELLED on cancel.
 */
public final class BuildJob implements Job {
    /** All members idle this long, with no deferral that time alone ends: nothing more will happen. */
    public static final long BLOCKED_TICKS = 60;
    public static final String KIND = "build";
    /** How often the bodies look what hangs and stands in the build: no change of a block tells of it. */
    private static final int LOOK_TICKS = 20;
    /** Why a job stopped when all that was left was a body shut in that nothing gets out. */
    static final String SHUT_IN = "shut_in";
    /** Why a worker dropped out, and the job's stop when the last one did: its own code threw. */
    static final String WORKER_ERROR = "worker_error";
    /** The stop of a job whose last body died, and that body's state. */
    static final String DIED = "died";
    /** The newest worker errors the report keeps. */
    static final int MAX_WORKER_ERRORS = 8;
    /** The standing scaffolds a snapshot lists and a resumed job takes over. */
    public static final int MAX_SCAFFOLDS = 4096;

    private final String id;
    private final Crew crew;
    private final BuildContext ctx;
    private final Map<String, Worker> workers = new LinkedHashMap<>();
    /** One route per body for its whole stay, whatever becomes of its worker. */
    private final Map<String, Route> routes = new HashMap<>();
    private final Map<String, WorkerStats> stats = new LinkedHashMap<>();
    private final Map<String, Long> milestones = new LinkedHashMap<>();
    private final List<Map<String, Object>> longStops = new ArrayList<>();
    private final List<Map<String, Object>> workerErrors = new ArrayList<>();
    private final int total;
    private JobStatus status = JobStatus.RUNNING;
    private Phase phase;
    private String stop;
    private String stallReason;
    private boolean stalledOut;
    /** Why the last body left ({@link #DIED} or "left"), once the crew is empty; the job ends on it. */
    private String crewGone;
    /** What the last gather errand was for and how it failed, and how many times in a row it failed just so. */
    private Map<String, Integer> gatherWant = Map.of();
    private String gatherReason = "";
    private int gatherFailures;
    /** Set when a material cannot be had: the job ends with this named once its towers are down. */
    private String gatherFailed;
    /** The structure cannot go on: what towers stand come down before the job ends. */
    private boolean abandoned;
    /**
     * The watch box is at least this far round the template: a tower stands up to three columns off its
     * target and a bridge runs six out from it, and a scaffold outside the box would never be seen by the
     * board, so never cleaned up.
     */
    static final int SCAFFOLD_ROOM = 8;
    /** How far from the template's box the job reads its crew's containers. */
    static final int CHEST_RANGE = 64;

    /** The most temporary blocks a done job lists as left standing. */
    static final int LEFTOVER_SAMPLE = 16;

    /** The temporary blocks a DONE job left standing because nothing could get to them, each with the reason. */
    private final List<Map<String, Object>> leftover = new ArrayList<>();
    private final List<Map<String, Object>> unrestored = new ArrayList<>();
    private long idleTicks;
    /** The tick {@link #idleTicks} counts up to. */
    private long idleUntil;
    /** What the last {@code job_shortfall} about scaffolding and temporary blocks said. */
    private Map<String, Integer> lacking = Map.of();
    /** The board as it was when the cells set aside were last all looked at again. */
    private long raisedAt = -1;
    private long tick;
    private long firstTick = -1;
    /** The site audit passed once; the site is never entered again (the structure's own edits are not site work). */
    private boolean siteReady;
    /** Every cell of the site was seen, with nothing in it the job must not touch. */
    private boolean siteSeen;
    /** The site was looked over since a chunk of it last loaded. */
    private boolean siteLooked;
    /** What the job must not touch and was in the site when it began: it ended on that. */
    private Map<Cell, String> inTheWay = Map.of();
    /** The template's cells, as a box. */
    private final Box site;
    /** What {@link #goOn} was given, until the first tick has taken the rest of it. */
    private Map<String, Object> resumed = Map.of();
    /** The ticks earlier jobs of this build ran. */
    private long elapsedBefore;

    private BuildJob(String id, Template template, BuildOptions options, BuildContext ctx, Phase first) {
        this.id = id;
        this.ctx = ctx;
        this.site = BuildBoard.box(template);
        // the box reaches the hill dirt the site may cut (a block there that nobody reports would leave the plan stale)
        int room = Math.max(options.margin() + SiteRules.BORROW_RADIUS, SCAFFOLD_ROOM);
        BuildBoard board = new BuildBoard(template, ctx.facts(), ctx.world(), BuildBoard.watchBox(template, room));
        board.walkers(this::walker);
        // the crew's chests near the site are the job's to read; one inside the template is in the way, not a store
        Box site = BuildBoard.watchBox(template, 0);
        ctx.ledger().scope(c -> !site.contains(c) && site.near(c, CHEST_RANGE));
        this.crew = new Crew(id, board, ctx, options, TaskSource.standard());
        siteReady = first != Phase.SITE;
        crew.phase(first);
        this.total = template.blocks().size();
        // a crafting station must never be put down where the house goes; a tower on a box's lid comes off it
        ctx.ledger().protect(c -> board.index(c) >= 0 && !crew.spareScaffold(c));
        ctx.ledger().walkRules(this::walkRules);
        ctx.ledger().onShortfall(items -> {
            Map<String, Integer> plain = ItemKey.plainOnly(items);
            if (!plain.isEmpty()) ctx.hub().emit(id, "job_shortfall", Map.of("items", plain));
        });
    }

    public static BuildJob create(String id, Template template, BuildOptions options, BuildContext ctx) {
        return create(id, template, options, ctx, Phase.SITE);
    }

    /** Starts from a stage whose terrain has already been prepared. The template is still audited live. */
    public static BuildJob create(String id, Template template, BuildOptions options, BuildContext ctx, Phase first) {
        if (first != Phase.SITE && first != Phase.STRUCTURE && first != Phase.DETAILS) {
            throw new IllegalArgumentException("invalid starting phase: " + first);
        }
        // site preparation would clear a finished build that stays owned: a template over one is never started
        Map<String, Set<Cell>> kept = ctx.hub().keptOwnersOf(ctx.dimension(), template.cells().keySet());
        if (!kept.isEmpty()) throw new IllegalArgumentException("kept_cells: " + kept.keySet().iterator().next());
        return new BuildJob(id, template.buildable(), options, ctx, first);
    }

    @Override public String id() { return id; }

    @Override public String kind() { return KIND; }

    @Override public JobStatus status() { return status; }

    public BuildBoard board() {
        return crew.board;
    }

    /** The cells whose changes the host must report to {@link #changes()}. */
    public Box watchBox() {
        return crew.board.watch();
    }

    /** The cells a walk must not edit: what the template builds and the job's protected cells. */
    public java.util.Set<Cell> protectedCells() {
        return java.util.Collections.unmodifiableSet(crew.kept());
    }

    /** Moves when the job's cells or their blocks change: other jobs waiting on them look again then. */
    @Override
    public long cellsVersion() {
        return crew.board.version();
    }

    /** What the template builds or leaves empty, the job's protected cells and its scaffolds. */
    @Override
    public boolean owns(Cell c) {
        return crew.board.index(c) >= 0 || crew.guarded().contains(c) || crew.board.scaffolds().containsKey(c);
    }

    /**
     * What stays this job's once it is DONE: the cells the template builds or leaves empty, but not its scaffolds
     * (gone by then) and not the cells it protects (chests, a crafting table, a request's own {@code protected_cells}).
     * Nothing for a job stopped at a milestone ({@code until}): that is one phase of a build, and the next phase's job
     * works the same cells.
     */
    @Override
    public Set<Cell> keeps() {
        if (!"done".equals(stop)) return Set.of();
        Set<Cell> not = new TreeSet<>(crew.guarded());
        not.addAll(crew.board.scaffolds().keySet());
        return crew.board.template().cells().where(i -> true).but(not, Set.of());
    }

    /** What the job still needs for its remaining cells (a walk must not spend it). */
    public Map<String, Integer> reservedItems() {
        return crew.work(tick).plan().unbuilt();
    }

    /** Both of the above as one value: what every walk of the job is made under, a worker's and a fetch's. */
    public WalkRules walkRules() {
        return crew.walkRules(tick);
    }

    /** Times the build rules were evaluated so far (a cost figure for the bench). */
    public int plans() {
        return crew.plans();
    }

    /**
     * A resumed job takes over the scaffolds the saved attempt left standing (a stage's
     * {@code scaffolds}): they are the job's to take down, not someone else's blocks to leave alone.
     */
    public void adoptScaffolds(Iterable<Cell> cells) {
        for (Cell c : cells) {
            String state = ctx.world().state(c);
            if (state == null || States.AIR.contains(States.parse(state).name())) continue;
            int i = crew.board.index(c);
            if (i >= 0 && States.classify(crew.board.target(i), state, false) == Verdict.OK) continue;
            crew.board.expectScaffold(c, state, id, tick);
            changed(c, BlockState.AIR, state);
            crew.siteScaffoldGone(c);
        }
    }

    /** How far the build is, but for what the world shows: {@link #goOn} takes it back. */
    @Override
    public Optional<Saved> saved() {
        return Optional.of(new Saved(site, SavedBuild.of(this, tick)));
    }

    /**
     * Before the job starts: it goes on from where an earlier job of the same request was ({@link #saved}), after the
     * server went down with it. A site that was ready is not prepared again: what stands in it now is the build.
     */
    public void goOn(Map<String, Object> progress) {
        SavedBuild.restore(progress, crew, id);
        resumed = progress;
        elapsedBefore = progress.containsKey("elapsed") ? CellLists.number(progress.get("elapsed"), "elapsed") : 0;
        if (Boolean.TRUE.equals(progress.get("site_ready")) && !siteReady) {
            siteReady = true;
            crew.phase(Phase.STRUCTURE);
        }
    }

    boolean siteReady() { return siteReady; }

    /** The part of the progress that is told in ticks. */
    private void resumeClock(long tick) {
        CellLists.map(resumed.get("milestones"), "milestones")
            .forEach((name, age) -> milestones.put(name, tick - CellLists.number(age, "milestones")));
        SavedBuild.restoreBatches(resumed, crew, tick);
        resumed = Map.of();
    }

    /** Where the host reports every block change in {@link #watchBox()}, whoever made it. */
    public WorldChanges changes() {
        return this::changed;
    }

    private void changed(Cell c, String oldState, String newState) {
        BuildBoard board = crew.board;
        boolean wasForeign = board.foreign().containsKey(c);
        boolean wasScaffold = board.scaffolds().containsKey(c);
        board.onChange(c, oldState, newState);
        crew.waysOut.changed(c);
        crew.siteWalks.changed(c);
        if (!States.isScaffolding(oldState) && !States.isScaffolding(newState)) {
            crew.digIns.changed(c);
            crew.ledges.changed(c);
        }
        if (!board.watch().contains(c)) return;
        boolean isScaffold = board.scaffolds().containsKey(c);
        if (!isScaffold) crew.siteScaffoldGone(c);
        else if (!wasScaffold && crew.phase() == Phase.SITE && tick > 0) crew.siteScaffold(c);
        // a body that opens a barrel by its work must not wipe out what it just failed at beside it
        if (!States.onlyInUse(oldState, newState)) crew.deferrals.changed(c, tick);
        crew.scaffolding.changed(c, oldState, newState);
        crew.openings.changed(c, oldState, newState);
        crew.breakOuts.changed(c, oldState, newState);
        if (crew.phase() == Phase.SITE) {
            crew.siteDrops.changed(c, oldState, newState, tick);
            if (States.isScaffolding(oldState) || board.index(c) >= 0) crew.fallen.changed(c, oldState, newState, tick);
        } else {
            crew.fallen.changed(c, oldState, newState, tick);
        }
        // a container nobody could fill stays set aside when it only flickers (a hopper's redstone, a barrel's lid)
        boolean flickers = !board.contents().done(c) && oldState != null && newState != null
            && States.parse(oldState).name().equals(States.parse(newState).name());
        if (board.verdict(c) == Verdict.OK && !flickers) crew.deferrals.done(c);
        if (!wasForeign && board.foreign().containsKey(c)) {
            ctx.hub().emit(id, "job_foreign", Map.of("cell", c.text(), "state", newState));
        }
    }

    private String walker(Cell c, String state) {
        for (Map.Entry<String, Worker> w : workers.entrySet()) {
            if (w.getValue().laying(c, state)) {
                crew.walkScaffold(w.getKey(), c);
                return w.getKey();
            }
        }
        return null;
    }

    Map<String, Worker> workers() {
        return workers;
    }

    /** The route of the body's agenda: the worker it has now. */
    @Override
    public Optional<Route> route(String bodyId) {
        return Optional.of(routes.computeIfAbsent(bodyId, id -> new DelegatingRoute(() -> workers.get(id))));
    }

    /**
     * A body is asked to take a part of the build: "north", "south", "east", "west", "upstairs", "downstairs" or "roof"; null
     * takes the wish back. While nothing of the part is ready the body works where it is needed.
     */
    @Override
    public void part(String bodyId, String part) {
        crew.parts.wish(bodyId, part == null ? null : Parts.Part.of(part));
    }

    @Override
    public void join(Body body) {
        if (status.terminal() || workers.containsKey(body.id())) return;
        WorkerStats s = stats.computeIfAbsent(body.id(), k -> new WorkerStats());
        s.state = "idle";
        // every walk the job sends the body on is watched: the ground it digs out is put back in cleanup
        Set<String> free = new java.util.HashSet<>(crew.templateItems);
        free.add("scaffolding"); // a creative player has scaffolding too
        Body traced = new TracedBody(body, walk -> {
            crew.restores.watch(walk);
            crew.sent(body.id(), walk);
        }, free, crew.board.template().exactItems());
        workers.put(body.id(), new Worker(crew, traced, s));
        crew.add(traced);
        ctx.ledger().track(body);
    }

    @Override
    public void died(String bodyId, String killedBy) {
        Worker w = workers.get(bodyId);
        if (w != null) crew.lostBags.died(bodyId, w.body().pose().cell(), w.bag(), tick);
    }

    @Override
    public void leave(String bodyId) {
        shareDone.remove(bodyId);
        routes.remove(bodyId);
        Worker w = workers.remove(bodyId);
        if (w == null) return;
        String why = w.body().vitals().health() <= 0 ? DIED : "left";
        if (w.stopReason() == null) w.stop(why);
        longStops.addAll(w.longStops());
        crew.remove(bodyId);
        ctx.ledger().furnaces().left(bodyId);
        ctx.ledger().untrack(bodyId);
        if (workers.isEmpty()) crewGone = why;
    }

    @Override
    public void cancel(String why) {
        end(JobStatus.CANCELLED, "cancelled");
    }

    /** Each worker eats at its own break, and looks for food when it has none ({@code Consumables}). */
    @Override public boolean feeds(String bodyId) { return true; }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        this.tick = tick;
        // The server took the last body out (it died or went): nobody is left to build. The stall rule and a
        // broken worker name their own end in progress() the tick they drop the last one.
        if (workers.isEmpty() && crewGone != null && !stalledOut) {
            end(JobStatus.FAILED, crewGone);
            return;
        }
        crew.newTick();
        crew.waits.lift();
        if (firstTick < 0) {
            firstTick = tick;
            crew.supplies.begins(tick);
            resumeClock(tick);
            // what an earlier phase of the build left cooking is this job's to collect
            ctx.ledger().furnaces().inherit(tick);
            Map<String, Integer> special = crew.specials.wanted();
            if (!special.isEmpty()) ctx.hub().emit(id, "job_special_items", Map.of("items", special));
        }
        ctx.ledger().furnaces().tick(tick);
        crew.board.prune(tick);
        crew.deferrals.prune(tick);
        crew.fallen.look(tick);
        if ((tick - firstTick) % LOOK_TICKS == 0) {
            crew.board.look(ctx.entities());
            crew.board.lookForRestored();
        }
        if (crew.phase() == Phase.SITE) crew.siteDrops.look(tick);
        if (crew.lookForLoaded()) siteLooked = false;
        if (!siteReady && !siteFree()) return;
        if (!siteReady && !leaveSite(tick)) return;
        if (phase == null || phase != crew.phase()) enter(crew.phase());
        // a tick that set cells aside learned something: the plan behind them is new, so it is not idle
        long generation = crew.deferrals.generation();
        boolean worked = false;
        for (Worker w : List.copyOf(workers.values())) {
            try {
                worked |= w.tick(tick) != WorkerStats.Use.IDLE;
                if (w.readyToLeave()) dropStalled(w);
                collectRestock(w);
            } catch (RuntimeException e) {
                dropBroken(w, e);
            }
        }
        worked |= crew.deferrals.generation() != generation;
        // ticks on which one had yet to look whether there is work for it count once it has looked and found none
        long sure = workers.values().stream().mapToLong(Worker::decidedUntil).min().orElse(tick);
        idleTicks = worked || workers.isEmpty() ? 0 : idleTicks + Math.max(0, sure - idleUntil);
        idleUntil = worked ? tick : Math.max(idleUntil, sure);
        if (idleTicks > 0) tellLacking();
        progress(tick);
    }

    /** A gather errand ended: a failure is told again once; the same failure twice in a row gives the material up. */
    private void collectRestock(Worker w) {
        Worker.Restocked r = w.takeRestocked();
        if (r == null) return;
        if (r.gained()) {
            gatherFailures = 0;
            return;
        }
        gatherFailures = r.want().equals(gatherWant) && r.reason().equals(gatherReason) ? gatherFailures + 1 : 1;
        gatherWant = r.want();
        gatherReason = r.reason();
        ctx.hub().emit(id, "job_gather_failed", Map.of("items", new LinkedHashMap<>(r.want()), "reason", r.reason(),
            "times", gatherFailures));
        if (gatherFailures >= 2) {
            gatherFailed = r.reason();
            stallReason = "gather_failed: " + r.reason() + " " + r.want();
            abandon();
        }
    }

    private void abandon() {
        abandoned = true;
        crew.abandoned(true);
    }

    /**
     * Nobody can go on for want of a material: a body with nothing in flight goes to get it, as a person would (the host's
     * gather, over what the house and the build's own items are not). False when there is no way to or nobody to send.
     */
    private boolean restock(Plan plan) {
        if (gatherFailed != null || abandoned) return false;
        Map<String, Integer> want = wanted(plan);
        if (want.isEmpty() || workers.values().stream().anyMatch(Worker::restocking)) return false;
        for (Worker w : workers.values()) {
            if (w.busy() || w.stopReason() != null) continue;
            w.restock(ctx.restock().errand(w.body(), want, crew.board.template().blocks().but(Set.of(), crew.guarded()), Set.copyOf(plan.unbuilt().keySet()),
                reserve(plan, want)), want);
            idleTicks = 0;
            return true;
        }
        return false;
    }

    /** What the build still places that the errand was not sent for: the gather leaves that in the chests. */
    private Map<String, Integer> reserve(Plan plan, Map<String, Integer> want) {
        Map<String, Integer> out = new LinkedHashMap<>(crew.ledger().need());
        plan.unbuilt().forEach((item, n) -> out.merge(item, n, Math::max));
        out.keySet().removeAll(want.keySet());
        return out;
    }

    /** What the cells and the way to them lack and nobody has. */
    private Map<String, Integer> wanted(Plan plan) {
        Map<String, Integer> out = ItemKey.plainOnly(plan.shortfall());
        crew.scaffolding.lacking().forEach((item, n) -> out.merge(item, n, Math::max));
        return out;
    }

    /** Nobody works and what would put a cell in reach is not to be had: the host is told, while something can still come of it. */
    private void tellLacking() {
        Map<String, Integer> now = crew.scaffolding.lacking();
        if (now.equals(lacking)) return;
        lacking = now;
        if (!now.isEmpty()) ctx.hub().emit(id, "job_shortfall", Map.of("items", new LinkedHashMap<>(now)));
    }

    /** A job whose last body went hungry with no food to be had says so; any other stall is "stalled". */
    private String stalledEnd() {
        return Consumables.NO_FOOD.equals(stallReason) || WORKER_ERROR.equals(stallReason) ? stallReason : "stalled";
    }

    /**
     * The worker's own code threw: it drops out loudly, with the error in the report, and the rest of the crew picks up
     * its share (its claims go with it). With nobody left the job fails naming the error.
     */
    private void dropBroken(Worker w, RuntimeException error) {
        String body = w.body().id();
        if (!workers.containsKey(body)) throw error; // it already left: this is the job's own code
        w.broke(error);
        stallReason = WORKER_ERROR;
        if (workerErrors.size() >= MAX_WORKER_ERRORS) workerErrors.removeFirst();
        workerErrors.add(Map.of("body", body, "tick", tick, "error", error.toString()));
        ctx.hub().dropBroken(id, body, "worker " + body, error);
        if (workers.isEmpty()) stalledOut = true;
    }

    /** The stall rule ended this worker: it leaves through the hub, its claims go with it. */
    private void dropStalled(Worker w) {
        String body = w.body().id();
        stallReason = w.stopReason();
        w.stop("stalled");
        ctx.hub().emit(id, "job_worker_stalled", Map.of("body", body, "reason", stallReason));
        ctx.hub().leave(id, body);
        if (workers.isEmpty()) stalledOut = true;
    }

    /**
     * While the site is not ready the job is in SITE; the tick the audit finds nothing left to break or fill
     * emits {@code site_ready} once and hands the workers the structure. False when that ends the job
     * ({@code until} = site). A job that ends there stays in SITE while a body is still on its way out of a pocket.
     */
    private boolean leaveSite(long tick) {
        boolean untilSite = BuildOptions.UNTIL_SITE.equals(crew.options.until());
        if (!crew.siteAudit(tick).ready() || crew.siteCleanupLeft(tick) || untilSite && holdsTheEnd()) {
            enter(Phase.SITE);
            return true;
        }
        siteReady = true;
        milestones.put("site_ready", tick);
        ctx.hub().emit(id, "job_milestone", Map.of("name", "site_ready", "tick", tick));
        if (untilSite) {
            enter(Phase.SITE);
            end(JobStatus.DONE, "until_site");
            return false;
        }
        crew.phase(Phase.STRUCTURE);
        return true;
    }

    private void enter(Phase now) {
        if (now == phase) return;
        phase = now;
        crew.phase(now);
        ctx.hub().emit(id, "job_phase", Map.of("phase", now.text()));
    }

    /**
     * Nobody can do anything, but a block has changed since the cells set aside were all last looked at: what
     * kept a body from them may be far from them (a bridge, a door, a tunnel), so they are looked at once more
     * before the job is called blocked. Without a change the answer would be the same.
     */
    private boolean raiseAgain() {
        long version = crew.board.version();
        if (version == raisedAt) return false;
        Set<Cell> stanceless = new HashSet<>();
        for (Cell c : crew.deferrals.active(tick)) {
            if (crew.deferrals.stanceless(c, tick)) stanceless.add(c);
        }
        if (!crew.deferrals.raise()) return false;
        crew.scaffolding.retry(stanceless);
        raisedAt = version;
        idleTicks = 0;
        return true;
    }

    /** Nobody can do anything with a block out: it goes back first. */
    private boolean closeUp() {
        boolean out = crew.openings.abandon();
        out |= crew.breakOuts.abandonAll(tick);
        if (!out) return false;
        idleTicks = 0;
        return true;
    }

    /**
     * Nobody can do anything, but a body is shut in and a way out failed: a fall or a walk ({@link ShutIn#retry}), or
     * one through the job's blocks that is only waiting out its time ({@link BreakOuts#retry}). It is tried now.
     */
    private boolean retryWaysOut() {
        if (!anyShutIn()) return false;
        boolean changed = crew.breakOuts.groundChanged();
        boolean again = false;
        for (Worker w : workers.values()) again |= w.retryWayOut(changed);
        again |= crew.breakOuts.retry(tick);
        if (!again) return false;
        idleTicks = 0;
        return true;
    }

    /**
     * The site ended the job: stuck on cells nothing can reach or break, cells that never loaded, or, in a job that
     * ends with a site that is ready, on a body nothing gets out.
     */
    private void siteEnds(long tick) {
        if (stalledOut && workers.isEmpty()) {
            end(JobStatus.FAILED, stalledEnd());
        } else if (idleTicks >= BLOCKED_TICKS && !crew.waits.any() && crew.deferrals.onlyNoStance(tick) && !crew.occupiedTarget(shutInBodies(), tick)
            && !crew.waitingForSiteDrops(tick) && !crew.fallen.waiting(tick) && !crew.towerToCome(tick)
            && workers.values().stream().noneMatch(w -> w.backingOff(tick)) && allLooked(tick) && !closeUp() && !raiseAgain() && !retryWaysOut()) {
            SiteTasks.Audit audit = crew.siteAudit(tick);
            if ((audit.ready() || crew.onlyWalledIn(tick) && !BuildOptions.UNTIL_SITE.equals(crew.options.until())) && !anyShutIn()) {
                if (!crew.siteScaffolds().isEmpty()) leaveLeftovers(tick);
                siteReady = true;
                milestones.put("site_ready", tick);
                ctx.hub().emit(id, "job_milestone", Map.of("name", "site_ready", "tick", tick));
                if (BuildOptions.UNTIL_SITE.equals(crew.options.until())) end(JobStatus.DONE, "until_site");
                else crew.phase(Phase.STRUCTURE);
                return;
            }
            end(JobStatus.FAILED, audit.ready() && anyShutIn() ? SHUT_IN
                : audit.stop() == SiteTasks.Stop.UNKNOWN ? "site_unknown" : "site_blocked");
        }
        if (!status.terminal()) reportShareDone(tick);
    }

    /**
     * Something stands in the site that the job must not touch: a container or a protected cell. The build was put
     * in the wrong place, so it ends before a tree is cut or a cell cleared, and says what is where. Looked at until every
     * cell of the site has been seen. False when the job has ended.
     */
    private boolean siteFree() {
        if (siteSeen || siteLooked) return true;
        siteLooked = true; // what did not read is looked at again when a chunk of it has loaded
        SitePlan.InTheWay found = crew.inTheWay();
        siteSeen = found.unknown() == 0;
        if (found.cells().isEmpty()) return true;
        inTheWay = found.cells();
        List<Object> rows = Snapshot.blocked(inTheWay, ctx.world());
        ctx.hub().emit(id, "job_site_blocked", Map.of("cells", rows, "count", inTheWay.size()));
        end(JobStatus.FAILED, "site_blocked");
        return false;
    }

    /** What keeps the site from being ready, by cell. */
    Map<Cell, String> siteBlocked() {
        return inTheWay.isEmpty() ? crew.siteBlocked() : inTheWay;
    }

    /** Phase, milestones and the end of the job, from the board as it stands after this tick's work. */
    private void progress(long tick) {
        if (!siteReady) {
            siteEnds(tick);
            return;
        }
        if (crew.herd.busy()) { // the golem's blocks and the open gate are no work for the others
            enter(Phase.ANIMALS);
            idleTicks = 0;
            return;
        }
        crew.entrance.look(tick);
        // a crew that tries the same few cells again and again is not idle, and gets nowhere all the same
        crew.orderLatches(crew.wide() && lastOnes != null ? Math.max(idleTicks, tick - gotOnAt - NOWHERE_FOR) : idleTicks, tick);
        Plan plan = crew.work(tick).plan();
        boolean open = plan.placeList().farStructure() > 0 || plan.places().stream().anyMatch(c -> c.structure() && !crew.held(c.cell()));
        boolean untilStructure = BuildOptions.UNTIL_STRUCTURE.equals(crew.options.until());
        // A structure cell nobody can place holds up no detail, nor does what waits only on it; a tower still to
        // go up for one does. A job that ends with the structure has no details to go on with.
        boolean structureLeft = open && !structurePassed && (untilStructure
            || StructureLeft.any(plan, crew.deferrals, tick, crew.held(), crew::stuck) || crew.structureTowerToCome(tick));
        // such a job stays in its structure while a body is still on its way out of it, or a batch it cooked is ready
        // to collect (what still cooks is the next phase's to collect: handOver)
        boolean held = untilStructure && !open && (holdsTheEnd() || crew.smelting.ready(tick));
        boolean unfinished = !plan.finished() || crew.board.count(Verdict.UNKNOWN) != 0 || crew.breakOuts.live() || crew.wrongLeft(tick);
        boolean towersUp = abandoned && (!crew.board.scaffolds().isEmpty() || crew.holesLeft());
        // Only doors a body walked through are open: in the clean-up they are the last thing to shut, not a reason to go back
        // to the details (and shut a door in the face of a body on its way out, who then opens it again).
        boolean doorsLeft = unfinished && phase == Phase.CLEANUP && crew.board.count(Verdict.UNKNOWN) == 0
            && !crew.breakOuts.live() && onlyHandDoors(plan);
        boolean keepCleaning = doorsLeft && cleanupLeft(tick);
        Phase now = towersUp ? Phase.CLEANUP
            : structureLeft || held ? Phase.STRUCTURE
            : unfinished && !keepCleaning ? Phase.DETAILS
            : keepCleaning || cleanupLeft(tick) ? Phase.CLEANUP : Phase.DONE;
        enter(now == Phase.DONE && crew.herd.open() ? Phase.ANIMALS : now);
        if (!open && !milestones.containsKey("structure_done")) {
            milestones.put("structure_done", tick);
            ctx.hub().emit(id, "job_milestone", Map.of("name", "structure_done", "tick", tick));
        }
        if (now == Phase.STRUCTURE && standsStill(plan, now, tick) && plan.places().stream().anyMatch(c -> !c.structure() || machineWaits(c))) {
            ctx.hub().emit(id, "job_details_first", Map.of("left", plan.places().size(), "tick", tick));
            structurePassed = true;
            gotOnAt = tick;
            return;
        }
        if (standsStill(plan, now, tick)) {
            ctx.hub().emit(id, "job_clean_up_first", Map.of("left", plan.places().stream().limit(40).map(c -> c.cell().text()).toList(), "tick", tick));
            abandon();
            idleTicks = 0;
            return;
        }
        Map<String, Integer> want = wanted(plan);
        // a body out gathering what the house no longer lacks (the chests were refilled meanwhile) is called back
        for (Worker w : workers.values()) w.recall(want);
        // what the house still needs is cooking: the idle bodies wait for it, nobody goes to get it elsewhere
        boolean cooking = crew.smelting.waitFor(want, waitingOnCook(), tick);
        if (now != Phase.DONE && !(untilStructure && !open && !held)) reportShareDone(tick);
        if (untilStructure && !open && !held) end(JobStatus.DONE, "until_structure");
        else if (now == Phase.DONE) {
            if (crew.latchesLeft(tick) || animalsLeft(tick)) idleTicks = 0;
            else if (!crew.rails.amiss().isEmpty()) end(JobStatus.FAILED, "rails_lie_wrong");
            else {
                List<Map<String, Object>> left = crew.herd.stock().left();
                if (!left.isEmpty()) ctx.hub().emit(id, "job_animals_left", Map.of("animals", left));
                enter(Phase.DONE);
                end(JobStatus.DONE, "done");
            }
        }
        else if (stalledOut && workers.isEmpty()) end(JobStatus.FAILED, stalledEnd());
        else if (abandoned && !towersUp && !holdsTheEnd()) { // the towers are down: now it ends
            if (!goOn(plan, tick)) endBlocked(plan, tick);
        }
        else if (!cooking && stuck(tick) && crew.pourUnfilled(plan)) idleTicks = 0;
        // what only the owner can bring holds up nothing: the build goes on without it, and ends well
        else if (!cooking && stuck(tick) && crew.leaveSpecials(plan)) idleTicks = 0;
        else if (!cooking && stuck(tick) && crew.deferrals.onlyStanceless(tick) &&!crew.deferrals.onlyNoStance(tick)) {
            // only a stand being avoided for a while is left: that comes back with time, but what nobody has does not
            if (!crew.supplies.unopened() && !want.isEmpty()) restock(plan);
        } else if (!cooking && stuck(tick) && crew.deferrals.onlyNoStance(tick)
            && !closeUp() && !raiseAgain() && !retryWaysOut()) {
            // all that is left is to get a body out, and nothing does
            if (anyShutIn() && (held || !unfinished && crew.board.scaffolds().isEmpty())) {
                end(JobStatus.FAILED, SHUT_IN);
                return;
            }
            // The house is done and only temporary blocks nobody can get to, holes nothing held can fill,
            // or cleanup that cannot progress remain: they stay, named, and the job is done rather than failed.
            if (now == Phase.CLEANUP && !unfinished && !anyShutIn() && !abandoned) {
                if (!crew.board.scaffolds().isEmpty()) leaveLeftovers(tick);
                if (crew.restores.open()) leaveUnrestored(tick);
                end(JobStatus.DONE, "done");
                return;
            }
            if (!abandoned && (crew.lookFurther() || crew.goOnWithoutStuck(plan))) {
                idleTicks = 0;
                return;
            }
            // short of a material: it is gone for before the job is called blocked
            if (restock(plan)) return;
            // the structure cannot go on: its towers come down before the job ends, not after
            if (!abandoned && !crew.board.scaffolds().isEmpty()) {
                abandon();
                idleTicks = 0;
                return;
            }
            if (!goOn(plan, tick)) endBlocked(plan, tick);
        }
    }

    /**
     * The job gave its last blocks up, and with its towers down there is one that could go in after all: it goes on, as long as it got further since
     * it last did. One bot's scaffold had shut the stairs, the others found no way up three times, and the job ended with one block of a floor
     * missing that everybody could walk to ({@code WideSiteTest}, December 31).
     */
    private boolean goOn(Plan plan, long tick) {
        // what nobody could get may lie there now that the towers are down: the scaffolding they were made of
        boolean had = gatherFailed != null && !gatherWant.isEmpty() && gatherWant.entrySet().stream()
            .allMatch(w -> crew.stock().getOrDefault(w.getKey(), 0) + crew.fallen.lyingCounts(tick).getOrDefault(w.getKey(), 0) >= w.getValue());
        if (!abandoned || (gatherFailed != null ? !had : !crew.wide())) return false;
        int done = crew.board.count(Verdict.OK);
        if (done <= gaveUpAt || plan.places().stream().noneMatch(c -> c.status() == PlaceStatus.READY)) return false;
        gaveUpAt = done;
        abandoned = false;
        structurePassed = false;
        gatherFailed = null;
        gatherFailures = 0;
        crew.abandoned(false);
        crew.deferrals.raise();
        idleTicks = 0;
        return true;
    }

    /**
     * The structure stood still over cells nobody gets to: the details have their turn before anything comes down. The base went on to its clean-up with 370
     * blocks of glass, hanging parts and what sets its machines off still to go in, and none of those had ever been tried (live, January 1).
     */
    private boolean structurePassed;

    private static boolean machineWaits(PlaceCell c) {
        return c.status() == PlaceStatus.GLAZING_HELD;
    }

    /** After so long without getting on, what the machines hold back goes in as when nobody has had anything to do. */
    private static final int NOWHERE_FOR = 1_000;

    /** So long a wide site waits for its last blocks with nothing more of it getting done. */
    private static final int STANDSTILL = 4_000;
    /** The last blocks that have not been in yet, the fewest fittings that were ever left, and when one of them was last got done. */
    private Set<Cell> lastOnes;
    private int fewestFills = Integer.MAX_VALUE;
    private long gotOnAt;

    /**
     * A few blocks are left and for a long while none of them went in: the scaffolds come down first, then these are tried once more ({@link #goOn}), and
     * what still does not go in is named at the end. Each of the tower's last blocks had kept all its scaffolds standing in turn (live, January 1). What
     * is taken out to get at one of them and put back is no getting on, and no standstill either while they go in.
     */
    private boolean standsStill(Plan plan, Phase now, long tick) {
        if (!crew.wide() || crew.options.until() != null) return false;
        boolean few = plan.placeList().farStructure() == 0 && plan.places().size() <= LastWays.LAST_OF_MANY;
        if (!few) lastOnes = null;
        else if (lastOnes == null) lastOnes = plan.places().stream().map(c -> c.cell()).collect(Collectors.toCollection(HashSet::new));
        if (!few || abandoned || now == Phase.SITE || now == Phase.CLEANUP || plan.fills().size() < fewestFills | lastOnes.removeIf(c -> crew.board.verdict(c) == Verdict.OK)) gotOnAt = tick;
        fewestFills = Math.min(fewestFills, plan.fills().size());
        return few && !abandoned && (now == Phase.STRUCTURE || now == Phase.DETAILS) && tick - gotOnAt >= STANDSTILL
            && !crew.board.scaffolds().isEmpty() && crew.board.count(Verdict.UNKNOWN) == 0;
    }

    /** The blocks that stood when the job last went on after it had given up. */
    private int gaveUpAt = -1;

    /**
     * Nobody has done anything for {@link #BLOCKED_TICKS} and nothing outside the deferrals will change that: no wait on
     * another job, no body standing where a block goes, no tower still to go up, no chest being backed off from.
     */
    private boolean stuck(long tick) {
        return idleTicks >= BLOCKED_TICKS && !crew.comingDown() && !crew.waits.any() && !crew.occupiedTarget(shutInBodies(), tick) && !crew.towerToCome(tick)
            && !crew.fallen.waiting(tick) && workers.values().stream().noneMatch(w -> w.backingOff(tick)) && allLooked(tick);
    }

    /**
     * Nothing set aside comes back with time, and no body has yet to look at how things are now. One that has looks on
     * its next tick, paid for or not: what it waits to see may be the work that keeps the job from ending.
     */
    private boolean allLooked(long tick) {
        if (!crew.deferrals.onlyNoStance(tick)) return true;
        boolean all = true;
        for (Worker w : workers.values()) all &= w.looked();
        return all;
    }

    static final String SHARE_DONE = "share_done";
    private final Set<String> shareDone = new HashSet<>();

    /** A body idle this long with the job still going waits for something, though another body is at work. */
    static final long WAIT_TICKS = 20;

    /**
     * The bodies with nothing in flight that wait for the furnaces: every one while the whole job idles, and a body that
     * has had nothing to do for {@link #WAIT_TICKS} while a teammate is still at work (or out gathering).
     */
    List<String> waitingOnCook() {
        List<String> out = new ArrayList<>();
        for (Worker w : workers.values()) {
            if (w.busy() || w.stopReason() != null) continue;
            if (idleTicks > 0 || !w.shareDone() && w.idleFor(WAIT_TICKS)) out.add(w.body().id());
        }
        return out;
    }

    /**
     * Names, once a stretch of standing idle, a body that has nothing left to do while a teammate is still at work
     * (independent of background smelting for future phases).
     */
    private void reportShareDone(long tick) {
        if (idleTicks > 0) shareDone.clear();
        if (workers.size() <= 1 || idleTicks > 0) return;
        for (Map.Entry<String, Worker> e : workers.entrySet()) {
            Worker w = e.getValue();
            if (!w.shareDone()) {
                shareDone.remove(e.getKey());
            } else if (shareDone.add(e.getKey())) {
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("body", e.getKey());
                data.put("reason", SHARE_DONE);
                data.putAll(w.shareDoneLeft(tick));
                ctx.hub().emit(id, "job_wait", data);
            }
        }
    }

    /** The job ends without having built it all: what is short is named, and why nothing got it. */
    private void endBlocked(Plan plan, long tick) {
        // A fetch says what the chests lack; with no chest nobody fetches, and the bill still says what is short.
        // A chest that could not be reached and was never read may hold it all: the report then names the
        // chest, and what it may hold is unknown, not missing.
        List<Cell> unreachable = crew.supplies.unreachableChests();
        if (!unreachable.isEmpty()) {
            ctx.hub().emit(id, "job_chest_unreachable", Map.of("chests", unreachable.stream().map(Cell::text).toList()));
        }
        ctx.ledger().reportShortfall(plan.shortfall(), tick);
        String failing = crew.toolless().entrySet().stream().map(e -> e.getKey().text() + ": " + e.getValue()).findFirst()
            .orElse(gatherFailed != null ? null : crew.deferrals.givenUp(tick));
        if (failing != null) {
            stallReason = failing;
            end(JobStatus.FAILED, "stalled");
            return;
        }
        end(JobStatus.FAILED, gatherFailed != null ? "gather_failed" : crew.live().isEmpty() ? "blocked" : "tnt_would_go_off");
    }

    /** Names every temporary block left standing, and why nothing took it down, for the snapshot and the host. */
    private void leaveLeftovers(long tick) {
        Map<String, String> why = new LinkedHashMap<>();
        for (Map<String, Object> d : crew.deferrals.snapshot(tick)) {
            Object refusals = d.get("refusals");
            why.put((String) d.get("cell"), d.get("reason") + (refusals == null ? "" : " " + refusals));
        }
        List<String> lacking = crew.scaffolding.lacking().keySet().stream().toList();
        for (Cell c : crew.board.scaffolds().keySet()) {
            if (leftover.size() >= LEFTOVER_SAMPLE) break;
            String reason = why.getOrDefault(c.text(), "no_way_to_it") + (lacking.isEmpty() ? "" : " lacking " + lacking);
            leftover.add(Map.of("cell", c.text(), "reason", reason));
        }
        ctx.hub().emit(id, "job_leftover", Map.of("cells", List.copyOf(leftover), "count", crew.board.scaffolds().size()));
    }

    /** Names every hole of the job's walks left open, and why, for the snapshot and the host. */
    private void leaveUnrestored(long tick) {
        Map<String, String> why = new LinkedHashMap<>();
        for (Map<String, Object> d : crew.deferrals.snapshot(tick)) why.put((String) d.get("cell"), (String) d.get("reason"));
        Map<Cell, String> notHeld = crew.restores.due(crew.stock(), crew.board.template()).unrestored();
        int count = 0;
        for (Cell c : crew.restores.openHoles()) {
            count++;
            if (unrestored.size() >= LEFTOVER_SAMPLE) continue;
            String reason = notHeld.getOrDefault(c, why.getOrDefault(c.text(), "no_way_to_it"));
            unrestored.add(Map.of("cell", c.text(), "reason", reason));
        }
        ctx.hub().emit(id, "job_unrestored", Map.of("cells", List.copyOf(unrestored), "count", count));
    }

    private Set<Body> shutInBodies() {
        Set<Body> out = new HashSet<>();
        for (Worker w : workers.values()) if (w.shutIn()) out.add(w.body());
        return out;
    }

    /** Some body of the crew is shut in a pocket ({@link Worker#shutIn}). */
    private boolean anyShutIn() {
        return workers.values().stream().anyMatch(Worker::shutIn);
    }

    /** Something of the clean-up is still to do: temporary blocks to take down, holes to restore, leftovers to store. */
    private boolean cleanupLeft(long tick) {
        return !crew.board.scaffolds().isEmpty() || crew.restores.open() || pulsesLeft(tick) || crew.fallen.open(tick)
            || storeLeftovers(tick) || anyShutIn();
    }

    /** All that is left of the plan is to shut doors or gates by hand (a body that walked through opened them). */
    boolean onlyHandDoors(Plan plan) {
        if (!plan.places().isEmpty() || plan.placeList().far() > 0 || !plan.pours().isEmpty() || !plan.tends().isEmpty() || !plan.fills().isEmpty() || !plan.breaks().isEmpty()
            || plan.uses().isEmpty()) return false;
        for (UseCell u : plan.uses()) {
            int index = crew.board.index(u.cell());
            if (index < 0 || !Crew.handDoor(crew.board.target(index))) return false;
        }
        return true;
    }

    /**
     * Everything stands, and animals are still to come: a body with nothing in flight goes for the next one. False when all
     * are there or are left to the owner.
     */
    private boolean animalsLeft(long tick) {
        if (!crew.herd.open()) return false;
        for (Worker w : workers.values()) {
            if (w.busy() || w.stopReason() != null) continue;
            Task errand = crew.herd.next(w.body(), tick);
            if (errand != null) {
                w.chore(errand);
                enter(Phase.ANIMALS);
                return true;
            }
            return false;
        }
        return !workers.isEmpty();
    }

    /** The job does not end well yet: blocks are out to let a body out, or a body is still shut in. */
    private boolean holdsTheEnd() {
        return crew.breakOuts.live() || anyShutIn();
    }

    /** Before the leftovers are stored: what a pulse is given with is one of them. */
    private boolean pulsesLeft(long tick) {
        return !abandoned && crew.options.until() == null && crew.pulses.left(tick);
    }

    private boolean storeLeftovers(long tick) {
        if (!milestones.containsKey("built")) {
            milestones.put("built", tick);
            ctx.hub().emit(id, "job_milestone", Map.of("name", "built", "tick", tick));
        }
        boolean pending = false;
        for (Worker worker : workers.values()) pending |= worker.storeLeftovers(tick);
        return pending;
    }

    private void end(JobStatus to, String why) {
        if (status.terminal()) return;
        for (Worker w : workers.values()) {
            w.stop("done");
            longStops.addAll(w.longStops());
        }
        // a job that ends with its structure leaves what it loaded cooking for the details; any other end lets it go
        if ("until_structure".equals(why)) ctx.ledger().furnaces().handOver();
        else ctx.ledger().furnaces().releaseAll();
        crew.supplies.ends();
        status = to;
        stop = why;
    }

    @Override
    public Map<String, Object> snapshot() {
        return Snapshot.of(this);
    }

    // ---- read by Snapshot ----

    Crew crew() { return crew; }

    Phase phase() { return phase; }

    String stop() { return stop; }

    int total() { return total; }

    long now() { return tick; }

    long elapsed() { return elapsedBefore + (firstTick < 0 ? 0 : tick - firstTick + 1); }

    /** Nobody worked this tick and a wait on another job's cells is held: the job waits on that job, it is not stuck. */
    boolean held() { return idleTicks > 0 && crew.waits.any(); }

    /** What the cells need and nobody has, and what is missing to reach them; special items are told apart ({@link SpecialItems}). */
    Map<String, Integer> shortfall() {
        Map<String, Integer> out = ItemKey.plainOnly(crew.ledger().shortfall());
        crew.scaffolding.lacking().forEach((item, n) -> out.merge(item, n, Math::max));
        return out;
    }

    String stallReason() { return stallReason; }

    List<Map<String, Object>> workerErrors() { return workerErrors; }

    Map<String, Long> milestones() { return milestones; }

    List<Map<String, Object>> leftover() { return leftover; }
    List<Map<String, Object>> unrestored() { return unrestored; }

    Map<String, WorkerStats> stats() { return stats; }

    List<Map<String, Object>> longStops() {
        List<Map<String, Object>> out = new ArrayList<>(longStops);
        if (!status.terminal()) for (Worker w : workers.values()) out.addAll(w.longStops());
        return out;
    }
}
