package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.consume.FoodSource;
import com.vulpine.mcb.core.consume.Hunger;
import com.vulpine.mcb.core.consume.TeammateFood;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.crew.CrewStock.Container;
import com.vulpine.mcb.core.crew.Sightings;
import com.vulpine.mcb.core.gather.StepChooser.Block;
import com.vulpine.mcb.core.gather.StepChooser.Why;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.job.BodyAgenda;
import com.vulpine.mcb.core.job.HandoffSite;
import com.vulpine.mcb.core.job.Pause;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.job.Spare;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.trees.Trees;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** One body's share of the job: what it does next, until its wants are had or cannot be. Also its body's route. */
final class GatherWorker implements Route {
    private static final String EAT = "eat", EXPLORE = "explore", COLLECT = "collect", PREFETCH = "chest_trip",
        FURNACE_COOKING = "furnace_cooking", FLOATED = "collect_floated", STRAYS = "collect_strays", GRAB = "grab_ore", FOOD_TRIP = "food_trip";
    /** A drop that sank and floated up again is fetched from no further off. */
    private static final double FLOATED_WITHIN = 16;
    /** A body this far under home is down a mine (Python's CLIMB_MIN). */
    private static final int CLIMB_MIN = 4;
    /** The uses a body has in its pickaxes before it digs to an ore's height: most of a stone one's. */
    private static final int DIG_USES = 100;
    /** A batch that is done within these ticks is waited for before a body goes down. */
    private static final int SOON = 1200;
    /** This much ground over a body, and it is down a mine that it digs its way out of. */
    private static final int DEEP = 16;
    private static final String OVERWORLD = "minecraft:overworld";
    /** How many times as far as it explores a body goes to a place where a source was seen. */
    private static final int REMEMBERED = 4;
    /** The highest block there can be in the overworld. */
    private static final int SKY = 319;
    /** An ore's height is at least this far under the top of the ground (Python's SURFACE_MARGIN). */
    private static final int TOPSOIL = 4;

    final GatherOps ops;
    private final GatherJob job;
    private final Search search;
    private final Hunger hunger;
    /** Where food comes from when no animal is in view: the crew's chests, then a teammate who carries some. */
    private final List<FoodSource> foodSources;
    private final StepChooser chooser;
    final UsefulWork useful = new UsefulWork();
    private final Deliveries deliveries;
    private final OreSeen ores;
    private final Map<String, String> lost = new LinkedHashMap<>();
    /** The worn tools whose replacement search has given up on: they are worn out on the work instead. */
    private final Set<String> unreplaceable = new HashSet<>();
    private GatherPlanner.Plan plan;
    private GatherStep step;
    private Task task;
    private String taskKey;
    private boolean feeding;
    /** It had a pickaxe to dig its way with when the task began. */
    private boolean dug;
    private boolean noChest;
    private long idleUntil;
    private boolean idleDeclared;
    private String idleReason;
    /** The declared wait last told to the job's events ({@code reason@end}); null when none goes on. */
    private String declaredWait;
    private boolean settled;
    private String lastFinished = "";
    private long sequence;
    private int failedOps;
    /** The chests as they were known when the last chest trip started, and when one brought nothing. */
    private List<Container> tried, fruitless;
    /** The place its crew saw a source at that it is on the way to, null for none; and those it has been to, or could not get to. */
    private Cell recalled;
    private final Set<Cell> been = new HashSet<>();
    /** The floated drop being fetched; null when none is. */
    private String fetching;
    /** A stop has the body: nothing is driven, judged or counted until it is back. */
    private boolean away;
    private long awayFrom;
    private BodyAgenda agenda;
    private boolean agendaSought;

    GatherWorker(GatherJob job, Body body) {
        this.job = job;
        ops = new GatherOps(body, new StepBoard(job.context.hub().claims(), body.id()));
        ops.sunk = new DropWatch(job.context.drops(), List.of(), job::reach, null);
        ops.strays = job.strays;
        ops.items = job.pack.items();
        ops.keep = this::keptFromWalks;
        ops.opens = cell -> Niche.opens(job.context.world(), job.pack, cell);
        search = new Search(body, job.searched, job.home(), job.request.exploreCap(), job.request.visionRadius());
        hunger = new Hunger(body, job.pack.items());
        chooser = new StepChooser(job, ops, search, hunger);
        deliveries = new Deliveries(job, ops, chooser);
        ores = new OreSeen(job, ops);
        foodSources = List.of((b, tick) -> {
            var fetch = job.supply.fetchFood(b);
            return fetch == null ? null : fetch.withoutCrafting();
        }, new TeammateFood(job.pack.items(), job::mates,
            () -> new HandoffSite(job.context.hub().handoffs(), job.context.drops(), c -> job.reach().standable(c),
                c -> job.reach().liquid(c), TeammateFood.WALK),
            job.context.hub().agendas(), handoffSpare()));
    }

    /**
     * What a full bag may do to take the stack a teammate hands it: throw away what came in unwanted
     * ({@link Deliveries#unwanted}, the rule of its own throw-away where there is no chest to put it in), never food, a
     * tool or what the plan works with. Nothing is told of it: the drop watches follow only what the job wants, and
     * what is thrown away is none of that.
     */
    private Spare handoffSpare() {
        return new Spare(job.pack.items(), b -> plan == null ? Map.of() : deliveries.unwanted(plan.steps()), (at, thrown, now) -> { });
    }

    Body body() { return ops.body; }
    boolean settled() { return settled; }
    /** What it is doing now; null between tasks. */
    Task task() { return task; }
    Map<String, String> lost() { return lost; }

    /** What the craft it is making will add to its inventory: not yet held, but its own. */
    Map<String, Integer> making() {
        return task instanceof CraftItems craft ? craft.making().map(e -> Map.of(e.getKey(), e.getValue())).orElse(Map.of()) : Map.of();
    }

    /** All it was given to bring, delivered or not. */
    Map<String, Integer> share() { return deliveries.share(); }

    /** What of its share is not delivered, held or not. */
    Map<String, Integer> owed() { return deliveries.owed(); }

    /** It is bringing in one of these from the world. */
    boolean gathers(List<String> items) {
        return (step instanceof GatherStep.Gather || step instanceof GatherStep.Hunt || step instanceof GatherStep.Shear)
            && !Collections.disjoint(StepRules.outputs(step), items);
    }

    /**
     * The team holds the count of the want: a task bringing it in wraps up what is at hand, and a body seated on a
     * deposit it has not begun leaves it. One finishing the deposit it has begun goes on ({@link WorkPool#finishing}).
     */
    void wrapUp(String want) {
        // A body finishing a deposit for another want it gathers too (its piece is that one's) goes on as well.
        if (settled || !gathers(job.planner.members(want)) || job.pool.finishing(body().id())) return;
        job.deposits.unseatUnstarted(body().id());
        if (task instanceof WorkTask work) work.wrapUp();
    }

    /** It is finishing a deposit, so the count does not end its work. */
    boolean finishing() { return !settled && job.pool.finishing(body().id()); }

    /** Where it is and where it is going to work. */
    Stream<Cell> whereabouts() {
        return Stream.concat(Stream.of(body().pose().cell()), task instanceof WorkTask work ? work.aim().stream() : Stream.empty());
    }

    /**
     * Its share as divided among the same bodies again: what could not be had stays so. A task on its way goes on
     * while it is still for something the share needs (a smaller or larger share of the same work, a want added), and
     * wraps up where the walk ends; one whose share is emptied or no longer holds what it is for wraps up at once, as
     * does one past its walk.
     */
    void reassign(Map<String, Integer> share) {
        if (share.equals(deliveries.owed())) return;
        var gone = Map.copyOf(lost);
        assign(share);
        lost.putAll(gone);
        if (!(task instanceof WorkTask work)) return;
        if (work.walking() && !share.isEmpty() && serves(work, sought(share))) work.wrapUpAfterWalk();
        else work.wrapUp();
    }

    /** Whether the task's reason stands: what its step brings in or makes is sought, or else what the task itself serves. */
    private boolean serves(WorkTask work, Set<String> sought) {
        var made = step == null ? List.<String>of() : StepRules.outputs(step);
        return made.isEmpty() ? work.serves(sought) : !Collections.disjoint(made, sought);
    }

    /** Every item the share needs, held or not: what its wants stand for and what the plan for them brings in or makes. */
    private Set<String> sought(Map<String, Integer> share) {
        var held = projected(job.furnaces.keptBy(body().id()));
        var wants = new LinkedHashMap<>(deliveries.remaining());
        wants.putAll(share);
        var sought = new HashSet<>(StepRules.outputs(planFor(job.wants.planned(wants, held.counts()), held).steps()));
        wants.keySet().forEach(want -> sought.addAll(job.planner.members(want)));
        return sought;
    }

    void assign(Map<String, Integer> share) {
        deliveries.assign(share);
        lost.clear();
        unreplaceable.clear();
        chooser.reset();
        noChest = false;
        fruitless = null;
        idleUntil = 0;
        if (settled) job.pool.working(body().id());
        settled = false;
    }

    /** Done with its own, it was given help to bring for another: it is at work again, its share as it was. */
    void helpOut() {
        chooser.reset();
        idleUntil = 0;
        job.pool.working(body().id());
        settled = false;
    }

    /** The plan for these wants, from what the body holds and what the crew's chests can spare it. */
    GatherPlanner.Plan planFor(Map<String, Integer> wants, Inventory held) {
        return job.planner.plan(wants, held, new GatherPlanner.Options(job.stations(body()), Set.of(), null, 0,
            job.request.starter(), job.request.kit(), unreplaceable, spare(sources(), job.now())));
    }

    // ---- the body's agenda: a stop takes the body at the worker's break points ----------------------------------------

    @Override public boolean declaresBreaks() { return true; }

    /**
     * Where it stands for a stop that wants the body: a walk is a break (A1), so is the moment between two units and
     * any wait with nothing in flight; a unit that works (breaks, places, crafts) is not.
     */
    @Override public Pause pause() {
        if (away) return Pause.BUSY;
        if (settled || task == null) return Pause.IDLE;
        return task instanceof WorkTask work && work.walking() ? Pause.BREAK : Pause.BUSY;
    }

    /**
     * A stop has the body: the unit it was on is dropped, not judged (no failure, no deferral, no miss, no hunger give-up);
     * its claims stay until {@link #letGo}. The agenda cancels the body's own action.
     */
    @Override public void yieldBody(StopTicket stop) {
        away = true;
        awayFrom = stop.startedAt();
        declaredWait = null;
        if (task != null) {
            // What the unit holds apart from the body (a hand-off in progress) learns why it ended.
            task.cancel("preempted:" + stop.request().kind());
            task = null;
            step = null;
            taskKey = null;
            fetching = null;
            feeding = false;
        }
        ops.cancel();
    }

    /** The stop is long: what only this body held goes back to the job, as when a worker stalls. */
    @Override public void letGo(String reason) {
        ops.sunk.leaveAll(job.strays);
        ops.board.releaseAll();
        job.pool.release(body().id());
        job.deposits.unseat(body().id());
    }

    /** The body is back: its time away is nobody's stall, and it decides afresh from where it stands. */
    @Override public void rejoin(StopTicket last) {
        long back = last.endedAt() >= 0 ? last.endedAt() : awayFrom;
        away = false;
        useful.excuse(back - awayFrom);
        ops.watch.reset(back);
        ops.board.renew(back);
        idleUntil = 0;
    }

    @Override public void end(String reason) {
        if (ops.stalled == null) ops.stalled = reason;
    }

    /** Whether a stop took the body at this break; the worker then does nothing more this tick. */
    private boolean breakAt(Pause pause, long tick) {
        var agenda = agenda();
        return agenda != null && agenda.atBreak(pause, tick);
    }

    /** The agenda of the body this job runs; none for a body a build lends to its restock errand (the build's route has it). */
    private BodyAgenda agenda() {
        if (!agendaSought) {
            agendaSought = true;
            var hub = job.context.hub();
            agenda = hub.runs(job) ? hub.agendas().of(body().id()).orElse(null) : null;
        }
        return agenda;
    }

    void tick(long tick) {
        if (away) {
            // A short stop keeps the claims, which lapse unless renewed (what a letGo released is not held to renew).
            ops.board.renew(tick);
            return;
        }
        if (ops.stalled != null) return;
        if (settled) {
            breakAt(Pause.IDLE, tick);
            return;
        }
        // Followed every tick: one that floats up is found where it got to.
        ops.sunk.look(tick, body().pose());
        useful.tick(tick, body().pose().cell(), ops.declaredTicks);
        if (job.request.grabOres()) ores.look();
        // A plain walk is a break: a stop that is waiting does not wait for the walk's end.
        if (task instanceof WorkTask work && work.walking() && breakAt(Pause.BREAK, tick)) return;
        // The last pickaxe broke on a long way through rock: the walk stops, and another is made before it goes on.
        if (dug && task instanceof WorkTask work && work.walking() && digUses(ops.kept) == 0 && wantsPickaxe()) {
            dug = false;
            // The place is still to be looked from: a look wrapped up would count as given up.
            if (work instanceof Explore explore) explore.pickaxeGone();
            else work.wrapUp();
        }
        if (task != null) {
            Task.Status status = task.tick(tick);
            if (status != Task.Status.RUNNING) finish(tick, status);
            else if (ops.failedOps != failedOps) judge(tick, "operations_fail");
        }
        if (ops.stalled != null || task != null) return;
        // Between two units, or with nothing in flight while it waits: a stop takes the body here.
        if (breakAt(tick >= idleUntil ? Pause.BREAK : Pause.IDLE, tick)) return;
        if (tick >= idleUntil) decide(tick);
        else if (idleDeclared) ops.waiting(tick, idleReason);
        else ops.rest(idleReason);
    }

    private void decide(long tick) {
        while (true) {
            var all = deliveries.remaining();
            // A raw want is the team's: this body is after its piece of it, and what it holds is all once the team has it.
            var open = sized(all, body().inventory().counts());
            open.keySet().removeAll(lost.keySet());
            var blocks = new ArrayList<Block>();
            var share = job.wants.share(all, body().inventory().counts());
            boolean owes = deliveries.required() && !noChest && !share.items().isEmpty();
            boolean satisfied = open.entrySet().stream().allMatch(e -> share.filled().getOrDefault(e.getKey(), 0) >= e.getValue());
            var kept = job.furnaces.keptBy(body().id());
            if (open.isEmpty() && kept.isEmpty() && !owes) {
                // What it delivers is in the chest by now: ore taken along after that would stay behind in its pack.
                if (!deliveries.required() && grab(tick)) return;
                settle();
                return;
            }
            String food = hunger.due(tick);
            if (food != null) {
                begin(tick, EAT, new Eat(ops, hunger, food, tick), null);
                return;
            }
            if (digUses(ops.needed()) == 0 && wantsPickaxe() && makePickaxe(new ArrayList<>(), tick, false)) return;
            if (collect(kept, blocks, tick)) return;
            if (grab(tick)) return;
            boolean chestWanted = false;
            if (owes && (satisfied || body().inventory().freeSlots() == 0)) {
                if (begin(tick, deliveries.deliver(share.items(), tick), blocks)) return;
                // None is made before the ones at the base are seen, unless there is no way there.
                chestWanted = job.chest.chosen() == null;
            }
            if (work(open, chestWanted, kept, blocks, tick)) return;
            if (pause(kept, blocks, tick)) return;
            if (chestWanted && satisfied) {
                noChest = true;
                all.keySet().forEach(want -> lost.putIfAbsent(want, "no_delivery_chest"));
            } else if (giveUp(open, tick)) {
                return;
            }
        }
    }

    /**
     * A raw want of the request is planned to the piece of it that this body works: what it holds of it and what the
     * piece yields. What the body was given to bring for another (help) is its own to bring whole.
     */
    private LinkedHashMap<String, Integer> sized(Map<String, Integer> open, Map<String, Integer> counts) {
        var sized = new LinkedHashMap<>(open);
        open.forEach((want, n) -> {
            if (!job.raw(want) || !job.request.wants().containsKey(want)) return;
            int have = job.planner.members(want).stream().mapToInt(m -> counts.getOrDefault(m, 0)).sum();
            sized.put(want, Math.min(n, have + job.pool.size(body().id(), want, job.shortage(want))));
        });
        return sized;
    }

    /** Starts the next useful thing for these wants, if there is one. */
    private boolean work(Map<String, Integer> open, boolean chestWanted, List<Batch> kept, List<Block> blocks, long tick) {
        var held = projected(kept);
        var targets = job.wants.planned(open, held.counts());
        if (chestWanted) targets.merge(Deliveries.CHEST, 1, Integer::sum);
        plan = planFor(targets, held);
        // Work off the plan's steps, a station's niche or a table taken up, spares what the steps do.
        ops.spared = barred(plan);
        ops.replaced = replaced(plan);
        if (floated(open, tick) || strayed(open, tick) || feed(held, blocks, tick) || begin(tick, deliveries.fetchHelp(plan.steps(), tick), blocks)) return true;
        if (prefetch(targets, held, tick)) return true;
        if (begin(tick, chooser.choose(plan.steps(), open, tick), blocks)) return true;
        boolean full = blocks.stream().anyMatch(b -> b.why() == Why.FULL);
        return full && begin(tick, deliveries.makeRoom(open, plan.steps(), tick), blocks) || explore(blocks, tick);
    }

    private boolean grab(long tick) {
        WorkTask next = oreAside(tick);
        if (next == null) return false;
        begin(tick, next instanceof ThrowAway ? Deliveries.THROW : GRAB, next, null);
        return true;
    }

    /**
     * What there is to do about ore the body came by, at a point where it has nothing in hand: the nearest vein mined
     * out, or room made for it first by throwing away what was dug through. Null when no vein is to be had: none was
     * seen, no tool it can spare gets it, its pack is full of what is kept, or others wait for what it is after. Nothing is looked at before the body
     * has a plan, which says what it is after itself and what its tools are needed for.
     */
    WorkTask oreAside(long tick) {
        if (!job.request.grabOres() || plan == null || hunger.needsFood() || job.waitedFor(body().id())) return null;
        var vein = ores.nearest(StepRules.outputs(plan.steps())).orElse(null);
        if (vein == null || !spareToolFor(vein)) {
            ores.turnsBack();
            return null;
        }
        if (!StepRules.room(List.of(vein.item()), body().inventory(), job.pack.items())) {
            return (WorkTask) deliveries.roomForOre(plan.steps(), tick).task();
        }
        ores.leaves();
        return new GrabOre(ops, new MineBlocks(ops, job, OreSeen.step(vein, ops.needed()), job.rules(), vein), vein.item(), got -> grabbed(vein, got));
    }

    /** What {@link #oreAside} gave ended amid other work: a throw that did not work out is not tried again at once. */
    void asideEnded(Task aside, long tick) {
        if (aside instanceof ThrowAway && !aside.reason().isEmpty()) chooser.failed(Deliveries.THROW, aside.reason(), tick);
    }

    /**
     * Whether the lowest tool that gets the vein has the uses for all of it beside those the plan wears: nobody spends
     * on coal the pickaxe his diamonds need.
     */
    private boolean spareToolFor(Deposit vein) {
        var tools = new ToolPolicy(job.pack);
        var held = body().inventory();
        String tool = null;
        for (String block : vein.blocks()) {
            var choice = tools.breaking(block, "hand", held);
            if (!choice.able()) return false;
            tool = choice.tool();
        }
        if (tool == null || ops.needed().contains(tool)) return false;
        int planned = 0;
        for (GatherStep next : plan.steps()) {
            if (next instanceof GatherStep.Gather mine && tool.equals(tools.breaking(mine.block(), mine.minTier(), held, mine.hold().barred()).tool())) {
                planned += mine.count();
            }
        }
        return ToolPolicy.heldUses(held, tools.tool(tool)) >= planned + vein.workable().size();
    }

    private void grabbed(Deposit vein, int count) {
        // Out of room is no fault of the vein: what is left of it is taken once there is some.
        if (StepRules.room(List.of(vein.item()), body().inventory(), job.pack.items())) ores.doneWith(vein);
        vein.unseat(body().id());
        if (count == 0) return;
        deliveries.grabbed(vein.item(), count);
        useful.gained(job.now(), body().inventory().counts());
        job.context.hub().emit(job.id(), "job_ore_grabbed", Map.of("body", body().id(), "deposit", vein.id(), "item", vein.item(), "count", count));
    }

    private static Set<String> barred(GatherPlanner.Plan plan) {
        var barred = new HashSet<String>();
        plan.steps().forEach(step -> barred.addAll(step.hold().barred()));
        return barred;
    }

    /**
     * Takes from the crew's chests what the plan lacks, in one trip (see {@link PlanStock#load}): the wants that
     * chests in the job's scope hold, and what makes the part of them that no chest holds, tier by tier, so a
     * chest is visited once for every tier it can serve. What would have made an item taken is not taken too.
     * A trip that brought nothing is not tried again until the crew learns something new of those chests.
     */
    private boolean prefetch(Map<String, Integer> targets, Inventory held, long tick) {
        var sources = sources();
        if (sources.equals(fruitless)) return false;
        var load = PlanStock.load(targets, plan.steps(), held.counts(), spare(sources, tick));
        if (load.isEmpty()) return false;
        tried = sources;
        var hold = new LinkedHashMap<String, Integer>();
        load.forEach((item, n) -> hold.put(item, body().inventory().count(item) + n));
        var fetch = job.supply.fetch(body(), hold).avoid(deliveryChests()).first(load.keySet())
            .keep(PlanStock.items(targets, plan.steps()));
        begin(tick, PREFETCH, new ChestTrip(ops, fetch), null);
        return true;
    }

    /** The crew's chests the body takes from: those it knows the contents of, and none the job delivers into. */
    private List<Container> sources() {
        var avoid = deliveryChests();
        return job.supply.containers().stream().filter(c -> c.known() && !avoid.contains(c.cell())).toList();
    }

    /**
     * What {@code sources} can spare the body (item -> count): less what the request reserves, which a build still has
     * to place and which is neither fuel nor material for anything the job makes.
     */
    private Map<String, Integer> spare(List<Container> sources, long tick) {
        var spare = new LinkedHashMap<String, Integer>();
        for (var source : sources) {
            boolean base = job.request.deliver() && job.chest.inBase(source.cell());
            for (String item : source.contents().keySet()) {
                // What is to be brought to the base is not carried there from another of its chests.
                if (base && job.request.wants().keySet().stream().anyMatch(want -> job.wants.fills(want, item))) continue;
                // What helpers brought is fetched as help (and written off the desk), not taken as stock.
                int n = job.supply.available(source.cell(), item, body().id(), tick) - helped(source.cell(), item);
                if (n > 0) spare.merge(item, n, Integer::sum);
            }
        }
        job.request.reserve().forEach((item, held) -> spare.computeIfPresent(item, (k, n) -> n > held ? n - held : null));
        return spare;
    }

    /**
     * The chest a job that delivers puts things into (the one it was told of, or the one it chose near home): never a
     * source, or a body would take back what was delivered; nor is one it filled before. A job that delivers nothing takes from the crew's chest
     * by home like any other (the one it chose for helpers and room is the crew's too).
     */
    private Set<Cell> deliveryChests() {
        var out = new HashSet<Cell>();
        if (!job.request.deliver()) return out;
        if (job.chest.chosen() != null) out.add(job.supply.stock().key(job.chest.chosen()));
        job.chest.filled().forEach(cell -> out.add(job.supply.stock().key(cell)));
        if (job.request.container() != null) out.add(job.supply.stock().key(job.request.container()));
        return out;
    }

    /** What helpers brought into {@code chest} of {@code item} and the job has not fetched yet. */
    private int helped(Cell chest, String item) {
        return job.help.credit(cell -> job.supply.stock().key(cell).equals(chest), item);
    }

    /**
     * Fetches a drop that sank and has come up again, if it lies near and its item is still short: wanted, or on the
     * way to what is (the plan has no step for it once none is in view).
     */
    private boolean floated(Map<String, Integer> open, long tick) {
        var from = body().pose();
        var wanted = stillShort(open);
        var drop = ops.sunk.lying().stream()
            .filter(d -> wanted.contains(d.item()) && ops.sunk.settled(d, tick) && from.distanceTo(d.cell()) <= FLOATED_WITHIN)
            .min(Comparator.comparingDouble((Drop d) -> from.distanceTo(d.cell())).thenComparing(Drop::uuid)).orElse(null);
        if (drop == null) return false;
        fetching = drop.uuid();
        begin(tick, FLOATED, new CollectDrops(ops, ops.sunk, List.of(drop.item()), job.rules(), tick,
            d -> d.uuid().equals(drop.uuid())).spare(), null);
        return true;
    }

    /**
     * Picks up what the job's work left lying near the body, of what is still short, once the body has room for it:
     * a drop that fell while the body was full is fetched after room is made, as a player would.
     */
    private boolean strayed(Map<String, Integer> open, long tick) {
        if (job.strays.isEmpty()) return false;
        var collect = CollectDrops.strays(ops, job.context.drops(), job::reach, stillShort(open), job.rules(), tick);
        if (collect == null) return false;
        begin(tick, STRAYS, collect, null);
        return true;
    }

    /** What is still short: wanted, or on the way to what is. */
    private Set<String> stillShort(Map<String, Integer> open) {
        var wanted = StepRules.outputs(plan.steps());
        job.wants.shortage(open, body().inventory().counts()).keySet().forEach(want -> wanted.addAll(job.planner.members(want)));
        return wanted;
    }

    private boolean feed(Inventory held, List<Block> blocks, long tick) {
        if (!hunger.needsFood()) return false;
        var inView = foodInView(tick);
        // No animal and no ripe crop in view: a chest or a teammate has food, else it goes looking, as a player does.
        if (inView.isEmpty()) return fetchFood(tick) || seekGame(tick);
        var found = new ArrayList<Block>();
        var options = new GatherPlanner.Options(job.stations(body()), inView, null, 0, false, null);
        // The cheapest first; one it is too hurt to hunt for leaves it the crops.
        for (String food : job.planner.foods(held, options)) {
            int enough = held.count(food) + Math.ceilDiv(Hunger.FOOD_POINTS, job.pack.items().nutrition(food));
            var way = job.planner.plan(Map.of(food, enough), held, options);
            if (!way.missing().isEmpty() || !way.steps().stream().allMatch(s -> atHand(s, inView))) continue;
            if (begin(tick, chooser.choose(way.steps(), Map.of(), tick), found)) {
                feeding = true;
                return true;
            }
        }
        var passing = found.stream().filter(b -> b.why() == Why.WAIT || b.why() == Why.FAILED).toList();
        blocks.addAll(passing);
        if (passing.isEmpty()) hunger.giveUp();
        return false;
    }

    private boolean fetchFood(long tick) {
        for (FoodSource source : foodSources) {
            Task trip = source.bring(body(), tick);
            if (trip == null) continue;
            begin(tick, FOOD_TRIP, new FoodTrip(ops, trip), null);
            return true;
        }
        return false;
    }

    /**
     * Nothing to eat is in view and nobody has food to give: the body goes where game may be found, ring by ring round
     * home like the search for any other missing source, and hunts or harvests once it sees something. When every place is looked at
     * and there was none the hunger is given up on and the work goes on (a loud end, not a wait).
     */
    private boolean seekGame(long tick) {
        var game = job.planner.game();
        var keys = game.stream().map(type -> "food:" + type).toList();
        keys.forEach(key -> search.missed(key, "no_animals_in_view"));
        Cell point = search.next(keys).orElse(null);
        if (point == null) {
            hunger.giveUp();
            return false;
        }
        begin(tick, EXPLORE, new Explore(ops, point, job.reach().surfaceNear(point), job.rules()), null);
        return true;
    }

    /** The animals the body sees that give food, and the crops of which it sees a ripe one. */
    private Set<String> foodInView(long tick) {
        var inView = new HashSet<String>();
        var near = HuntAnimals.visible(body(), job.context, job.request.visionRadius());
        for (String type : job.planner.game()) if (near.stream().anyMatch(e -> HuntAnimals.game(e, type))) inView.add(type);
        for (String crop : job.planner.fields()) if (new MineTargets(ops, job, Set.of(crop), null).inView(tick)) inView.add(crop);
        return inView;
    }

    /** Whether what the step hunts or harvests is in view; any other step takes nothing that has to be found first. */
    private boolean atHand(GatherStep step, Set<String> inView) {
        return switch (step) {
            case GatherStep.Hunt hunt -> inView.contains(hunt.entityType());
            case GatherStep.Gather mine -> !job.planner.fields().contains(mine.block()) || inView.contains(mine.block());
            default -> true;
        };
    }

    private boolean collect(List<Batch> kept, List<Block> blocks, long tick) {
        var ready = job.furnaces.ready(body().id(), tick).orElse(null);
        if (ready == null) return false;
        if (StepRules.room(List.of(ready.result), body().inventory(), job.pack.items())) {
            begin(tick, COLLECT, chooser.collect(ready), job.furnaces.step(ready));
            return true;
        }
        blocks.add(new Block(null, COLLECT, Why.FULL, "inventory_full", tick));
        return false;
    }

    /**
     * Looks where what is missing is found, as a player would. What lies underground is looked for at the depth the
     * body is at: a body down a mine looks on along the mine, not from the surface round home. Trees, animals and
     * surface blocks are looked for on the surface round home, a body down a mine climbing out to it (Python's
     * explore walked surface rings and climbed out of a pit first). A body down a mine looks for what is down there
     * before it climbs out for the rest, as a player finishes the mine before going up for wood. An ore of which there
     * is much more at another height is looked for at that height ({@link #oreHeight}).
     */
    private boolean explore(List<Block> blocks, long tick) {
        var missing = new ArrayList<Block>();
        for (Block block : blocks) if (block.why() == Why.MISSING) missing.add(block);
        if (body().pose().cell().y() < job.home().y() - CLIMB_MIN) {
            missing.sort(Comparator.comparing((Block b) -> !underground(b.step())));
        }
        for (Block block : missing) {
            Cell known = remembered(block.step());
            boolean below = known != null && underground(block.step()) && known.y() < body().pose().cell().y() - CLIMB_MIN;
            Way way = below || known == null && search.nextAtHeight(block.key()) ? wayDown(block, blocks, tick) : Way.OPEN;
            if (way == Way.BEGUN) return true;
            if (way == Way.WAIT) return false;
            if (known != null && way != Way.NONE) {
                search.toldOf(known);
                recalled = known;
                // Beside it: the top of a trunk is no place to look from.
                Cell to = underground(block.step()) ? known : job.reach().surfaceNear(known.offset(1, 0, 0));
                begin(tick, EXPLORE, new Explore(ops, known, to, below ? digging(block) : job.rules()), null);
                return true;
            }
            if (way == Way.NONE) search.staysUp(block.key());
            Cell point = search.next(List.of(block.key())).orElse(null);
            if (point == null) continue;
            Cell to = point;
            if (!search.atHeight(point)) {
                boolean here = underground(block.step()) && !search.hadHeight(block.key());
                to = job.reach().surfaceNear(here ? new Cell(point.x(), body().pose().cell().y(), point.z()) : point);
            }
            begin(tick, EXPLORE, new Explore(ops, point, to, search.atHeight(point) ? digging(block) : job.rules()), null);
            return true;
        }
        return false;
    }

    /**
     * The nearest place where the crew has seen what the step mines, which nobody of the job is on the way to and this
     * body has not been to for it; null for none. It lies no further from home than {@link #REMEMBERED} times as far as
     * the job explores: a player who knows of a wood goes there before he looks behind every hill.
     */
    private Cell remembered(GatherStep step) {
        if (!(step instanceof GatherStep.Gather mine) || mine.sources().isEmpty()) return null;
        long far = (long) REMEMBERED * job.request.exploreCap();
        Cell home = job.home();
        return job.supply.stock().sightings().nearest(Set.copyOf(mine.sources()), body().pose().cell(), c -> !been.contains(c)
            && !search.another(c) && !job.kept(c) && Math.hypot((double) c.x() - home.x(), (double) c.z() - home.z()) <= far)
            .map(Sightings.Sighting::cell).orElse(null);
    }

    /** What a body does about a way that is dug: it is ready for it, works on a pickaxe, waits, or has nothing to dig with. */
    private enum Way { OPEN, BEGUN, WAIT, NONE }

    private Way wayDown(Block block, List<Block> blocks, long tick) {
        // What cooks for a minute is taken along: nobody comes back up a hundred blocks for three ingots.
        if (job.furnaces.keptBy(body().id()).stream().anyMatch(b -> b.readyTick - tick <= SOON)) return Way.WAIT;
        if (digUses(kept(block.step())) >= DIG_USES) return Way.OPEN;
        var needs = new ArrayList<Block>();
        if (makePickaxe(needs, tick, true)) return Way.BEGUN;
        blocks.addAll(needs);
        if (needs.stream().anyMatch(b -> b.why() == Why.WAIT || b.why() == Why.FAILED)) return Way.WAIT;
        // No other to be had: it digs with what it has, or not at all.
        return digUses(Set.of()) == 0 ? Way.NONE : Way.OPEN;
    }

    /** The rules of a way that is dug for this step: the pickaxes for the ore itself are spared, unless there is no other. */
    private WalkRules digging(Block block) {
        var spared = kept(block.step());
        return job.rules().withReserved(GatherOps.all(digUses(spared) == 0 ? Set.of() : spared));
    }

    /** The worn tools the plan makes a new one of before their work goes on: what they have left is for that. */
    private static Set<String> replaced(GatherPlanner.Plan plan) {
        var tools = new HashSet<String>();
        plan.steps().stream().map(step -> step.hold().awaits()).filter(Objects::nonNull).forEach(tools::add);
        return tools;
    }

    /**
     * Pickaxes that dig no way: those the plan bars or makes anew, and the ones that this ore takes and a stone one is no
     * match for.
     */
    private Set<String> kept(GatherStep step) {
        var tools = new ToolPolicy(job.pack);
        int stone = ToolPolicy.rank("stone");
        var kept = ops.needed();
        if (step instanceof GatherStep.Gather mine && ToolPolicy.rank(mine.minTier()) > stone) {
            body().inventory().counts().keySet().stream().filter(i -> pickaxe(tools, i) && tools.tool(i).rank() > stone).forEach(kept::add);
        }
        return kept;
    }

    private static boolean pickaxe(ToolPolicy tools, String item) {
        var tool = tools.tool(item);
        return tool != null && tool.kind().equals("pickaxe");
    }

    /** The uses left in the pickaxes the body carries but for the spared ones. */
    private int digUses(Set<String> spared) {
        var tools = new ToolPolicy(job.pack);
        var held = body().inventory();
        return held.counts().keySet().stream().filter(i -> !spared.contains(i) && pickaxe(tools, i))
            .mapToInt(i -> ToolPolicy.heldUses(held, tools.tool(i))).sum();
    }

    /** The pickaxes no way is dug with: those the plan bars or makes anew, and down a mine those better than stone, as long as there is another. */
    private Set<String> keptFromWalks() {
        var tools = new ToolPolicy(job.pack);
        var needed = ops.needed();
        var kept = new TreeSet<String>();
        for (String item : body().inventory().counts().keySet()) {
            if (pickaxe(tools, item) && (needed.contains(item) || tools.tool(item).rank() > ToolPolicy.rank("stone") && deep())) kept.add(item);
        }
        return kept.isEmpty() || digUses(kept) > 0 ? kept : digUses(needed) > 0 ? needed : digUses(ops.spared) > 0 ? ops.spared : Set.of();
    }

    /**
     * Nobody goes deep into the rock without a good pickaxe: works on one, or looks for what it takes. False when there
     * is nothing to do for it now, with why in {@code needs}; without {@code search} only what is at hand is used.
     */
    private boolean makePickaxe(List<Block> needs, long tick, boolean search) {
        String item = new ToolPolicy(job.pack).pickaxeFor(ToolPolicy.rank("stone"));
        var want = Map.of(item, body().inventory().count(item) + 1);
        // Its stone is not dug with the uses that are to be saved: with nothing else a wooden one comes first.
        var steps = planFor(want, without(body().inventory(), ops.needed()));
        return steps.missing().isEmpty() && (begin(tick, chooser.choose(steps.steps(), want, tick), needs) || search && explore(needs, tick));
    }

    private static Inventory without(Inventory held, Set<String> items) {
        if (items.isEmpty()) return held;
        var counts = new LinkedHashMap<>(held.counts());
        var uses = new LinkedHashMap<>(held.uses());
        counts.keySet().removeAll(items);
        uses.keySet().removeAll(items);
        return new Inventory(counts, held.freeSlots(), uses);
    }

    /**
     * Whether a way from here is no way without a pickaxe for it: down a mine, and under any ground while the only
     * pickaxe left is one the plan has other work for.
     */
    private boolean wantsPickaxe() {
        Cell here = body().pose().cell();
        int over = groundOver(here) - here.y();
        return over > DEEP || over > 0 && digUses(ops.needed()) < digUses(Set.of());
    }

    /** Whether there is so much rock over the body that its way out is dug. */
    private boolean deep() {
        Cell here = body().pose().cell();
        return groundOver(here) - here.y() > DEEP;
    }

    /**
     * The height to dig to for what the step mines; empty when it is as well looked for where the body is, or is no
     * ore. The heights are those of the overworld.
     */
    private OptionalInt oreHeight(GatherStep step) {
        if (!(step instanceof GatherStep.Gather mine) || !underground(step) || !OVERWORLD.equals(job.context.dimension())) return OptionalInt.empty();
        int here = body().pose().cell().y();
        var best = job.pack.ores().best(mine.sources(), here, groundOver(job.home()) - TOPSOIL);
        return best.isPresent() && best.getAsInt() == here ? OptionalInt.empty() : best;
    }

    /** The top of the highest block over this cell that is no tree, so of the ground when the cell is in a mine; the cell itself under open sky. */
    private int groundOver(Cell cell) {
        for (int y = SKY; y > cell.y(); y--) {
            String state = job.context.world().state(new Cell(cell.x(), y, cell.z()));
            if (state != null && !BlockState.isAir(state) && !state.contains("_leaves") && !Trees.isLog(state)) return y;
        }
        return cell.y();
    }

    /** Every block the step mines comes from underground. */
    private boolean underground(GatherStep step) {
        return step instanceof GatherStep.Gather mine && !mine.sources().isEmpty() && mine.sources().stream()
            .allMatch(b -> job.pack.sources().get(b) != null && "underground".equals(job.pack.sources().get(b).where()));
    }

    /** Waits for whatever will pass by itself; false when nothing will. */
    private boolean pause(List<Batch> kept, List<Block> blocks, long tick) {
        var waits = new ArrayList<>(blocks.stream().filter(b -> b.why() == Why.WAIT || b.why() == Why.FAILED).toList());
        var furnaceOf = new IdentityHashMap<Block, Cell>();
        for (var batch : kept) {
            Block wait = null;
            if (batch.busy) wait = new Block(job.furnaces.step(batch), COLLECT, Why.WAIT, "furnace_collecting", tick + StepChooser.RETRY_TICKS);
            // Cooking is a wait with an end; a furnace that could not be emptied is a failure to try again.
            else if (batch.readyTick > tick) wait = new Block(job.furnaces.step(batch), COLLECT, Why.WAIT, "furnace_cooking", batch.due());
            else if (batch.retryTick > tick) wait = new Block(job.furnaces.step(batch), COLLECT, Why.FAILED, "furnace_not_emptied", batch.retryTick);
            if (wait != null) {
                waits.add(wait);
                furnaceOf.put(wait, batch.cell);
            }
        }
        if (waits.isEmpty()) return false;
        Block shown = waits.stream().filter(b -> b.reason().equals(FURNACE_COOKING)).findFirst()
            .or(() -> waits.stream().filter(b -> b.why() == Why.WAIT).findFirst()).orElse(waits.getFirst());
        idleUntil = waits.stream().mapToLong(Block::until).min().orElseThrow();
        idleReason = shown.reason();
        idleDeclared = shown.why() == Why.WAIT;
        if (idleDeclared && idleReason.equals(GatherJob.SHARE_DONE)) {
            // Done with its share while others work: said once for the stretch, with no end, as the pool says it.
            declaredWait = null;
            job.pool.idle(body().id());
            ops.waiting(tick, idleReason);
        } else if (idleDeclared) {
            // A cooking wait ends when the furnace is done, though the body looks again sooner.
            var cooking = FurnaceBook.cooking(job.furnaces.batches(), tick);
            boolean cooks = idleReason.equals(FURNACE_COOKING);
            if (furnaceOf.containsKey(shown)) declare(furnaceOf.get(shown), cooks ? shown.until() : idleUntil);
            else declare(cooking.map(b -> b.cell).orElse(null), cooks ? cooking.map(b -> b.readyTick).orElse(idleUntil) : idleUntil);
            ops.waiting(tick, idleReason);
        } else {
            declaredWait = null;
            ops.rest(idleReason);
            judge(tick, idleReason);
        }
        return true;
    }

    /**
     * Tells the job's event log of a declared wait once, when it starts or its reason or end changes: the log's
     * standstill check excuses a wait only on this word. {@code furnace} is the cooking furnace's cell, {@code end}
     * the tick the wait passes.
     */
    private void declare(Cell furnace, long end) {
        String wait = idleReason + "@" + end;
        if (wait.equals(declaredWait)) return;
        declaredWait = wait;
        var data = new LinkedHashMap<String, Object>();
        data.put("body", body().id());
        data.put("reason", idleReason);
        data.put("end", end);
        if (idleReason.equals(FURNACE_COOKING) && furnace != null) data.put("cell", furnace.text());
        job.context.hub().emit(job.id(), "job_wait", data);
    }

    /**
     * Nothing of the plan can be done. Each want still short is tried on its own plan; one with no way left
     * is lost with the reason, unless only a replacement that cannot be had stands in its way. True when there is
     * something to do or wait for, or nothing more to decide.
     */
    private boolean giveUp(Map<String, Integer> open, long tick) {
        var held = projected(job.furnaces.keptBy(body().id()));
        var reasons = new LinkedHashMap<String, String>();
        for (String want : job.wants.shortage(open, body().inventory().counts()).keySet()) {
            var only = Map.of(want, open.get(want));
            var alone = planFor(job.wants.planned(only, held.counts()), held);
            var own = new ArrayList<Block>();
            if (begin(tick, chooser.choose(alone.steps(), open, tick), own)) return true;
            if (explore(own, tick) || pause(List.of(), own, tick)) return true;
            // Planned anew without that replacement, the work may start after all.
            if (giveUpReplacements(alone, own, held)) return false;
            reasons.put(want, reason(want, alone, own));
        }
        if (reasons.isEmpty()) settle();
        lost.putAll(reasons);
        return reasons.isEmpty();
    }

    /**
     * Gives up on each worn tool this plan holds work for whose replacement cannot be had: something it takes is
     * missing from the plan, or search has found it nowhere, as it would have to for a want to be lost. The tool is
     * then worn out on the work, and the job reports what was not to be had. True when any was given up on; each is
     * only once, until the body looks from elsewhere or its share changes.
     */
    private boolean giveUpReplacements(GatherPlanner.Plan alone, List<Block> blocks, Inventory held) {
        // With no room, nothing is known about what could be had.
        if (blocks.stream().anyMatch(b -> b.why() == Why.FULL)) return false;
        var gone = new LinkedHashMap<String, String>();
        alone.missing().forEach(m -> gone.putIfAbsent(m.item(), m.reason()));
        blocks.stream().filter(b -> b.why() == Why.NONE && Search.MISSING.contains(b.reason()))
            .forEach(b -> StepRules.outputs(b.step()).forEach(item -> gone.putIfAbsent(item, b.reason())));
        if (gone.isEmpty()) return false;
        boolean any = false;
        for (String tool : heldFor(alone)) {
            var replacement = planFor(Map.of(tool, body().inventory().count(tool) + 1), held);
            var takes = new HashSet<>(StepRules.outputs(replacement.steps()));
            replacement.missing().forEach(m -> takes.add(m.item()));
            var lacking = new LinkedHashMap<>(gone);
            lacking.keySet().retainAll(takes);
            if (lacking.isEmpty()) continue;
            unreplaceable.add(tool);
            job.replacementMissing(body().id(), tool, lacking);
            any = true;
        }
        return any;
    }

    /** The tools some step of the plan waits for the replacement of, or may not wear until it is made. */
    private static Set<String> heldFor(GatherPlanner.Plan plan) {
        var tools = new TreeSet<>(barred(plan));
        tools.addAll(replaced(plan));
        return tools;
    }

    private static String reason(String want, GatherPlanner.Plan alone, List<Block> blocks) {
        if (!alone.missing().isEmpty()) {
            var missing = alone.missing().getFirst();
            return missing.item().equals(want) ? missing.reason() : missing.reason() + " (" + missing.item() + ")";
        }
        var block = blocks.stream().filter(b -> b.why() != Why.NEEDS_EARLIER).findFirst()
            .or(() -> blocks.stream().findFirst()).orElse(null);
        if (block == null) return "inventory_full";
        var outputs = StepRules.outputs(block.step());
        return outputs.isEmpty() || outputs.contains(want) || want.startsWith("#") ? block.reason()
            : block.reason() + " (" + outputs.getFirst() + ")";
    }

    /** What the body will hold once its batches are collected. */
    private Inventory projected(List<Batch> kept) {
        var inventory = body().inventory();
        if (kept.isEmpty()) return inventory;
        var counts = new LinkedHashMap<>(inventory.counts());
        kept.forEach(batch -> counts.merge(batch.result, batch.output(), Integer::sum));
        return new Inventory(counts, inventory.freeSlots(), inventory.uses(), List.of(), inventory.offhand());
    }

    /** Starts what was chosen; else notes what stands in its way. */
    private boolean begin(long tick, StepChooser.Choice choice, List<Block> blocks) {
        if (choice.task() == null) {
            blocks.addAll(choice.blocks());
            return false;
        }
        begin(tick, choice.key(), choice.task(), choice.step());
        return true;
    }

    private void begin(long tick, String key, Task next, GatherStep work) {
        declaredWait = null;
        task = next;
        taskKey = key;
        step = work;
        if (work instanceof GatherStep.Gather) ores.after(StepRules.outputs(work));
        feeding = false;
        failedOps = ops.failedOps;
        dug = digUses(ops.spared) > 0;
        // A body gone to smelt, craft, deliver or search holds no side: the others split the deposit without it.
        if (!((WorkTask) next).keepsSeat()) job.deposits.unseat(body().id());
        Task.Status status = task.tick(tick);
        if (status != Task.Status.RUNNING) finish(tick, status);
    }

    private void finish(long tick, Task.Status status) {
        Task completed = task;
        var work = step;
        // A task stopped short at a clean point did no step and failed none: it is neither done nor failed.
        boolean stopped = completed instanceof WorkTask stop && stop.stoppedShort();
        boolean done = status == Task.Status.DONE && !stopped;
        task = null;
        step = null;
        job.pool.release(body().id());
        ops.board.releaseAll();
        // Fetched once: what was not brought in is left, unless it sank again.
        // A fetch stopped short leaves the drop to be fetched again.
        if (fetching != null && !stopped && !ops.sunk.sunk(fetching)) ops.sunk.leave(fetching);
        fetching = null;
        // A place searched is progress whether or not it could be stood on: the places to search are finite.
        // One given up on the way, or held up on it, looked at nothing: no place is searched and nothing is gained.
        boolean gained = completed instanceof Explore explored && !stopped && !explored.deferred();
        if (completed instanceof Explore explore) {
            if (stopped) search.gaveUp();
            else if (explore.deferred()) search.kept();
            else if (explore.onTheWay()) search.onTheWay();
            else {
                if (recalled != null) been.add(recalled);
                search.moved(explore.place(), explore.arrived());
                // What was missed may be in view from here, and so may what a replacement takes.
                unreplaceable.clear();
            }
            recalled = null;
        }
        if (completed instanceof Delivery delivery) gained = deliveries.settle(delivery, tick);
        if (completed instanceof FoodTrip && !done && !stopped) hunger.giveUp();
        if (completed instanceof ChestTrip trip) {
            gained = !trip.got().isEmpty();
            if (!stopped || gained) fruitless = gained ? null : tried;
        }
        if (completed instanceof CollectFurnace collected && done) job.collected(collected.batch(), body().id());
        if (completed instanceof GatherStation station && done) {
            noteStation(station, work);
            gained = true;
        }
        if (gained) useful.gained(tick, body().inventory().counts());
        // Stopped short is no step and no failure, but what it brought in on the way still counts (a hunt wrapped up
        // after its kill holds the meat): the stall clock is not judged, only moved by a real gain.
        if (stopped) noteGain(tick);
        if (done) {
            chooser.succeeded(taskKey);
            if (work != null) {
                lastFinished = work.getClass().getSimpleName();
                job.context.hub().emit(job.id(), "job_step_done", Map.of("step", ++sequence, "body", body().id(), "kind", lastFinished));
            }
            // A new copy made: it is a tool like any other, and nothing is missing for it any more.
            if (work instanceof GatherStep.Craft craft) {
                unreplaceable.remove(craft.result());
                // A pickaxe for the way is no output of the plan, but one worn out and one made is a stretch of rock dug.
                if (pickaxe(new ToolPolicy(job.pack), craft.result())) useful.gained(tick, body().inventory().counts());
                job.replacementMade(body().id(), craft.result());
            }
        } else if (!stopped) {
            failed((WorkTask) completed, work, tick);
        }
        // A wait another owner ends is not judged; a walk held up is: asking again and again gets nowhere.
        if (!stopped && (!((WorkTask) completed).deferred() || Action.hindered(completed.reason()))) judge(tick, done ? "no_item_change" : completed.reason());
    }

    private void failed(WorkTask completed, GatherStep work, long tick) {
        String reason = completed.reason();
        if (completed.deferred()) {
            chooser.deferred(taskKey, reason, tick);
            if (Action.hindered(reason)) ops.hindered(tick, reason);
            else ops.waiting(tick, reason);
            return;
        }
        ops.taskFailure(reason);
        if (work != null && Search.MISSING.contains(reason)) {
            // Food is eaten when it is near; nobody goes looking for it.
            if (feeding) hunger.giveUp();
            else search.missed(taskKey, reason, () -> oreHeight(work));
        } else if (work == null || !reason.equals("inventory_full")) {
            chooser.failed(taskKey, reason, tick);
        }
    }

    private void noteStation(GatherStation station, GatherStep work) {
        if (!(work instanceof GatherStep.PlaceStation placed)) {
            job.chest.set(station.cell());
            return;
        }
        var kind = Station.valueOf(placed.kind().toUpperCase(Locale.ROOT));
        job.supply.noteStation(kind, station.cell());
        if (kind == Station.FURNACE) job.furnaces.note(station.cell());
    }

    private void judge(long tick, String reason) {
        failedOps = ops.failedOps;
        noteGain(tick);
        if (ops.stalled == null && useful.stuck(tick)) ops.stalled = "no_useful_work:" + reason;
    }

    /** Moves the stall clock if the body now holds more of anything it seeks than at the last gain. */
    private void noteGain(long tick) {
        var sought = new HashSet<String>();
        if (plan != null) sought.addAll(StepRules.outputs(plan.steps()));
        deliveries.remaining().keySet().forEach(want -> sought.addAll(job.planner.members(want)));
        sought.addAll(job.pack.items().foods());
        useful.look(tick, body().inventory().counts(), sought);
    }

    private void settle() {
        settled = true;
        job.pool.release(body().id());
        job.deposits.unseat(body().id());
        job.pool.endHelp(body().id());
        ops.wait = lost.isEmpty() ? "done" : lost.values().iterator().next();
    }

    void cancel() {
        if (task != null) task.cancel();
        // What sank for this body is the job's now: whoever works near it next follows it on.
        ops.sunk.leaveAll(job.strays);
        ops.cancel();
        ops.board.releaseAll();
        job.deposits.unseat(body().id());
    }

    Map<String, Integer> surplus() { return plan == null ? Map.of() : plan.surplus(); }
    List<Map<String, Object>> planRows() { return plan == null ? List.of() : WorkerReport.rows(plan, step, body().id()); }
    Map<String, Object> snapshot() { return WorkerReport.metrics(ops, step == null ? lastFinished : step.getClass().getSimpleName()); }
}
