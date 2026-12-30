package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FlySpeed;
import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.DoorHinge;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Pulses;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.reach.Turf;
import com.vulpine.mcb.core.tend.Dials;
import com.vulpine.mcb.core.tend.Frost;
import com.vulpine.mcb.core.tend.Halves;
import com.vulpine.mcb.core.tend.HangingVines;
import com.vulpine.mcb.core.tend.Latches;
import com.vulpine.mcb.core.tend.Machines;
import com.vulpine.mcb.core.tend.Power;
import com.vulpine.mcb.core.tend.RailBed;
import com.vulpine.mcb.core.tend.Rails;
import com.vulpine.mcb.core.tend.Strokes;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * Builds a set of blocks with a creative body: what is in the way goes first, from the top down, then the blocks go in
 * from the bottom up. The body flies to where it can see the next cell and clicks. A cell with nothing beside it gets a
 * chain of filler to place it against, and one that is closed in gets a way dug to it; both are put back afterwards.
 *
 * <p>All bodies that joined build at once. Every layer is cut into one piece for each ({@link Shares}), each has the
 * air it flies through to itself ({@link Traffic}), and no two work the same cell. Who does what is worked out from
 * where they are and what is left, so nothing about it has to outlive a restart.
 */
public final class CreativeBuildJob implements Job {
    public static final String KIND = "creative_build";

    /** The cells first looked at for the next stand, and how far that look goes. */
    private static final int NEAR = 24;
    private static final int NEAR_CELLS = 3_000;
    private static final int CREW_CELLS = 600;
    /** On a wide site only what is at hand: a way to one cell is found sooner than one to any of them. */
    private static final int ROUND_CELLS = 40;
    /** A body further than this from the next cell flies up to it before it looks for a stand. */
    private static final int CLOSE = 8;
    /** How many times one cell is worked before the build says it does not stay. */
    private static final int MAX_TRIES = 8;
    /** How many times a piston may push a block off its cell before it is no longer put back: it sets a machine off each time. */
    private static final int MAX_PUSHES = 2;
    /** How many times what failed is tried again, as long as it is not the same that fails. */
    private static final int MAX_ROUNDS = 4;
    /** Changes this far outside the build can open a way to it. */
    private static final int AROUND = 6;
    /** Layers worked at once: a body does its own piece of each before it helps with another's. */
    private static final int SPREAD = 3;
    /** Ticks a cut of a layer is kept while the body still has work in its piece. */
    private static final int SPLIT_TICKS = 20;
    /** The nearest cells of a piece a body looks through while it flies about among them, and all of it when they are done. */
    private static final int PATCH = 300;
    /** A site longer than this is built plot by plot; a plot with nothing to do is looked at again after some ticks. */
    private static final int WIDE = 40;
    private static final int IDLE = 200;
    /** With no more than this left in a plot its layers do not matter. */
    private static final int FEW = 120;
    /** How far from a cell the others keep on such a site when only one more body can dig to it. */
    private static final int CLEAR = 24;
    /** Cells all bodies together may look at in one tick to find their ways; whoever is left out goes first in the next. */
    private static final int PLAN_CELLS = 20_000;
    /** Cells compared with the plan in one tick; a large plan takes a few seconds before the first block. */
    private static final int READ_CELLS = 10_000;
    /** How many sections of the site are looked at in a tick before the work begins. */
    private static final int READ_SECTIONS = 60;
    /** How often a chunk that was not loaded is looked at again, and how long the last ones are waited for. */
    private static final int LOOK_AGAIN = 10;
    private static final int LOAD_TICKS = 600;
    /** Ticks a body with nothing to do waits before it looks again, and before it gets out of the way. */
    private static final int REST = 5;
    private static final int ASIDE = 20;
    /** What one search for a dig takes from the tick's budget, and how long until a cell without one is tried again. */
    private static final int DIG_CELLS = 4_000;
    private static final int DIG_AGAIN = 100;
    /** The same for working out what a block would close. */
    private static final int SHUT_CELLS = 50;
    /** How long a body waits by a cell it dug to and cannot work while others still build, and when it may be dug to again. */
    private static final int LET_GO = 40;
    private static final int LET_GO_REST = 400;
    private static final int MAX_RESTS = 5;
    private static final int MAX_DIGS = 40;
    /** How often a way is opened to a cell that is left at the very end: what another puts back can shut the first. */
    private static final int MAX_AIDS = 3;
    /** How often a body comes to a cell and finds another in the way before it leaves it for now. */
    private static final int HINDERED = 4;
    /** How far from a cell dug to the buried ones are done in the same visit. */
    private static final int ROOM = 8;
    /** How far from a buried cell a dig to it starts at most. */
    private static final int MOUTH = 14;
    /** The same in sections of the site, for what lies deep in the ground. */
    private static final int DEEP = 6;
    /** The same for each cell looked at to find blocks that hang free. */
    private static final int HANGING_CELLS = 40;
    /** Blocks around a cell that a way dug to it may lead through. */
    private static final int DIG_AROUND = 12;
    /** Cells looked at for a way towards a far cell: the way itself and round a building; more means it is shut in. */
    private static final int FAR_CELLS = 1_500;
    /** Cells looked at for the shortest way to a stand, before the way is sought from room to room. */
    private static final int NEAR_BY = 1_500;
    /** How many cells within reach a body in flight looks at closely each tick, for one to place on its way. */
    private static final int PASSING_CLOSE = 8;
    /** How far above the cell it is on the way to a body places others in passing, and counts them for where to stop. */
    private static final int ABOVE = 2;
    /** With no more than so many cells left to place where it is, a body sets out for the next ones. */
    private static final int LAST_FEW = 5;
    /** How far from the first place to work a cell from a better one is looked for, and how far from the cell what is counted lies. */
    private static final int STOP_AROUND = 4;
    private static final int STOP_CELLS = 12;
    /** What another stop costs, in ticks: the flight there, and the ticks it sets out and arrives in. */
    private static final int STOP_TICKS = 8;
    /** Within this of the eye, most of a cell's faces are in reach. */
    private static final double SURE = 4.6;
    private static final String ENTITY_IN_WAY = "entity_in_way";
    /** The shape of what {@link #saved} gives. */
    private static final int SAVED = 1;

    private enum Aid { CHAIN, DIG }

    private static final class Worker {
        final Body body;
        final Cell home;
        final Flyer flyer;
        boolean suspended;
        int placed;
        int broken;

        Act act;
        boolean flying;
        Cell destination;
        /** The cell it flies to so as to work it, and the one it only comes near to first. */
        Cell aim;
        Cell heading;
        boolean homeward;
        /** Since when it has found nothing to do; -1 while it has work. */
        long stuck = -1;
        /** It looks for work again from this tick. */
        long rest;
        /** How often in a row somebody was in the way where it came to work. */
        int hindered;
        /** Its next click is no sooner than this tick. */
        long click;
        /** Another would work where it hovers with nothing to do, or close the room it is in. */
        boolean leave;

        Patch patch;
        /** The part of a wide site it builds from the ground up, and those it found nothing to do in, until when. */
        Layers.Plot plot;
        final Map<Layers.Plot, Long> idle = new HashMap<>();
        Focus focus;
        /** Changed for a while, in the order to put them back; only the first is worked. */
        final List<Cell> refill = new ArrayList<>();
        final Set<Cell> shelved = new HashSet<>();
        /** The last change of the world the shelved cells were tried again for. */
        long seen;
        /** The change they were tried again for once everybody else was out of the way. */
        long alone = -1;
        final Tally tally = new Tally();
        /** The tick somebody was last in its way. */
        long hinderedAt = -1;

        Worker(Body body, Cell home, Traffic traffic) {
            this.body = body;
            this.home = home;
            this.flyer = new Flyer(body, traffic);
        }

        boolean idle() {
            return stuck >= 0 && !flying;
        }

        /** Whether another body has to leave this cell alone. */
        boolean has(Cell cell) {
            return act != null && act.cell.equals(cell) || cell.equals(aim) || cell.equals(heading)
                    || focus != null && (focus.cell.equals(cell) || focus.overlay.containsKey(cell) || focus.room.contains(cell))
                    || refill.contains(cell);
        }
    }

    /** The nearest cells of a body's piece of a large layer, as they were at one tick. */
    private record Patch(Part part, long tick, List<Cell> cells) {
    }

    /** One layer of a plot, or of the whole site when that is not built in plots. */
    private record Part(Layers.Plot plot, int layer) {
    }

    /** A layer as it was cut at one tick. */
    private record Split(long tick, Map<String, List<Cell>> pieces) {
    }

    private record Act(Cell cell, Step step, Cell stand, Action action, String before) {
    }

    /** One stuck cell with the blocks changed for it until it is done. */
    private static final class Focus {
        final Cell cell;
        final LinkedHashMap<Cell, String> overlay = new LinkedHashMap<>();
        /** What it has dug to on the way to its cell. */
        final Set<Cell> dug = new HashSet<>();
        /** What else nobody in the open could work round its cell: it does that as well before it closes the way. */
        final Set<Cell> room = new HashSet<>();

        Focus(Cell cell) {
            this.cell = cell;
        }
    }

    private final String id;
    private final WorldView view;
    private final BlockShapes shapes;
    private final BlockTable table;
    /** Remembers what it reads, so every tick starts with a new one. */
    private ReachWorld world;
    private final Map<Cell, String> targets;
    private final Box box;
    private final Box near;
    private final boolean wide;

    private final Map<String, Worker> workers = new LinkedHashMap<>();
    /** The bodies that can build this tick, and the one whose turn it is. */
    private List<Worker> crew = List.of();
    /** Where bodies of an earlier run of the build started from, for those that join now. */
    private final Deque<Cell> homes = new ArrayDeque<>();
    private Worker worker;
    private final Traffic traffic = new Traffic();
    private final Map<Part, Split> splits = new HashMap<>();
    private int budget;
    private long slice = Long.MAX_VALUE;
    private LongSupplier clock = System::nanoTime;
    private long began;
    /** Not every cell has been compared with the plan yet. */
    private boolean reading;
    /** Who goes first: the body that was left out of the last tick's planning. */
    private Worker first;
    private Look look;
    /** Which air hangs together, kept from tick to tick. */
    private final Spaces spaces;

    private final Layers pending;
    private final Set<Cell> dirty = new LinkedHashSet<>();
    private final Away unloaded = new Away();
    /** Since when all but the unloaded cells are done; -1 while there is something to do. */
    private long awaiting = -1;
    private final Map<Cell, String> failed = new LinkedHashMap<>();
    /** Cells outside the build to put back as they were. */
    private final Map<Cell, String> restore = new LinkedHashMap<>();
    /** What a body that left had still to put back; the next one takes it over. */
    private final List<Cell> loose = new ArrayList<>();

    private final Map<Cell, Set<Cell>> refused = new HashMap<>();
    private final Map<Cell, Set<String>> reasons = new HashMap<>();
    private final Map<Cell, Map<Aid, Integer>> aided = new HashMap<>();
    private final Map<Cell, Integer> tries = new HashMap<>();
    private final Hopeless hopeless = new Hopeless();
    /** When a cell no way could be dug to may be looked at again. */
    private final Map<Cell, Long> digAgain = new HashMap<>();
    private final Map<Cell, Long> chainAgain = new HashMap<>();
    /** The change of the world after which nobody found any of them, and until when that is taken for granted. */
    private long fruitless = -1;
    /** Whether only what comes last is left, as it was worked out in that tick with that many cells left. */
    private boolean quiet;
    private long quietAt = -1;
    private int quietSize;
    private long lookAgain;
    /** How often a dig or a chain to this cell was begun while the others built on, which now and then get in its way. */
    private final Map<Cell, Integer> ahead = new HashMap<>();
    private final Map<Cell, Integer> blocked = new HashMap<>();
    /** Since when a cell is left to a body that works beside it. */
    private final Map<Cell, Long> leftSince = new HashMap<>();
    private final Lights lights;
    private final Basins basins;
    private final Fittings fittings;
    private int placed;
    /** Ticks from one click of a body to its next. */
    private int clickTicks = 1;
    private final Progress progress;
    /** Someone waits for the others to be out of the building. */
    private boolean clearOut;
    /** Nothing else is left to do, so rooms are closed even with work inside; that is dug to. */
    private boolean closing;
    /** Every cell has been read once more since the last one was worked. */
    private boolean checked;
    /** How many times a piston has pushed the right block off a cell. */
    private final Map<Cell, Integer> pushed = new HashMap<>();
    private final Latches latches;
    private final Pulses pulses;
    private final Streams streams;
    private final Machines machines;
    private final Rails rails;
    private final Strokes strokes;
    /** What needs a pulse has had it. */
    private boolean pulsed;
    /** Since when a repeater or its lock has waited for the other with nothing else left to do. */
    private final Map<Cell, Long> latchSince = new HashMap<>();
    /** Power that nothing else could be done without, so that it does not wait any more. */
    private final Set<Cell> freed = new HashSet<>();
    /** Repeaters that come out and go in again, for they remember the wrong signal. */
    private final Set<Cell> reset = new HashSet<>();
    private int resets;
    /** A rail has come or gone or turned since they were looked at. */
    private boolean laid = true;
    /** When the latches are looked at: the circuits have come to rest by then. */
    private long restedAt;
    private static final int LATCH_WAIT = 40, RESTS = 30, MAX_RESETS = 3;
    /** What had failed when it was last tried again, and how many times that was. */
    private Set<Cell> lastFailed = Set.of();
    private int rounds;
    private long ticks;
    private long version;
    /** With this few cells left the job tells what they wait for, worked out now and then. */
    private static final int TOLD = 5_000;
    private Map<String, Integer> waiting = Map.of();
    /** What the cells that change by themselves have been, since a body last worked there. */
    private final Map<Cell, Set<String>> been = new HashMap<>();
    /** What the click that is being made right now changes. */
    private final Set<Cell> clicked = new HashSet<>();
    /** Those of them that were wrong and came right by themselves. */
    private final Set<Cell> returned = new HashSet<>();
    private static final Set<String> GROWS = Set.of("minecraft:vine", "minecraft:chorus_plant", "minecraft:chorus_flower",
            "minecraft:weeping_vines", "minecraft:weeping_vines_plant", "minecraft:twisting_vines", "minecraft:twisting_vines_plant",
            "minecraft:cave_vines", "minecraft:cave_vines_plant", "minecraft:kelp", "minecraft:kelp_plant", "minecraft:bamboo",
            "minecraft:sugar_cane", "minecraft:cactus");
    private JobStatus status = JobStatus.RUNNING;
    private String reason;

    public CreativeBuildJob(String id, WorldView view, BlockShapes shapes, BlockTable table,
            Map<Cell, String> targets, Map<Cell, CellData> data, EntityView entities) {
        this.id = id;
        this.view = view;
        this.shapes = shapes;
        this.table = table;
        this.world = new ReachWorld(view, shapes, table);
        this.targets = HangingVines.leaveOut(Halves.mend(targets)); // as they are: a large template's cells are not copied
        this.lights = new Lights(this.targets, view);
        this.basins = new Basins(this.targets, view, table);
        this.latches = new Latches(this.targets, view);
        this.pulses = new Pulses(this.targets, view);
        this.streams = new Streams(this.targets, view);
        this.machines = new Machines(this.targets, latches);
        this.rails = new Rails(this.targets, view);
        this.strokes = new Strokes(this.targets);
        this.fittings = new Fittings(data, this.targets, view, table, entities);
        this.pending = new Layers(lights::last);
        this.box = Box.around(this.targets.keySet());
        this.near = box.grow(AROUND);
        this.spaces = new Spaces(new Air(world), box);
        this.wide = Math.max(box.max().x() - box.min().x(), box.max().z() - box.min().z()) >= WIDE;
        dirty.addAll(this.targets.keySet());
        this.progress = new Progress(this.targets);
    }

    /**
     * How far the build is, but for what the world shows: the cells outside it to put back, what was filled and
     * put up once ({@link Fittings}), the fires that were lit (they may have gone out), where the bodies started from and the counts. It is about the build and names no body:
     * another crew can go on with it ({@link #goOn}).
     */
    @Override
    public Optional<Saved> saved() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", SAVED);
        Map<Cell, String> back = new LinkedHashMap<>(restore);
        back.values().removeIf(Objects::isNull);
        out.put("restore", CellLists.byState(back));
        List<Cell> starts = new ArrayList<>();
        workers.values().forEach(w -> starts.add(w.home));
        starts.addAll(homes);
        out.put("homes", CellLists.flat(starts));
        out.put("contents", fittings.save());
        out.put("lit", CellLists.flat(lights.lit()));
        out.put("placed", placed);
        out.put("elapsed", ticks);
        return Optional.of(new Saved(box, out));
    }

    /** Before anybody joins: the job goes on from where an earlier one of the same build was ({@link #saved}). */
    public void goOn(Map<String, Object> progress) {
        if (CellLists.whole(progress.get("version"), "version") != SAVED) {
            throw CellLists.bad("version");
        }
        restore.putAll(CellLists.states(progress.get("restore"), "restore"));
        dirty.addAll(restore.keySet());
        homes.addAll(CellLists.cells(progress.get("homes"), "homes"));
        if (progress.get("contents") != null) {
            fittings.restore(CellLists.map(progress.get("contents"), "contents"));
        }
        CellLists.cells(progress.get("lit"), "lit").forEach(lights::lit);
        placed = CellLists.whole(progress.get("placed"), "placed");
        ticks = CellLists.number(progress.get("elapsed"), "elapsed");
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public JobStatus status() {
        return status;
    }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("targets", targets.size());
        out.put("placed", placed);
        out.put("pending", pending.size());
        out.put("shelved", workers.values().stream().mapToInt(w -> w.shelved.size()).max().orElse(0));
        out.put("restoring", restore.size());
        out.put("waits", waiting);
        out.put("focus", workers.values().stream().filter(w -> w.focus != null).map(w -> key(w.focus.cell))
                .findFirst().orElse(null));
        Map<String, String> cells = new LinkedHashMap<>();
        failed.forEach((cell, why) -> cells.put(key(cell), why));
        out.put("failed", cells);
        out.put("reason", reason);
        out.put("stop", status == JobStatus.DONE ? "done" : reason);
        out.put("phase", status.terminal() ? "done" : "building");
        out.put("elapsed_ticks", ticks);
        out.put("bent_rails", rails.bent().stream().map(CreativeBuildJob::key).toList());
        out.put("dry_streams", status.terminal() ? streams.stopped().stream().map(CreativeBuildJob::key).toList() : List.of());
        out.put("other_pictures", fittings.otherPictures());
        out.put("animals", fittings.animalsThere());
        out.put("animals_left", fittings.animalsLeft());
        out.putAll(progress.report());
        Map<String, Object> bodies = new LinkedHashMap<>();
        workers.forEach((bodyId, w) -> bodies.put(bodyId, Map.of("state", doing(w), "placed", w.placed,
                "broken", w.broken, "ticks", w.tally.report())));
        out.put("bodies", bodies);
        return out;
    }

    private String doing(Worker w) {
        if (w.suspended) {
            return "suspended";
        }
        return w.act != null ? w.act.step.kind().name().toLowerCase(Locale.ROOT) + " " + key(w.act.cell)
                : w.flying ? "flying to " + key(w.destination) : w.stuck >= 0 || !crew.contains(w) || status.terminal() ? "waiting"
                        : "looking";
    }

    /** No body starts to plan once the bodies before it have taken this long in one tick: a server has to keep its pace. */
    public CreativeBuildJob within(long nanos) {
        return within(nanos, System::nanoTime);
    }

    CreativeBuildJob within(long nanos, LongSupplier clock) {
        slice = nanos;
        this.clock = clock;
        return this;
    }

    /** A body clicks at most once in so many ticks; it flies on meanwhile. */
    public CreativeBuildJob clickEvery(int ticks) {
        clickTicks = ticks;
        return this;
    }

    /** Where block changes matter to the job. */
    public Box watchBox() {
        return near;
    }

    @Override
    public boolean owns(Cell cell) {
        return targets.containsKey(cell) || restore.containsKey(cell);
    }

    @Override
    public long cellsVersion() {
        return version;
    }

    @Override
    public Set<Cell> keeps() {
        Set<Cell> out = new HashSet<>();
        targets.forEach((cell, state) -> {
            if (!BlockState.isAir(state)) {
                out.add(cell);
            }
        });
        return out;
    }

    private static String key(Cell cell) {
        return cell.x() + "," + cell.y() + "," + cell.z();
    }

    /**
     * Whether a change may open something up to the crew. A clock of redstone ticks for good and grass spreads for hours: a block
     * that goes back by itself to what it has been before, or soil that is overgrown, is no reason for everybody to look again.
     */
    private boolean news(Cell cell, String before, String after) {
        if (clicked.contains(cell) || crew.stream().anyMatch(w -> w.act != null && w.act.cell.equals(cell))) {
            been.remove(cell);
            returned.remove(cell);
            return true;
        }
        if (Turf.soil(before) && Turf.soil(after)) {
            return false;
        }
        Set<String> states = been.computeIfAbsent(cell, c -> new HashSet<>());
        states.add(String.valueOf(before));
        boolean fresh = states.add(String.valueOf(after));
        if (!fresh && right(cell, after) && !right(cell, before)) {
            returned.add(cell);
        }
        return fresh;
    }

    /** For tests: the cells taken for a machine's. */
    Set<Cell> movedByThemselves() {
        return Set.copyOf(returned);
    }

    private boolean right(Cell cell, String state) {
        String want = targets.get(cell);
        return want != null && state != null && BlockMatch.matches(want, state);
    }

    /**
     * Nobody's to mend: a machine takes the block away and brings it back by itself, or something has grown where all was
     * right. What is washed away does not come back, and is put up again.
     */
    private boolean itsOwn(Cell cell, String have) {
        return returned.contains(cell) || GROWS.contains(BlockState.name(have))
                && been.getOrDefault(cell, Set.of()).stream().anyMatch(state -> right(cell, state));
    }

    /** To be told of every block change in the world while the job runs. */
    public WorldChanges changes() {
        return (cell, before, after) -> {
            if (!near.contains(cell)) {
                return;
            }
            dirty.add(cell);
            dirty.addAll(strokes.with(cell));
            if (Dials.moving(after) && right(cell, before)) {
                pushed.merge(cell, 1, Integer::sum);
            }
            progress.changed(cell);
            spaces.changed(cell);
            lights.saw(cell, after);
            pulses.saw(cell, after).forEach(this::clearPulse);
            streams.saw(cell, after).forEach(this::clearPulse);
            if (latches.part(cell)) {
                version++; // the other one may have waited for it
                for (Face face : Face.values()) {
                    forgive(face.step(cell));
                }
            }
            if (RailBed.rail(before) || RailBed.rail(after) || rails.tops().contains(cell)) {
                railed(cell, after);
            }
            if (!news(cell, before, after)) {
                return;
            }
            version++;
            if (before != null && after != null && table.replaceable(before) && !table.replaceable(after)) {
                hopeless.filled(cell);
            } else {
                hopeless.changed(cell);
            }
            forgive(cell);
            for (Face face : Face.values()) {
                forgive(face.step(cell));
            }
        };
    }

    /** The next rail may go in now, and the one that helps a slope go up or come down. */
    private void railed(Cell cell, String after) {
        for (Cell top : rails.tops()) {
            if (top.equals(cell) && !targets.containsKey(top) && RailBed.rail(after)) {
                restore.putIfAbsent(top, BlockState.AIR);
            }
            dirty.add(top);
        }
        latchSince.clear(); // it goes on
        laid = true;
        version++;
        rails.parts().forEach(this::forgive);
    }

    private void forgive(Cell cell) {
        workers.values().forEach(w -> w.shelved.remove(cell));
        refused.remove(cell);
        reasons.remove(cell);
    }

    @Override
    public void join(Body body) {
        if (!workers.containsKey(body.id())) {
            workers.put(body.id(), new Worker(body, homes.isEmpty() ? body.pose().cell() : homes.poll(), traffic));
        }
    }

    @Override
    public void leave(String bodyId) {
        Worker gone = workers.remove(bodyId);
        if (gone != null) {
            release(gone);
            traffic.leave(bodyId);
        }
    }

    @Override
    public void suspend(String bodyId, String why) {
        Worker held = workers.get(bodyId);
        if (held != null) {
            held.suspended = true;
            release(held);
        }
    }

    @Override
    public void resume(String bodyId) {
        Worker held = workers.get(bodyId);
        if (held != null) {
            held.suspended = false;
        }
    }

    @Override
    public void cancel(String why) {
        if (!status.terminal()) {
            finish(JobStatus.CANCELLED, why);
        }
    }

    /** Lets go of a body: what it was doing is dropped, and looked at again by whoever is next. */
    private void release(Worker w) {
        if (w.act != null || w.flying) {
            w.body.cancel();
        }
        if (w.act != null) {
            dirty.add(w.act.cell);
        }
        if (w.focus != null) {
            // The next one may dig to it again.
            aided.remove(w.focus.cell);
            endFocus(w);
        }
        loose.addAll(w.refill);
        w.refill.clear();
        w.act = null;
        w.flying = false;
        w.aim = null;
        w.heading = null;
        w.homeward = false;
        w.stuck = -1;
        w.shelved.clear();
        refused.clear();
        blocked.clear();
    }

    private void finish(JobStatus end, String why) {
        workers.values().forEach(this::release);
        status = end;
        reason = why;
    }

    @Override
    public void tick(long now) {
        if (status.terminal()) {
            return;
        }
        ticks++;
        List<Worker> here = workers.values().stream().filter(w -> !w.suspended).toList();
        crew = here.stream().filter(w -> w.body.creative()).toList();
        for (Worker w : workers.values()) {
            if (!w.suspended && !crew.contains(w)) {
                release(w);
            }
            if (!w.flying) {
                traffic.hold(w.body.id(), Flyer.feet(w.body));
            }
        }
        if (crew.isEmpty()) {
            if (!here.isEmpty()) {
                finish(JobStatus.FAILED, "not_creative");
            }
            return;
        }
        see();
        for (Cell cell : fittings.look(ticks)) {
            dirty.add(cell);
            dirty.addAll(Fittings.over(cell));
            version++;
        }
        boolean read = dirty.isEmpty() && unloaded.isEmpty();
        for (Worker w : crew) {
            if (w.act != null && w.act.action.status() != Action.Status.RUNNING) {
                settle(w);
            }
        }
        // One that is hatched just now may be there before its body says so: it would count for another.
        // And a wall that is opened to get at one is no work left over.
        if (crew.stream().allMatch(w -> w.act == null && (w.focus == null || !fittings.animalAt(w.focus.cell, pending.get(w.focus.cell))))) {
            for (Cell cell : fittings.herd(world, pending, read, ticks)) {
                dirty.add(cell);
                version++;
            }
        }
        if (!unloaded.isEmpty() && ticks % LOOK_AGAIN == 0) {
            List<Cell> back = unloaded.back(view);
            if (!back.isEmpty()) {
                dirty.addAll(back);
                back.forEach(spaces::changed);
                awaiting = -1;
            }
        }
        refresh();
        if (laid && resets < MAX_RESETS) {
            // as soon as all of theirs are in: later a cart stands on them
            laid = false;
            List<Cell> wrong = rails.wrong();
            if (!wrong.isEmpty()) {
                resetLatches(wrong);
            }
        }
        if (!machines.none()) {
            machines.look(cell -> {
                Step step = pending.get(cell);
                return step != null && (step.kind() == Step.Kind.PLACE || step.kind() == Step.Kind.BREAK);
            }, cell -> pending.get(cell) != null, cell -> fittings.stocks(pending.get(cell)), ticks);
        }
        if (ticks % LOOK_AGAIN == 0) {
            waiting = pending.size() <= TOLD ? waits() : Map.of();
        }
        reading = spaces.readOn(READ_SECTIONS) | !dirty.isEmpty();
        budget = PLAN_CELLS;
        int start = Math.max(0, crew.indexOf(first));
        first = null;
        began = clock.getAsLong();
        for (int i = 0; i < crew.size() && !status.terminal(); i++) {
            worker = crew.get((start + i) % crew.size());
            turn();
        }
        crew.forEach(w -> w.tally.add(doingNow(w), w.focus != null || !w.refill.isEmpty()));
    }

    private Tally.Doing doingNow(Worker w) {
        if (w.act != null) {
            return doing(w.act.step.kind());
        }
        if (w.flying) {
            return w.aim != null ? Tally.Doing.TO_STAND : w.heading != null ? Tally.Doing.ACROSS : Tally.Doing.ASIDE;
        }
        return reading ? Tally.Doing.READING : w.stuck >= 0 ? Tally.Doing.IDLE
                : w.hinderedAt == ticks || ticks < w.rest ? Tally.Doing.HINDERED : Tally.Doing.PLANNING;
    }

    private static Tally.Doing doing(Step.Kind kind) {
        return switch (kind) {
            case PLACE -> Tally.Doing.PLACING;
            case BREAK -> Tally.Doing.BREAKING;
            default -> Tally.Doing.USING;
        };
    }

    /** Nothing more is planned in this tick: who flies or works goes on, the others plan in the next. */
    private boolean spent() {
        if (budget > 0 && clock.getAsLong() - began > slice) {
            budget = 0;
        }
        return budget <= 0;
    }

    /** The world is read anew: a block has changed. */
    private void see() {
        world = new ReachWorld(view, shapes, table);
        spaces.look(new Air(world));
        look = null;
    }

    private void turn() {
        if (worker.act != null) {
            return;
        }
        if (worker.flying) {
            advance();
            if (worker.flying) {
                placePassing();
                return;
            }
        } else if (worker.body.busy()) {
            return;
        }
        if (ticks < worker.rest || ticks < worker.click) {
            return;
        }
        if (reading) {
            return;
        }
        if (spent()) {
            first = first == null ? worker : first;
            return;
        }
        choose();
        if (worker.flying && worker.act == null) {
            placePassing();
        }
    }

    /**
     * Places a block that comes within reach on the flight to the next stand. Only what is due by then: little above the
     * cell it flies to, and nothing in its own way.
     */
    private void placePassing() {
        Worker w = worker;
        Cell to = w.aim != null ? w.aim : w.heading;
        if (to == null || ticks < w.click || reading || w.focus != null || !w.refill.isEmpty() || spent() || !w.body.handsFree()
                || !pending.containsKey(to) || pending.get(to).kind() != Step.Kind.PLACE) {
            return;
        }
        Vec eye = ReachCheck.eye(w.body.pose());
        Cell here = w.body.pose().cell();
        if (look == null) {
            look = new Look();
        }
        List<Cell> due = new ArrayList<>();
        for (Cell section : Spaces.around(here)) {
            for (Cell cell : pending.section(section)) {
                if (cell.y() <= to.y() + ABOVE && Hands.distance(eye, cell) <= Hands.FAR && pending.get(cell).kind() == Step.Kind.PLACE
                        && !w.shelved.contains(cell) && !refusedAt(cell, here) && !hopeless.contains(cell)
                        && crew.stream().noneMatch(o -> o != w && o.has(cell))) {
                    due.add(cell);
                }
            }
        }
        Vec end = Air.centre(w.destination);
        // What is surely in reach, the lowest first, and of those what it leaves behind.
        due.sort(Comparator.<Cell, Boolean>comparing(c -> Hands.distance(eye, c) > SURE).thenComparingInt(Cell::y).thenComparingDouble(c -> -Hands.distance(end, c))
                .thenComparing(Comparator.naturalOrder()));
        int close = 0;
        for (Cell cell : due) {
            if (close >= PASSING_CLOSE) {
                return;
            }
            if (waitsFor(cell) != null) {
                continue;
            }
            close++;
            if (look.from(cell, eye, here) && look.leavesOpen(cell, w.destination) && w.flyer.clearOf(look.with(cell))) {
                budget -= SHUT_CELLS;
                put(cell, here);
                return;
            }
        }
    }

    private void settle(Worker w) {
        Act done = w.act;
        w.act = null;
        dirty.add(done.cell);
        if (done.step.kind() == Step.Kind.FILL) {
            fittings.worked(done.cell, done.step, done.action);
            dirty.addAll(Fittings.over(done.cell)); // a trapdoor over a stand is shut now
        }
        if (done.action.status() == Action.Status.DONE) {
            blocked.clear();
            closing = false;
            clearOut = false;
            if (done.step.kind() == Step.Kind.USE && !Step.strikes(done.step, done.before) && !done.before.equals(view.state(done.cell))) {
                tries.merge(done.cell, -1, Integer::sum); // a plant that grew, one more candle: getting there
            }
            if (done.step.kind() == Step.Kind.PLACE && targets.containsKey(done.cell)) {
                placed++;
            }
            if (done.step.kind() == Step.Kind.PLACE) {
                w.placed++;
            } else if (done.step.kind() == Step.Kind.BREAK) {
                w.broken++;
            }
            return;
        }
        w.tally.failed(doing(done.step.kind()));
        String why = String.valueOf(done.action.reason());
        if (crew.size() > 1 && why.equals(ENTITY_IN_WAY)) {
            w.rest = ticks + REST;
            return;
        }
        refused.computeIfAbsent(done.cell, c -> new HashSet<>()).add(done.stand);
        if (!reasons.computeIfAbsent(done.cell, c -> new HashSet<>()).add(why)) {
            giveUp(done.cell, why);
        }
    }

    private void giveUp(Cell cell, String why) {
        if (fittings.leave(cell, pending.get(cell), why)) {
            dirty.add(cell);
            closing = false;
            return;
        }
        failed.put(cell, why);
        pending.remove(cell);
        basins.changed(cell);
        progress.mark(cell, Progress.Mark.MISSING);
        closing = false;
    }

    /** What stood there for a moment comes out again. */
    private void clearPulse(Cell spot) {
        dirty.add(spot);
        version++;
        forgive(spot);
    }

    private String wanted(Cell cell) {
        if (pulses.at(cell)) {
            return Pulses.POWER;
        }
        if (streams.at(cell)) {
            return Streams.PLUG;
        }
        String want = rails.helper(cell);
        for (Worker w : workers.values()) {
            if (want == null && w.focus != null) {
                want = w.focus.overlay.get(cell);
            }
        }
        if (want == null) {
            String there = strokes.belongs(cell, view, table::fullCube);
            want = fittings.forNow(cell, there != null ? there : targets.get(cell));
        }
        return want != null ? want : restore.get(cell);
    }

    /** A block of live coral dies while no water touches it: it is put in anew once the water beside it is there. */
    private boolean dried(Cell cell, String want, String have) {
        if (!want.endsWith("_coral_block") || !have.equals(want.replace("minecraft:", "minecraft:dead_"))) {
            return false;
        }
        for (Face face : Face.values()) {
            String beside = view.state(face.step(cell));
            if (beside != null && (table.fluid(beside) == BlockTable.Fluid.WATER || table.fluid(beside) == BlockTable.Fluid.FLOWING_WATER)) {
                return false;
            }
        }
        return true;
    }

    /** What is, or will be, on top of the cell. */
    private String over(Cell cell) {
        Cell above = Face.UP.step(cell);
        String want = targets.get(above);
        return want != null ? want : view.state(above);
    }

    /** Works out again what is to be done with the cells that changed. */
    private void refresh() {
        int left = READ_CELLS;
        for (Iterator<Cell> cells = dirty.iterator(); cells.hasNext() && left > 0; left--) {
            Cell cell = cells.next();
            cells.remove();
            basins.changed(cell);
            String want = wanted(cell);
            String have = view.state(cell);
            unloaded.remove(cell);
            pending.remove(cell);
            if (want == null) {
                continue;
            }
            if (have == null) {
                unloaded.add(cell);
                progress.mark(cell, Progress.Mark.UNKNOWN);
                continue;
            }
            if (reset.contains(cell)) {
                if (right(cell, have)) {
                    pending.put(cell, new Step(Step.Kind.BREAK, null));
                    continue;
                }
                reset.remove(cell);
            }
            // what is taken out for the way to another cell comes out, whoever else moves it
            boolean dug = BlockState.isAir(want) && !BlockState.isAir(targets.getOrDefault(cell, BlockState.AIR));
            boolean stray = strokes.belongs(cell, view, table::fullCube) != null;
            Step step = lights.burnt(cell, want, have) || dried(cell, want, have) || Turf.settled(want, have, over(cell), shapes)
                    || Patina.aged(want, have) || Frost.settled(want, have, cell, view::state) || fittings.trail(cell, want, have) || !dug && (itsOwn(cell, have) || !stray && strokes.moved(cell, view))
                    ? new Step(Step.Kind.DONE, null) : Step.next(want, have, table);
            if (step.kind() == Step.Kind.DONE) {
                step = fittings.next(cell, have);
            } else {
                fittings.wrong(cell, want, have);
            }
            progress.mark(cell, step.kind() == Step.Kind.DONE ? null
                    : step.kind() == Step.Kind.BREAK && !failed.containsKey(cell) ? Progress.Mark.WRONG
                    : Progress.Mark.MISSING);
            switch (step.kind()) {
                case DONE -> {
                    failed.remove(cell);
                    aided.remove(cell); // another's dig may take it out again
                    if (workers.values().stream().allMatch(w -> w.focus == null) && rails.helper(cell) == null) {
                        restore.remove(cell);
                    }
                }
                case IMPOSSIBLE -> failed.put(cell, step.what());
                default -> {
                    if (!failed.containsKey(cell)) {
                        pending.put(cell, step);
                    }
                }
            }
        }
    }

    private void choose() {
        Worker w = worker;
        w.heading = null;
        if (w.focus != null && !pending.containsKey(w.focus.cell) && !nextInRoom()) {
            endFocus(w);
            refresh();
        }
        if (w.focus == null) {
            w.refill.addAll(loose);
            loose.clear();
            w.refill.removeIf(cell -> !pending.containsKey(cell));
        }
        if (w.focus != null ? work(focusCells()) : w.refill.isEmpty() ? workLayers() : work(List.of(w.refill.get(0)))) {
            return;
        }
        if (w.focus == null && !w.refill.isEmpty()) {
            w.refill.clear();
            return;
        }
        if (w.stuck < 0) {
            w.stuck = ticks;
        }
        if (w.focus != null && digOn()) {
            return;
        }
        if (w.focus != null && ticks - w.stuck >= LET_GO && crew.stream().anyMatch(o -> o != w && o.stuck < 0)
                && ahead.getOrDefault(w.focus.cell, 0) > 0) {
            // What it opened has been built over, or somebody is in the way: others are still at work, so it is, too.
            long rest = LET_GO_REST * (long) (pending.size() <= FEW ? 1 : Math.min(MAX_RESTS, ahead.get(w.focus.cell)));
            digAgain.put(w.focus.cell, ticks + rest);
            chainAgain.put(w.focus.cell, ticks + rest);
            endFocus(w);
            refresh();
            return;
        }
        if (crew.size() > 1 && w.focus == null && !wide && workAhead()) {
            return;
        }
        if (version > w.seen) {
            w.seen = version;
            if (!w.shelved.isEmpty()) {
                w.shelved.clear();
                w.rest = crew.size() > 1 ? ticks + REST : 0;
                return;
            }
        }
        if (crew.stream().anyMatch(o -> o != w && (o.stuck < 0 || o.seen < version))) {
            aside();
        } else if (basins.rising(basins.pouring(pending).filter(c -> Basins.FILLS.equals(waitsFor(c))).toList(), ticks)) {
            w.rest = ticks + REST;
        } else if (!(latches.none() && machines.none() && rails.none()) && quiet() && pending.cells().stream().anyMatch(c -> LATCH.equals(waitsFor(c)))) {
            w.rest = ticks + 2;
        } else if (!pending.isEmpty() && !closing) {
            closing = true;
            hopeless.clear();
            crew.forEach(o -> o.shelved.clear());
        } else if (!pending.isEmpty() && dropUnheld()) {
            closing = false;
        } else if (!pending.isEmpty()) {
            if (w != digger()) {
                clearOut = true;
                aside();
            } else if (alone() && !w.shelved.isEmpty() && w.alone != version) {
                // A block that would have shut somebody in can be placed now that they are out.
                w.alone = version;
                w.shelved.clear();
                hopeless.clear();
            } else if (alone()) {
                unstick();
            } else {
                // Those left may be behind this one: after a while it makes way as well.
                boolean waited = clearOut && ticks - w.stuck >= 2 * ASIDE;
                clearOut = true;
                w.rest = ticks + 2;
                if (waited) {
                    aside();
                }
            }
        } else {
            goHome();
        }
    }

    /**
     * Gives up what hangs on or stands on a block that has failed itself: one after the other they would each take a turn of the whole crew.
     * Ground that the plan leaves out and that is not there, over a cave, is filled in first.
     */
    private boolean dropUnheld() {
        List<Cell> floors = new ArrayList<>();
        List<Cell> unheld = pending.cells().stream().filter(cell -> {
            if (!"no_support".equals(waitsFor(cell))) {
                return false;
            }
            BlockTable.Support support = table.support(todo(cell).what());
            Cell on = support == null || support.cell(cell) == null ? cell.offset(0, -1, 0) : support.cell(cell);
            if (!targets.containsKey(on) && !failed.containsKey(on) && !pending.containsKey(on) && table.replaceable(String.valueOf(view.state(on)))) {
                floors.add(on);
                return false;
            }
            return failed.containsKey(on) || !pending.containsKey(on);
        }).toList();
        floors.forEach(on -> restore.put(on, Detour.FILLER));
        dirty.addAll(floors);
        unheld.forEach(cell -> giveUp(cell, "no_support"));
        return !unheld.isEmpty() || !floors.isEmpty();
    }

    /** Its own piece of the next few layers, then what others have left of them, then the layers after those. */
    private boolean workLayers() {
        // Far to fly: what is near comes before the lowest layer, also when it takes a detour.
        if (wide && (workPlots() || crew.size() > 1 && workAhead())) {
            return true;
        }
        return workTogether(null, pending.inOrder(), crew);
    }

    /** Several bodies in one place: each its piece of the next few layers, then what the others have left of them. */
    private boolean workTogether(Layers.Plot plot, SortedMap<Integer, Set<Cell>> all, List<Worker> together) {
        List<Integer> layers = List.copyOf(all.keySet());
        for (int from = 0; from < layers.size(); from += SPREAD) {
            List<Integer> next = layers.subList(from, Math.min(from + SPREAD, layers.size()));
            for (int layer : next) {
                Part part = new Part(plot, layer);
                Collection<Cell> piece = piece(part, all, together);
                if (piece.size() > PATCH && work(patch(part, piece)) || work(piece)) {
                    return true;
                }
            }
            if (together.size() > 1) {
                for (int layer : next) {
                    if (work(all.get(layer))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** On a wide site each body builds one plot from the ground up, so it does not cross the site for every layer. */
    private boolean workPlots() {
        Worker w = worker;
        if (w.plot != null && (workPlot(w.plot) || crew.size() > 1 && workRound())) {
            return true;
        }
        if (w.plot != null) {
            w.idle.put(w.plot, ticks + IDLE);
            w.plot = null;
        }
        w.idle.values().removeIf(until -> ticks >= until);
        Cell here = w.body.pose().cell();
        List<Layers.Plot> free = new ArrayList<>(pending.plots());
        free.removeIf(plot -> w.idle.containsKey(plot) || crew.stream().anyMatch(o -> plot.equals(o.plot)));
        Map<Layers.Plot, Integer> far = free.isEmpty() ? Map.of() : flights(here, free);
        free.sort(Comparator.<Layers.Plot>comparingInt(plot -> far.getOrDefault(plot, Integer.MAX_VALUE))
                .thenComparingDouble(plot -> plot.from(here)).thenComparingInt(Layers.Plot::x).thenComparingInt(Layers.Plot::z));
        boolean tried = false; // to sort them may take all the time there is: without one of them done the next tick would do the same
        for (Layers.Plot plot : free) {
            if (tried && spent()) {
                return true; // the rest of them next tick
            }
            tried = true;
            if (workPlot(plot)) {
                w.plot = plot;
                return true;
            }
            w.idle.put(plot, ticks + IDLE);
        }
        return shareAPlot();
    }

    /** With fewer plots left than bodies, one that has much left takes several: the one with the most for each of them. */
    private boolean shareAPlot() {
        Layers.Plot best = null;
        int most = FEW;
        for (Layers.Plot plot : pending.plots()) {
            long there = crew.stream().filter(o -> plot.equals(o.plot)).count();
            int each = there == 0 || worker.idle.containsKey(plot) ? 0
                    : (int) (pending.inOrder(plot).values().stream().mapToInt(Set::size).sum() / (there + 1));
            if (each > most) {
                most = each;
                best = plot;
            }
        }
        if (best == null) {
            return false;
        }
        if (workPlot(best)) {
            worker.plot = best;
            return true;
        }
        worker.idle.put(best, ticks + IDLE);
        return false;
    }

    /** The plots in the order a body comes to work in them when it flies on and on. */
    private Map<Layers.Plot, Integer> flights(Cell here, List<Layers.Plot> plots) {
        budget -= PLAN_CELLS / 5;
        Map<Layers.Plot, Integer> out = new HashMap<>();
        Set<Layers.Plot> left = new HashSet<>(plots);
        spaces.nearest(here, room -> {
            for (Cell section : Spaces.round(room)) {
                Layers.Plot plot = Layers.Plot.of(new Cell(section.x() * Spaces.SIZE, 0, section.z() * Spaces.SIZE));
                if (left.contains(plot) && !pending.section(section).isEmpty()) {
                    left.remove(plot);
                    out.put(plot, out.size());
                }
            }
            return left.isEmpty() ? Optional.of(true) : Optional.empty();
        });
        return out;
    }

    private boolean workPlot(Layers.Plot plot) {
        Collection<Set<Cell>> layers = pending.inOrder(plot).values();
        if (layers.stream().mapToInt(Set::size).sum() <= FEW) {
            // So few are left that going by layers is up and down for each: whatever is next to the body.
            List<Cell> all = new ArrayList<>();
            layers.forEach(all::addAll);
            return !all.isEmpty() && work(all);
        }
        List<Worker> together = crew.stream().filter(o -> o == worker || plot.equals(o.plot)).toList();
        if (together.size() > 1) {
            return workTogether(plot, pending.inOrder(plot), together);
        }
        for (Set<Cell> layer : List.copyOf(pending.inOrder(plot).values())) {
            if (work(layer)) {
                return true;
            }
        }
        return false;
    }

    private List<Cell> patch(Part part, Collection<Cell> piece) {
        Patch last = worker.patch;
        if (last == null || !last.part.equals(part) || ticks - last.tick >= SPLIT_TICKS
                || last.cells.stream().noneMatch(pending::containsKey)) {
            Vec eye = ReachCheck.eye(worker.body.pose());
            List<Cell> cells = new ArrayList<>(piece);
            cells.removeIf(cell -> !pending.containsKey(cell));
            cells.sort(Comparator.comparingDouble(c -> Hands.distance(eye, c)));
            last = new Patch(part, ticks, List.copyOf(cells.subList(0, Math.min(PATCH, cells.size()))));
            worker.patch = last;
        }
        return last.cells;
    }

    private Collection<Cell> piece(Part part, SortedMap<Integer, Set<Cell>> all, List<Worker> together) {
        Set<Cell> cells = all.get(part.layer);
        if (together.size() == 1) {
            return cells;
        }
        String id = worker.body.id();
        Split split = splits.get(part);
        if (split == null || !split.pieces.containsKey(id) || ticks - split.tick >= SPLIT_TICKS
                || split.tick < ticks && split.pieces.get(id).stream().noneMatch(pending::containsKey)) {
            Map<String, Cell> at = new LinkedHashMap<>();
            together.forEach(w -> at.put(w.body.id(), w.body.pose().cell()));
            split = new Split(ticks, Shares.split(cells, at));
            splits.put(part, split);
            splits.keySet().removeIf(p -> Objects.equals(p.plot, part.plot) && !all.containsKey(p.layer));
        }
        return split.pieces.get(id);
    }

    /** Who digs when there is nothing else to do: one that has begun, else the body nearest to a cell that is left. */
    private Worker digger() {
        return crew.stream().min(Comparator.<Worker, Boolean>comparing(w -> w.focus == null).thenComparingDouble(w -> {
            Vec eye = ReachCheck.eye(w.body.pose());
            return pending.cells().stream().mapToDouble(c -> Hands.distance(eye, c)).min().orElse(0);
        })).orElseThrow();
    }

    /** Whether nobody else hovers in the building: a cell another is in the way of is not one to dig to or give up. */
    private boolean alone() {
        Spaces exits = spaces;
        return crew.stream().filter(o -> o != worker && inTheWay(o)).map(o -> o.body.pose().cell())
                .noneMatch(at -> box.contains(at) && exits.open(at));
    }

    /** Whether a body is near what the digger would work next; across a wide site it is in nobody's way. */
    private boolean inTheWay(Worker other) {
        if (!wide) {
            return true;
        }
        Vec digs = ReachCheck.eye(digger().body.pose());
        Vec eye = ReachCheck.eye(other.body.pose());
        return pending.cells().stream().min(Comparator.comparingDouble(c -> Hands.distance(digs, c)))
                .filter(c -> Hands.distance(eye, c) < CLEAR).isPresent();
    }

    /** Nothing to do while others still have: out of their way after a while. */
    private void aside() {
        worker.rest = ticks + REST;
        if (worker.leave) {
            worker.leave = false;
            if (wide && getOut()) {
                return;
            }
        }
        if (!worker.homeward && (clearOut && inTheWay(worker) || !wide && ticks - worker.stuck >= ASIDE)) {
            flyHome();
        }
    }

    /** The cell nearest to the one just done that was as buried, while the way there is open. */
    private boolean nextInRoom() {
        Focus done = worker.focus;
        done.room.removeIf(cell -> !pending.containsKey(cell));
        Optional<Cell> next = done.room.stream().filter(cell -> waitsFor(cell) == null)
                .min(Comparator.<Cell>comparingInt(cell -> Spaces.steps(cell, done.cell)).thenComparing(Comparator.naturalOrder()));
        if (next.isEmpty()) {
            return false;
        }
        Focus focus = new Focus(next.get());
        focus.overlay.putAll(done.overlay);
        focus.room.addAll(done.room);
        focus.room.remove(focus.cell);
        worker.focus = focus;
        rest(focus.cell);
        worker.shelved.clear();
        buriedRound(focus);
        return true;
    }

    /** Takes over the buried cells near its own that nobody else is at. */
    private void buriedRound(Focus focus) {
        for (Cell section : Spaces.around(focus.cell)) {
            for (Cell cell : hopeless.section(section)) {
                if (Spaces.steps(cell, focus.cell) <= ROOM && !cell.equals(focus.cell) && pending.containsKey(cell)
                        && crew.stream().noneMatch(o -> o != worker && o.has(cell))) {
                    focus.room.add(cell);
                }
            }
        }
    }

    /** Out of the building the shortest way; false when it is there, or shut in. */
    private boolean getOut() {
        Cell here = worker.body.pose().cell();
        if (!box.contains(here)) {
            return false;
        }
        Optional<Cell> out = spaces.nearest(here, room -> Spaces.inside(room, box) ? Optional.empty()
                : spaces.cells(room).stream().filter(cell -> !box.contains(cell))
                        .min(Comparator.<Cell>comparingInt(cell -> Spaces.steps(cell, here)).thenComparing(Comparator.naturalOrder())));
        String id = worker.body.id();
        Optional<List<Cell>> way = out.flatMap(to -> longWay(new Air(world, (a, b) -> traffic.free(id, a, b)), to));
        way.ifPresent(this::leave);
        return way.isPresent();
    }

    private void endFocus(Worker w) {
        dirty.addAll(w.focus.overlay.keySet());
        dirty.addAll(restore.keySet());
        w.refill.addAll(0, w.focus.overlay.keySet());
        w.shelved.clear();
        w.focus = null;
    }

    private List<Cell> focusCells() {
        Focus focus = worker.focus;
        List<Cell> out = new ArrayList<>(focus.overlay.keySet());
        out.remove(focus.cell);
        out.add(focus.cell);
        out.removeIf(cell -> !pending.containsKey(cell));
        return out;
    }

    /**
     * A body with nothing to do leaves a cell for a while to one that works right beside it: a row in which each block holds the
     * next would else be built by one body after the other, each coming from far away.
     */
    private boolean leftToNearer(Cell cell) {
        Worker w = worker;
        if (w.stuck < 0) {
            return false;
        }
        double own = Hands.distance(ReachCheck.eye(w.body.pose()), cell);
        if (own <= CLOSE || crew.stream().noneMatch(o -> o != w && o.stuck < 0 && Hands.distance(ReachCheck.eye(o.body.pose()), cell) <= CLOSE)) {
            return false;
        }
        return ticks - leftSince.computeIfAbsent(cell, c -> ticks) < ASIDE;
    }

    /** Works one of the cells or flies to where one can be worked; false when none can be. */
    private boolean work(Collection<Cell> group) {
        Worker w = worker;
        Vec eye = ReachCheck.eye(w.body.pose());
        Cell here = w.body.pose().cell();
        if (look == null) {
            look = new Look();
        }
        boolean outside = look.before.open(here);
        List<Cell> open = new ArrayList<>();
        for (Cell cell : group) {
            if (pending.containsKey(cell) && !w.shelved.contains(cell) && !(outside && hopeless.contains(cell))
                    && (crew.size() == 1 || crew.stream().noneMatch(o -> o != w && o.has(cell)))) {
                open.add(cell);
            }
        }
        open.sort(Comparator.<Cell>comparingDouble(c -> Hands.distance(eye, c))
                .thenComparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z));
        List<Cell> ready = new ArrayList<>();
        int at = 0;
        for (; at < open.size(); at++) {
            Cell cell = open.get(at);
            boolean far = Hands.distance(eye, cell) > Hands.FAR;
            if (far && ready.size() >= NEAR) {
                break;
            }
            if (waitsFor(cell) != null || leftToNearer(cell)) {
                continue;
            }
            ready.add(cell);
            if (!far && !refusedAt(cell, here) && look.from(cell, eye, here)) {
                act(cell, here);
                moveOn(open, at);
                return true;
            }
        }
        if (ready.isEmpty()) {
            return false;
        }
        if (w.aim != null) {
            // Unless it is only that somebody hovers there now.
            if (!traffic.fills(w.body.id(), w.aim) && !traffic.hides(w.body.id(), eye, w.aim)) {
                refused.computeIfAbsent(w.aim, c -> new HashSet<>()).add(w.destination);
            } else if (++w.hindered >= HINDERED) {
                // Two bodies in each other's way would fly to and fro for good: this one gives way.
                w.hindered = 0;
                w.shelved.add(w.aim);
                ready.remove(w.aim);
            }
            w.aim = null;
            if (ready.isEmpty()) {
                return false;
            }
        }
        // A buried cell is not flown to: there is nothing to do there but dig, and that is for later.
        while (outside && w.focus == null && !hasStand(ready.get(0))) {
            Cell cell = ready.remove(0);
            if (!enclosed(cell) && look.shuts(todo(cell), cell)) {
                hopeless.addShutting(cell);
            } else {
                hopeless.add(cell);
            }
            if (ready.isEmpty()) {
                return at < open.size() && spent();
            }
            if (spent()) {
                return true; // the rest of them next tick
            }
        }
        String id = w.body.id();
        Air air = new Air(world, (from, to) -> traffic.free(id, from, to));
        if (approach(ready.get(0), air) || fly(ready.subList(0, Math.min(NEAR, ready.size())), air,
                wide && outside ? ROUND_CELLS : crew.size() > 1 ? CREW_CELLS : NEAR_CELLS)) {
            return true;
        }
        if (!outside) {
            for (; at < open.size(); at++) {
                if (waitsFor(open.get(at)) == null) {
                    ready.add(open.get(at));
                }
            }
            // Shut in: there is little to look through.
            if (fly(ready, air, FlyPath.MAX_CELLS)) {
                return true;
            }
            w.shelved.addAll(ready);
            return false;
        }
        for (int next = 0; next < ready.size() || at < open.size(); next++) {
            if (next > 0 && spent()) {
                return true; // the rest of them next tick
            }
            for (; next == ready.size() && at < open.size(); at++) {
                if (waitsFor(open.get(at)) == null) {
                    ready.add(open.get(at));
                }
            }
            if (next == ready.size()) {
                break;
            }
            Cell cell = ready.get(next);
            Optional<List<Cell>> path = wayTo(cell, air);
            if (path.isPresent()) {
                w.aim = cell;
                toWork(path.get());
                return true;
            }
            w.shelved.add(cell);
        }
        return false;
    }

    /** With little left to do where it is, a body sets out for what comes after that, and places the rest as it goes. */
    private void moveOn(List<Cell> group, int done) {
        Worker w = worker;
        if (w.act == null || w.act.step.kind() != Step.Kind.PLACE || w.focus != null || !w.refill.isEmpty() || w.body.busy() || spent()) {
            return;
        }
        Vec eye = ReachCheck.eye(w.body.pose());
        List<Cell> next = new ArrayList<>();
        int left = 0;
        for (int i = 0; i < group.size() && next.size() < NEAR; i++) {
            Cell cell = group.get(i);
            if (i == done || waitsFor(cell) != null) {
                continue;
            }
            if (Hands.distance(eye, cell) > Hands.FAR) {
                next.add(cell);
            } else if (i > done && ++left > LAST_FEW) {
                return;
            }
        }
        if (next.isEmpty()) {
            return;
        }
        if (look == null) {
            look = new Look();
        }
        String id = w.body.id();
        fly(next, new Air(world, (from, to) -> traffic.free(id, from, to)), wide ? ROUND_CELLS : CREW_CELLS);
    }

    /** The cells a body could work this one from as far as its reach goes, the nearest to the body first. */
    private List<Cell> standsFor(Cell cell) {
        Cell here = worker.body.pose().cell();
        int far = (int) Math.ceil(Hands.FAR);
        List<Cell> stands = new ArrayList<>();
        for (Cell stand : Box.of(cell.offset(-far, -far - 1, -far), cell.offset(far, far - 1, far))) {
            if (blocked.getOrDefault(stand, 0) < 2 && Hands.distance(ReachCheck.eyeAt(stand), cell) <= Hands.FAR) {
                stands.add(stand);
            }
        }
        stands.sort(Comparator.<Cell>comparingInt(s -> Math.abs(s.x() - here.x()) + Math.abs(s.y() - here.y())
                + Math.abs(s.z() - here.z())).thenComparingInt(Cell::y).thenComparingInt(Cell::x)
                .thenComparingInt(Cell::z));
        return stands;
    }

    /** Whether whole blocks are on every side of it, so that nobody can see into the cell. */
    private boolean enclosed(Cell cell) {
        for (Face face : Face.values()) {
            String beside = view.state(face.step(cell));
            if (beside != null && !table.fullCube(beside)) {
                return false;
            }
        }
        return true;
    }

    /** Whether the cell can be worked from anywhere in the open, whoever hovers there now. */
    private boolean hasStand(Cell cell) {
        if (enclosed(cell)) {
            budget--;
            return false;
        }
        if (look.shuts(todo(cell), cell)) {
            budget -= SHUT_CELLS;
            return false;
        }
        List<Cell> stands = standsFor(cell);
        budget -= stands.size() / 8; // a glance at each, not a search
        Cell here = worker.body.pose().cell();
        return stands.stream().anyMatch(s -> look.before.air().fits(s) && look.at(cell, s) && look.before.joined(here, s));
    }

    /** To a stand in the open from which the cell can be worked, the nearest first. */
    private Optional<List<Cell>> wayTo(Cell cell, Air air) {
        List<Cell> stands = standsFor(cell);
        budget -= stands.size() / 8; // a glance at each, not a search
        boolean taken = false;
        for (Cell stand : stands) {
            if (!look.before.air().fits(stand) || !look.at(cell, stand)
                    || !look.before.joined(worker.body.pose().cell(), stand)) {
                continue;
            }
            if (!air.fits(stand) || !inView(cell, stand)) {
                taken = true; // somebody hovers there or in the view: it is a stand all the same
            } else {
                FlyPath.Search search = FlyPath.search(air, Flyer.feet(worker.body), stand::equals,
                        c -> Math.abs(c.x() - stand.x()) + Math.abs(c.y() - stand.y()) + Math.abs(c.z() - stand.z()),
                        NEAR_BY);
                budget -= search.seen().size();
                return search.path().isPresent() || !search.capped() ? search.path() : longWay(air, stand);
            }
        }
        if (!taken && worker.focus == null) {
            hopeless.add(cell);
        }
        return Optional.empty();
    }

    private Optional<List<Cell>> longWay(Air air, Cell to) {
        Optional<List<Cell>> way = spaces.way(air, Flyer.feet(worker.body), to);
        budget -= way.map(List::size).orElse(NEAR_BY);
        return way;
    }

    /** From far away the body first comes near the cell; which stand to work it from is looked for there. */
    private boolean approach(Cell cell, Air air) {
        Box close = Box.of(cell, cell).grow(CLOSE);
        if (close.contains(worker.body.pose().cell())) {
            return false;
        }
        FlyPath.Search search = FlyPath.into(air, Flyer.feet(worker.body), close,
                stand -> blocked.getOrDefault(stand, 0) < 2, FAR_CELLS);
        budget -= search.seen().size();
        if (search.path().isEmpty()) {
            return false;
        }
        worker.aim = null;
        worker.heading = cell;
        toWork(search.path().get());
        return true;
    }

    /**
     * Whether no body that stays where it is hovers between a stand and the cell: the click would meet it, and the body
     * would fly there for nothing, again and again. One at work or on its way is gone by then.
     */
    private boolean inView(Cell cell, Cell stand) {
        return workers.size() == 1 || !traffic.hides(worker.body.id(), ReachCheck.eyeAt(stand), cell, other -> {
            Worker o = workers.get(other);
            boolean stays = o == null || !crew.contains(o) || o.idle();
            if (stays && o != null) {
                o.leave = true;
            }
            return stays;
        });
    }

    private boolean refusedAt(Cell cell, Cell stand) {
        return refused.getOrDefault(cell, Set.of()).contains(stand);
    }

    /** Looks at one moment of the world: what can be worked from where, without shutting anybody in. */
    private final class Look {
        final Hands hands = new Hands(world, fittings);
        final Spaces before = spaces;
        final Map<Cell, Spaces> after = new HashMap<>();
        final Map<Cell, Boolean> shuts = new HashMap<>();

        boolean from(Cell cell, Vec eye, Cell stand) {
            Step step = todo(cell);
            Optional<Cell> other = step.kind() == Step.Kind.PLACE ? Step.other(cell, step.what()) : Optional.empty();
            if (step.kind() == Step.Kind.PLACE) {
                if (ReachCheck.crowded(worker.body.pose(), cell)
                        || other.filter(o -> ReachCheck.crowded(worker.body.pose(), o)).isPresent()) {
                    return false;
                }
                String id = worker.body.id();
                if (traffic.fills(id, cell) || other.filter(o -> traffic.fills(id, o)).isPresent()) {
                    return false;
                }
            }
            return !lights.reaches(cell, stand) && nobodyIn(cell) && !traffic.hides(worker.body.id(), eye, cell)
                    && !(fittings.stands(cell, step) && taken(cell))
                    && hands.can(step, cell, eye) && leavesOut(step, cell, stand);
        }

        boolean at(Cell cell, Cell stand) {
            Step step = todo(cell);
            return !refusedAt(cell, stand) && !lights.reaches(cell, stand) && nobodyIn(cell) && hands.can(step, cell, stand)
                    && leavesOut(step, cell, stand);
        }

        /** Whether a body is where a stand would be, which is two blocks high. */
        private boolean taken(Cell cell) {
            return List.of(cell, cell.offset(0, 1, 0)).stream().anyMatch(c -> ReachCheck.crowded(worker.body.pose(), c)
                    || traffic.fills(worker.body.id(), c));
        }

        /** Whether nobody else would be in the fire or the portal that is lit there. */
        private boolean nobodyIn(Cell cell) {
            return crew.stream().noneMatch(o -> o != worker && lights.reaches(cell, o.body.pose().cell()));
        }

        private boolean leavesOut(Step step, Cell cell, Cell stand) {
            if (step.kind() != Step.Kind.PLACE) {
                return true;
            }
            Spaces then = then(step, cell);
            return then == before || (then.open(stand) || !before.open(stand)) && !shuts(step, cell);
        }

        /** The air once the block is there. */
        private Spaces then(Step step, Cell cell) {
            return after.computeIfAbsent(cell, c -> {
                Air air = new Air(world.with(Map.of(c, step.what())));
                return Spaces.divides(air, c) ? spaces.with(air, c) : before;
            });
        }

        /** Whether a place is still open to the outside once the block is there. */
        boolean leavesOpen(Cell cell, Cell place) {
            Spaces then = then(todo(cell), cell);
            return then == before || then.open(place) || !before.open(place);
        }

        /** The air with the block in it. */
        Air with(Cell cell) {
            Step step = todo(cell);
            Map<Cell, String> blocks = new HashMap<>(Map.of(cell, step.what()));
            Step.other(cell, step.what()).ifPresent(o -> blocks.put(o, step.what()));
            return new Air(world.with(blocks));
        }

        /** Whether the block would shut in another body, or work that is left, wherever it is placed from. */
        boolean shuts(Step step, Cell cell) {
            Spaces then = step.kind() == Step.Kind.PLACE ? then(step, cell) : before;
            if (then == before) {
                return false;
            }
            for (Worker o : workers.values()) {
                Cell there = o.body.pose().cell();
                if (o != worker && !then.open(there) && before.open(there)) {
                    o.leave |= o.idle();
                    return true;
                }
            }
            return !closing && worker.focus == null && worker.refill.isEmpty() && shuts.computeIfAbsent(cell, c -> closesOnWork(then, c));
        }

        /** Whether the block would close a space round it in which there is still something to do. */
        private boolean closesOnWork(Spaces then, Cell cell) {
            for (Cell at : Box.of(cell.offset(-1, -2, -1), cell.offset(1, 2, 1))) {
                if (before.air().fits(at) && then.air().fits(at) && before.open(at) && !then.open(at)
                        && then.hasWork(at, pending, cell)) {
                    return true;
                }
            }
            return false;
        }
    }

    private boolean fly(List<Cell> cells, Air air, int limit) {
        Cell[] found = new Cell[1];
        FlyPath.Search search = FlyPath.search(air, Flyer.feet(worker.body), stand -> {
            if (blocked.getOrDefault(stand, 0) >= 2) {
                return false;
            }
            Vec eye = ReachCheck.eyeAt(stand);
            for (Cell cell : cells) {
                if (Hands.distance(eye, cell) <= Hands.FAR && look.at(cell, stand) && inView(cell, stand)) {
                    found[0] = cell;
                    return true;
                }
            }
            return false;
        }, stand -> {
            Vec eye = ReachCheck.eyeAt(stand);
            double least = Double.MAX_VALUE;
            for (Cell cell : cells) {
                least = Math.min(least, Hands.left(eye, cell, Hands.FAR));
            }
            return least;
        }, limit);
        budget -= search.seen().size();
        if (search.path().isEmpty()) {
            return false;
        }
        worker.aim = found[0];
        toWork(vantage(search.path().get(), found[0], air));
        return true;
    }

    /**
     * The way led on to where a body has the most to do. The first place from which a cell can be worked is at the very end
     * of its reach: two blocks later it would have to move again.
     */
    private List<Cell> vantage(List<Cell> path, Cell aim, Air air) {
        Worker w = worker;
        if (w.focus != null || !w.refill.isEmpty() || pending.get(aim).kind() != Step.Kind.PLACE) {
            return path;
        }
        List<Cell> due = new ArrayList<>();
        for (Cell section : Spaces.around(aim)) {
            for (Cell cell : pending.section(section)) {
                if (cell.y() <= aim.y() + ABOVE && pending.get(cell).kind() == Step.Kind.PLACE && Spaces.steps(cell, aim) <= STOP_CELLS
                        && crew.stream().noneMatch(o -> o != w && o.has(cell))) {
                    due.add(cell);
                }
            }
        }
        Cell first = path.get(path.size() - 1);
        Cell best = first;
        double most = rate(first, first, due);
        for (Cell at : Box.of(first, first).grow(STOP_AROUND)) {
            double rate = rate(first, at, due);
            if (rate > most && air.fits(at) && blocked.getOrDefault(at, 0) < 2 && look.at(aim, at) && inView(aim, at)
                    && air.clear(Air.centre(first), Air.centre(at))) {
                most = rate;
                best = at;
            }
        }
        if (best.equals(first)) {
            return path;
        }
        List<Cell> out = new ArrayList<>(path);
        out.add(best);
        return out;
    }

    /** Blocks a tick from there, with the flight to it: those in reach that it looks down on. */
    private static double rate(Cell from, Cell at, List<Cell> due) {
        Vec eye = ReachCheck.eyeAt(at);
        int n = 0;
        for (Cell cell : due) {
            if (cell.y() + 1 < eye.y() && Hands.distance(eye, cell) <= SURE) {
                n++;
            }
        }
        double flight = Math.max(Math.hypot(at.x() - from.x(), at.z() - from.z()) / FlySpeed.LEVEL, Math.abs(at.y() - from.y()) / FlySpeed.CLIMB);
        return n / (n + flight + STOP_TICKS);
    }

    private void toWork(List<Cell> path) {
        worker.tally.flight();
        worker.homeward = false;
        worker.stuck = -1;
        checked = false;
        follow(path);
    }

    /** Off to where there is nothing to work. */
    private void leave(List<Cell> path) {
        worker.aim = null;
        worker.heading = null;
        follow(path);
    }

    private void follow(List<Cell> path) {
        worker.destination = path.get(path.size() - 1);
        worker.flyer.follow(path);
        worker.flying = true;
        advance();
    }

    private void advance() {
        Worker w = worker;
        String id = w.body.id();
        switch (w.flyer.tick(new Air(world, (from, to) -> traffic.free(id, from, to)), new Air(world))) {
            case FLYING -> {
                if (w.aim != null && !pending.containsKey(w.aim)) {
                    // Placed on the way there, by itself or by another: on to the next at once.
                    w.body.cancel();
                    traffic.hold(id, Flyer.feet(w.body));
                    w.flying = false;
                    w.aim = null;
                }
            }
            case ARRIVED -> w.flying = false;
            case BLOCKED -> {
                w.flying = false;
                w.aim = null;
                if (w.flyer.reason().equals(Flyer.TRAFFIC)) {
                    w.hinderedAt = ticks;
                    w.homeward = false;
                } else {
                    blocked.merge(w.destination, 1, Integer::sum);
                }
            }
        }
    }

    private void act(Cell cell, Cell stand) {
        worker.hindered = 0;
        worker.aim = null;
        worker.homeward = false;
        worker.stuck = -1;
        put(cell, stand);
    }

    /** One click, from where the body is. */
    private void put(Cell cell, Cell stand) {
        checked = false;
        worker.click = ticks + clickTicks;
        if (pushed.getOrDefault(cell, 0) >= MAX_PUSHES) {
            giveUp(cell, "piston_moves_it");
            return;
        }
        if (tries.merge(cell, 1, Integer::sum) > MAX_TRIES) {
            giveUp(cell, "will_not_stay");
            return;
        }
        Step step = todo(cell);
        String before = view.state(cell);
        Body body = worker.body;
        Optional<Cell> other = Step.other(cell, step.kind() == Step.Kind.PLACE ? step.what() : before);
        // it may work before the action is there to be noted
        clicked.add(cell);
        other.ifPresent(clicked::add);
        Action action = switch (step.kind()) {
            case BREAK -> body.breakBlock(cell);
            case USE -> body.useBlock(cell, step.what());
            case FILL -> fittings.work(body, cell, step);
            default -> body.placeBlock(cell, step.what(), fittings.item(cell, step));
        };
        clicked.clear();
        worker.act = new Act(cell, step, stand, action, before);
        spaces.changed(cell); // the others look at it in this very tick
        other.ifPresent(spaces::changed);
        see();
    }

    /** The step for a cell with the blocks round it: a double slab with only top slabs beside it starts with its top half. */
    private Step todo(Cell cell) {
        Step step = pending.get(cell);
        if (step.kind() != Step.Kind.PLACE) {
            return step;
        }
        BlockState half = BlockState.parse(step.what());
        if (!half.name().endsWith("_slab") || !"bottom".equals(half.property("type"))
                || !"double".equals(BlockState.parse(wanted(cell)).property("type"))
                || Detour.held(world, cell, step.what())) {
            return step;
        }
        String top = half.with("type", "top").toString();
        return Detour.held(world, cell, top) ? new Step(Step.Kind.PLACE, top) : step;
    }

    /**
     * How long a cell a body goes to now is left alone when that comes to nothing: longer each time while much is built
     * round it. One that is dug to over and over is undone by what is done for another, and would keep the crew for good.
     */
    private long rest(Cell cell) {
        int times = ahead.merge(cell, 1, Integer::sum);
        if (times > MAX_DIGS) {
            giveUp(cell, "undone_again");
        }
        return LET_GO_REST * (long) (pending.size() <= FEW ? 1 : Math.min(MAX_RESTS, times));
    }

    /** Why a cell cannot be worked yet wherever the body is; null when it can. */
    private String waitsFor(Cell cell) {
        Step step = todo(cell);
        if (step.kind() == Step.Kind.WAIT) {
            return lights.last(cell) ? "portal_not_open" : "other_half";
        }
        if (Step.strikes(step, view.state(cell))) {
            return lights.waitsFor(cell, pending.cells());
        }
        if (Step.throwsLever(step, wanted(cell)) && !quiet()) {
            return "others_first";
        }
        if (fittings.cart(cell, step) && (!quiet() || pending.cells().stream().anyMatch(this::beforeCarts))) {
            return "others_first";
        }
        String fitting = fittings.waitsFor(cell, step, pending, this::quiet);
        if (fitting != null) {
            return fitting;
        }
        String water = basins.waitsFor(cell, step, pending);
        if (water != null) {
            return water;
        }
        if (step.pours() && table.replaceable(view.state(cell))) {
            return Detour.held(world, cell, step.puts()) ? null : basins.mayFill(cell) ? Basins.FILLS : "nothing_beside";
        }
        if (step.kind() != Step.Kind.PLACE) {
            return null;
        }
        if (Machines.tnt(step.what())) {
            if (!quiet() || pending.cells().stream().anyMatch(c -> !Machines.tnt(pending.get(c).what()) && !lights.last(c))) {
                return "tnt_last";
            }
            if (Power.reaches(cell, view, table::fullCube)) {
                return "would_go_off";
            }
        } else if (tooEarly(cell, step)) {
            return LATCH;
        }
        BlockTable.Support support = table.support(step.what());
        Cell on = support == null ? null : support.cell(cell);
        if (on != null && !stands(on) || table.gravity(step.what()) && !stands(cell.offset(0, -1, 0))) {
            return "no_support";
        }
        Optional<Cell> other = Step.other(cell, step.what());
        if (other.isPresent()) {
            String there = view.state(other.get());
            if (there == null || !table.replaceable(there)) {
                return "occupied";
            }
        }
        if (!DoorHinge.possible(world, cell, step.what())) {
            return "hinge";
        }
        String have = view.state(cell);
        boolean second = have != null && !table.replaceable(have);
        return second || Detour.held(world, cell, step.what()) ? null : "nothing_beside";
    }

    private static final String LATCH = "latch";

    /**
     * A repeater that is to be locked, or its lock, would go in at the wrong time, or the power of a machine that is not complete;
     * with all else done it does not wait forever.
     */
    private boolean tooEarly(Cell cell, Step step) {
        if (!early(cell, step)) {
            latchSince.remove(cell);
            return false;
        }
        return !quiet() || machines.settling(cell) || ticks - latchSince.computeIfAbsent(cell, c -> ticks) < LATCH_WAIT;
    }

    /** Filler that stands there for a while sets nothing off. */
    private boolean early(Cell cell, Step step) {
        return !step.what().equals(Detour.FILLER) && (latches.early(cell) || rails.helper(cell) == null && rails.early(cell)
                || machines.early(cell) && !freed.contains(cell));
    }

    String focusOf(String id) {
        Worker w = workers.get(id);
        return (w.focus == null ? "-" : key(w.focus.cell) + " +" + w.focus.overlay) + " refill " + w.refill.size() + " aim " + w.aim + " heading " + w.heading
                + " at " + w.body.pose().cell() + " shelved " + w.shelved.size() + " stuck " + w.stuck + " rest " + (w.rest - ticks) + " plot " + w.plot
                + (w.leave ? " LEAVE" : "");
    }

    /** The cells that are left, what each waits for, and when it is dug or built up to again. */
    List<String> left() {
        return pending.cells().stream().sorted().map(cell -> key(cell) + " " + pending.get(cell).kind() + " " + pending.get(cell).what() + " " + waitsFor(cell)
                + (hopeless.contains(cell) ? " hopeless" : "") + " dig " + (digAgain.getOrDefault(cell, ticks) - ticks) + " chain "
                + (chainAgain.getOrDefault(cell, ticks) - ticks) + " tried " + ahead.getOrDefault(cell, 0)).toList();
    }

    /** How many of the cells that are left wait for what, and what is to be done with those that do not. */
    Map<String, Integer> waits() {
        Map<String, Integer> out = new TreeMap<>();
        for (Cell cell : pending.cells()) {
            String why = waitsFor(cell);
            Step step = pending.get(cell);
            out.merge(why != null ? why : (hopeless.contains(cell) ? "hopeless " : "ready ") + step.kind(), 1, Integer::sum);
        }
        return out;
    }

    /** Nothing is left to do but what comes last. */
    private boolean quiet() {
        if (quietAt != ticks || quietSize != pending.size()) {
            quietAt = ticks;
            quietSize = pending.size();
            quiet = allElseDone();
        }
        return quiet;
    }

    private boolean allElseDone() {
        // What is only open for a while, so as to get at one of them, does not count.
        Set<Cell> open = new HashSet<>();
        for (Worker w : workers.values()) {
            open.addAll(w.refill);
            if (w.focus != null) {
                open.addAll(w.focus.overlay.keySet());
            }
        }
        return pending.cells().stream().allMatch(cell -> open.contains(cell) || turnOf(cell) > 0);
    }

    private boolean beforeCarts(Cell cell) {
        Step step = pending.get(cell);
        return step.kind() != Step.Kind.FILL && !lights.last(cell) && !Machines.tnt(step.what());
    }

    /** What the cell comes after: 0 for nothing, 1 for the hoppers and levers once all is built, 2 for what is lit after those, and carts. */
    private int turnOf(Cell cell) {
        Step step = pending.get(cell);
        if (fittings.lives(step)) {
            return 3; // what is filled or lit at the end does not wait for these, but they for it
        }
        if (lights.last(cell) || fittings.cart(cell, step)) {
            return 2;
        }
        return fittings.last(cell, step) || step.kind() == Step.Kind.PLACE && (early(cell, step) || Machines.tnt(step.what())) || Step.throwsLever(step, wanted(cell)) ? 1 : 0;
    }

    private boolean stands(Cell cell) {
        String state = view.state(cell);
        Step step = pending.get(cell);
        // Filler goes again: only what it was put there for may rest on it.
        if (state != null && state.equals(Detour.FILLER)
                && workers.values().stream().anyMatch(w -> w != worker && w.has(cell))) {
            return false;
        }
        return state != null && !table.replaceable(state)
                && (step == null || step.kind() == Step.Kind.USE && !step.tills() || step.kind() == Step.Kind.FILL);
    }

    /**
     * What takes a dig or filler near where a body has just finished: it is there now. Left for the end, each was a flight
     * across the whole site.
     */
    private boolean workRound() {
        List<Cell> round = new ArrayList<>();
        boolean buried = false;
        for (Cell section : Spaces.around(worker.body.pose().cell())) {
            round.addAll(pending.section(section));
            buried |= hopeless.section(section).stream().anyMatch(this::mayDig);
        }
        return buried && digAhead() || chainAhead(round);
    }

    private boolean workAhead() {
        if (version == fruitless && ticks < lookAgain) {
            return false;
        }
        if (digAhead() || chainAhead(pending.cells()) || spent() && unseen()) {
            return true; // when there was no time to look at all of them, the rest comes next tick
        }
        fruitless = version;
        lookAgain = ticks + ASIDE;
        return false;
    }

    /** Whether there is a cell that may be dug or built up to and was not looked at. */
    private boolean unseen() {
        return hopeless.all().stream().anyMatch(this::mayDig)
                || pending.cells().stream().anyMatch(cell -> ticks >= chainAgain.getOrDefault(cell, 0L));
    }

    /** A cell to dig to, and where from. */
    private record Buried(Cell cell, Cell from) {
    }

    /**
     * Digs to a cell that nobody in the open can work, while others still build: more blocks only bury it deeper. False
     * when there is none, or when the cell is only left because somebody is in the way or a room would be closed.
     */
    private boolean digAhead() {
        do { // at least one, however long the look at the plots took: the next tick would come no further
            Optional<Buried> nearest = buried();
            if (nearest.isEmpty()) {
                return false;
            }
            Cell cell = nearest.get().cell;
            budget -= DIG_CELLS;
            ReachWorld finished = finished(cell);
            Cell from = new Air(finished).fits(nearest.get().from) ? nearest.get().from : mouth(finished, cell);
            Optional<Detour> way = dig(finished, from, cell)
                    .filter(dig -> !dig.cells().isEmpty() && crew.stream().noneMatch(o -> o != worker
                            && (dig.cells().keySet().stream().anyMatch(o::has) || dig.lost().stream().anyMatch(o::has))));
            if (way.isPresent()) {
                digAgain.put(cell, ticks + rest(cell));
                take(cell, way.get());
                return true;
            }
            digAgain.put(cell, ticks + DIG_AGAIN);
        } while (!spent());
        return false;
    }

    /** The buried cell that is the shortest flight away. */
    private Optional<Buried> buried() {
        List<Cell> cells = hopeless.all().stream().filter(this::mayDig).toList();
        if (cells.isEmpty()) {
            return Optional.empty(); // rather than look for one through all of a big site, tick after tick
        }
        Optional<Buried> near = nearAir();
        if (near.isPresent()) {
            return near;
        }
        // Deep in the ground: no air is beside it anywhere.
        Cell here = worker.body.pose().cell();
        return cells.stream()
                .min(Comparator.<Cell>comparingInt(cell -> Spaces.steps(cell, here)).thenComparing(Comparator.naturalOrder()))
                .map(cell -> new Buried(cell, Optional.ofNullable(spaces.nearestOpen(cell, DEEP)).orElse(here)));
    }

    private boolean mayDig(Cell cell) {
        return pending.containsKey(cell) && ticks >= digAgain.getOrDefault(cell, 0L) && waitsFor(cell) == null
                && crew.stream().noneMatch(o -> o != worker && o.has(cell));
    }

    private Optional<Buried> nearAir() {
        return spaces.nearest(worker.body.pose().cell(), room -> {
            List<Cell> cells = Spaces.round(room).stream().flatMap(s -> hopeless.section(s).stream())
                    .filter(this::mayDig).toList();
            if (cells.isEmpty()) {
                return Optional.empty();
            }
            List<Cell> air = spaces.cells(room);
            return cells.stream().map(cell -> new Buried(cell, air.stream().min(Comparator.<Cell>comparingInt(a -> Spaces.steps(a, cell))
                            .thenComparing(Comparator.naturalOrder())).orElseThrow()))
                    .min(Comparator.<Buried>comparingInt(b -> Spaces.steps(b.from, b.cell)).thenComparing(Buried::cell));
        });
    }

    /** Digs to what comes before its own cell and nobody in the open can work, such as filler inside a hollow spire. */
    private boolean digOn() {
        if (spent()) {
            return false;
        }
        for (Cell cell : focusCells()) {
            if (waitsFor(cell) != null || spaces.open(worker.body.pose().cell()) && hasStand(cell)
                    || !worker.focus.dug.add(cell)) {
                continue;
            }
            budget -= DIG_CELLS;
            Optional<Detour> way = dig(world.with(putBack()), cell).filter(dig -> !dig.cells().isEmpty()
                    && crew.stream().noneMatch(o -> o != worker && dig.cells().keySet().stream().anyMatch(o::has)));
            if (way.isPresent()) {
                take(worker.focus.cell, way.get());
                return true;
            }
        }
        return false;
    }

    /**
     * Puts filler up to the nearest blocks that hang free, such as the leaves of a tree, while others still build. False
     * when there are none, or when something beside them is still to come that they can be placed against.
     */
    private boolean chainAhead(Collection<Cell> among) {
        Cell here = worker.body.pose().cell();
        List<Cell> cells = new ArrayList<>();
        for (Cell cell : among) {
            if (ticks >= chainAgain.getOrDefault(cell, 0L)) {
                cells.add(cell);
            }
        }
        cells.sort(Comparator.<Cell>comparingInt(c -> Spaces.steps(c, here)).thenComparingInt(Cell::y).thenComparingInt(Cell::x)
                .thenComparingInt(Cell::z));
        boolean tried = false;
        for (Cell cell : cells) {
            if (tried && spent()) {
                return false;
            }
            tried = true;
            if (ticks < chainAgain.getOrDefault(cell, 0L)) {
                continue; // of a group looked at just now
            }
            if (!"nothing_beside".equals(waitsFor(cell))) {
                budget -= HANGING_CELLS / 4;
                chainAgain.put(cell, ticks + DIG_AGAIN);
                continue;
            }
            Set<Cell> group = alwaysFilled(cell) ? Set.of(cell) : hanging(cell);
            Cell lowest = group.stream().filter(c -> "nothing_beside".equals(waitsFor(c)))
                    .min(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z)).orElse(null);
            Optional<Detour> way = lowest == null
                    ? Optional.empty() : Detour.chain(world.with(putBack()), lowest, todo(lowest).puts());
            if (way.isPresent() && way.get().cells().keySet().stream()
                    .noneMatch(c -> crew.stream().anyMatch(o -> o != worker && o.has(c)))) {
                chainAgain.put(lowest, ticks + rest(lowest));
                take(lowest, way.get());
                return true;
            }
            chainAgain.put(cell, ticks + DIG_AGAIN);
            group.forEach(c -> chainAgain.put(c, ticks + DIG_AGAIN));
        }
        return false;
    }

    /** Whether no block that is still to come will hold it either, such as a pillar on its side over open air. */
    private boolean alwaysFilled(Cell cell) {
        budget -= HANGING_CELLS;
        Map<Cell, String> beside = new HashMap<>();
        for (Face face : Face.values()) {
            Step step = pending.get(face.step(cell));
            if (step != null && step.kind() == Step.Kind.PLACE) {
                beside.put(face.step(cell), step.what());
            }
        }
        return !Detour.held(world.with(beside), cell, todo(cell).puts());
    }

    /** The cells left that touch this one and each other, when none of them can be placed yet; else none. */
    private Set<Cell> hanging(Cell from) {
        Set<Cell> group = new LinkedHashSet<>(Set.of(from));
        Deque<Cell> open = new ArrayDeque<>(group);
        while (!open.isEmpty()) {
            Cell at = open.poll();
            budget -= HANGING_CELLS;
            if (waitsFor(at) == null || crew.stream().anyMatch(o -> o != worker && o.has(at))) {
                return Set.of();
            }
            for (Face face : Face.values()) {
                Cell next = face.step(at);
                if (pending.containsKey(next) && group.add(next)) {
                    open.add(next);
                }
            }
        }
        return group;
    }

    /** What the others have changed for a while, as it will be again: no way leads through what they opened. */
    private Map<Cell, String> putBack() {
        Map<Cell, String> out = new HashMap<>();
        for (Worker w : crew) {
            if (w != worker) {
                List<Cell> cells = new ArrayList<>(w.refill);
                if (w.focus != null) {
                    cells.addAll(w.focus.overlay.keySet());
                }
                for (Cell cell : cells) {
                    String state = targets.getOrDefault(cell, restore.get(cell));
                    if (state != null) {
                        out.put(cell, state);
                    }
                }
            }
        }
        return out;
    }

    /** The world near a cell with everything placed but the cell itself: the others go on building meanwhile. */
    private ReachWorld finished(Cell cell) {
        Map<Cell, String> out = putBack();
        Cell body = worker.body.pose().cell();
        for (Cell at : Box.of(cell, cell).grow(DIG_AROUND)) {
            Step step = pending.get(at);
            if (step != null && step.kind() == Step.Kind.PLACE && !at.equals(cell) && !at.equals(body)
                    && !at.equals(body.offset(0, 1, 0))) {
                out.putIfAbsent(at, step.what());
            }
        }
        out.remove(cell);
        return world.with(out);
    }

    /** Nothing can be worked as things are: opens a way to one cell, or says why not. */
    private void unstick() {
        budget = 0;
        List<Cell> cells = worker.focus != null ? focusCells() : new ArrayList<>(pending.cells());
        Vec eye = ReachCheck.eye(worker.body.pose());
        cells.sort(Comparator.<Cell>comparingDouble(c -> Hands.distance(eye, c)));
        Cell closed = null;
        for (Cell cell : cells) {
            if (crew.stream().anyMatch(o -> o != worker && o.has(cell))) {
                continue;
            }
            String waits = waitsFor(cell);
            if (waits != null && !waits.equals("nothing_beside")) {
                continue;
            }
            Aid aid = waits == null ? Aid.DIG : Aid.CHAIN;
            if (aided.computeIfAbsent(cell, c -> new EnumMap<>(Aid.class)).merge(aid, 1, Integer::sum) <= MAX_AIDS) {
                Optional<Detour> way = aid == Aid.CHAIN
                        ? Detour.chain(world.with(putBack()), cell, todo(cell).puts())
                        : dig(world.with(putBack()), cell);
                if (way.isPresent()) {
                    take(cell, way.get());
                    return;
                }
            }
            closed = closed == null ? cell : closed;
        }
        List<Cell> early = pending.cells().stream().filter(cell -> machines.early(cell) && LATCH.equals(waitsFor(cell))).toList();
        if (early.stream().anyMatch(machines::settling)) {
            worker.rest = ticks + 2;
            return;
        }
        if (!early.isEmpty()) {
            // The rest of the machine may rest on it, or be reached only from it.
            freed.addAll(machines.next(early));
            hopeless.clear();
            return;
        }
        if (worker.focus != null) {
            giveUp(worker.focus.cell, "unreachable");
        } else if (closed != null) {
            giveUp(closed, waitsFor(closed) == null ? "unreachable" : "nothing_beside");
        } else {
            // What comes last waits for all these, so it still has its turn after them.
            int first = pending.cells().stream().mapToInt(this::turnOf).min().orElse(0);
            for (Cell cell : List.copyOf(pending.cells())) {
                if (turnOf(cell) == first) {
                    giveUp(cell, waitsFor(cell));
                }
            }
        }
    }

    private Optional<Detour> dig(ReachWorld as, Cell cell) {
        return dig(as, mouth(as, cell), cell);
    }

    /** From there, or when that takes out what is hard to put back, from another side of the cell. */
    private Optional<Detour> dig(ReachWorld as, Cell from, Cell cell) {
        Optional<Detour> best = Detour.dig(as, from, cell, todo(cell), fittings);
        if (best.isPresent() && !best.get().dear() || !spaces.open(worker.body.pose().cell())) {
            return best;
        }
        for (Cell side : sides(as, cell)) {
            Optional<Detour> way = side.equals(from) ? Optional.empty() : Detour.dig(as, side, cell, todo(cell), fittings);
            if (way.isPresent() && (best.isEmpty() || way.get().cost() < best.get().cost())) {
                best = way;
            }
        }
        return best;
    }

    /** The nearest place in the open on each side of a cell. */
    private Collection<Cell> sides(ReachWorld as, Cell cell) {
        Air air = new Air(as);
        Map<Face, Cell> out = new EnumMap<>(Face.class);
        for (Cell at : Box.of(cell, cell).grow(MOUTH)) {
            int dx = at.x() - cell.x(), dy = at.y() - cell.y(), dz = at.z() - cell.z();
            int most = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
            if (most == 0) {
                continue;
            }
            Face side = Math.abs(dy) == most ? dy > 0 ? Face.UP : Face.DOWN : Math.abs(dx) == most ? dx > 0 ? Face.EAST : Face.WEST
                    : dz > 0 ? Face.SOUTH : Face.NORTH;
            Cell best = out.get(side);
            if ((best == null || Spaces.steps(at, cell) < Spaces.steps(best, cell)) && air.fits(at) && spaces.open(at)) {
                out.put(side, at);
            }
        }
        return out.values();
    }

    /**
     * Where to start digging to a cell: the nearest place that is open to the outside, wherever the body is now. Looking for
     * the way from the body took longer than the dig on a large site, and mostly found none. The body itself when it is
     * shut in, or when nothing near the cell is open.
     */
    private Cell mouth(ReachWorld as, Cell cell) {
        Cell here = worker.body.pose().cell();
        Air air = new Air(as);
        if (!spaces.open(here)) {
            return here;
        }
        Cell best = null;
        for (int far = 2; far <= MOUTH && best == null; far += 3) {
            List<Cell> near = new ArrayList<>();
            for (Cell at : Box.of(cell, cell).grow(far)) {
                near.add(at);
            }
            near.sort(Comparator.<Cell>comparingInt(c -> Math.abs(c.x() - cell.x()) + Math.abs(c.y() - cell.y())
                    + Math.abs(c.z() - cell.z())).thenComparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z));
            best = near.stream().filter(c -> air.fits(c) && spaces.open(c)).findFirst().orElse(null);
        }
        return best != null ? best : Optional.ofNullable(spaces.nearestOpen(cell, DEEP)).orElse(here);
    }

    private void take(Cell cell, Detour way) {
        if (worker.focus == null) {
            worker.focus = new Focus(cell);
            worker.plot = Layers.Plot.of(cell);
            worker.idle.remove(worker.plot);
        }
        Focus focus = worker.focus;
        worker.stuck = -1;
        LinkedHashMap<Cell, String> all = new LinkedHashMap<>(way.cells());
        way.cells().keySet().forEach(this::keep);
        way.cells().keySet().forEach(tries::remove); // it is taken out on purpose
        focus.overlay.forEach(all::putIfAbsent);
        focus.overlay.clear();
        // The order to put them back: filler is taken out again through the way that was dug, so that closes last.
        for (boolean dug : new boolean[] {false, true}) {
            all.forEach((c, state) -> {
                if (BlockState.isAir(state) == dug) {
                    focus.overlay.put(c, state);
                }
            });
        }
        way.lost().forEach(this::keep);
        buriedRound(focus);
        dirty.addAll(focus.overlay.keySet());
        worker.shelved.clear();
        focusCells().forEach(hopeless::remove);
        refresh();
    }

    private void keep(Cell cell) {
        if (!targets.containsKey(cell)) {
            restore.putIfAbsent(cell, view.state(cell));
        }
    }

    /** Back to where each body started, then one look over everything before the build is called done. */
    private void goHome() {
        // Before the long way home: what is found now is still near somebody.
        if (!checked) {
            checked = true;
            dirty.addAll(targets.keySet());
            dirty.addAll(restore.keySet());
            restedAt = ticks + RESTS;
            return;
        }
        if (!latches.none() && resets < MAX_RESETS) {
            if (ticks < restedAt) {
                return;
            }
            List<Cell> wrong = latches.wrong();
            if (!wrong.isEmpty()) {
                resetLatches(wrong);
                return;
            }
        }
        if (pulses() || streams()) {
            return;
        }
        if (!failed.isEmpty() && rounds < MAX_ROUNDS && !failed.keySet().equals(lastFailed)) {
            retry();
            return;
        }
        if (!worker.homeward) {
            flyHome();
            if (worker.flying) {
                return;
            }
            // Its home may be taken: it stays where it is, but not in the way of one still flying.
            worker.homeward |= crew.stream().noneMatch(w -> w.flying);
        }
        if (crew.stream().anyMatch(w -> !w.homeward || w.flying)) {
            return;
        }
        if (!unloaded.isEmpty()) {
            awaiting = awaiting < 0 ? ticks : awaiting;
            if (ticks - awaiting < LOAD_TICKS) {
                return;
            }
        }
        unloaded.all().forEach(cell -> failed.put(cell, "unloaded"));
        rails.amiss().forEach(cell -> failed.putIfAbsent(cell, "rail_lies_wrong"));
        if (failed.isEmpty()) {
            finish(JobStatus.DONE, null);
        } else {
            finish(JobStatus.FAILED, "cells_failed");
        }
    }

    /** Every bulb that is not as drawn, and every sticky piston that has not got hold of its blocks, gets one pulse; true while that goes on. */
    private boolean pulses() {
        List<Cell> spots = pulsed ? pulses.end() : pulses.begin();
        pulsed = true;
        if (spots.isEmpty()) {
            return false;
        }
        for (Cell spot : spots) {
            if (!targets.containsKey(spot)) {
                restore.putIfAbsent(spot, BlockState.AIR);
            }
            clearPulse(spot);
        }
        checked = false;
        closing = false;
        return true;
    }

    /** Water that stopped short of where it is drawn gets a block in its way, which comes out again; true while that goes on. */
    private boolean streams() {
        if (streams.waits(ticks)) {
            return true;
        }
        List<Cell> spots = new ArrayList<>(streams.end());
        spots.addAll(streams.begin());
        if (spots.isEmpty()) {
            return false;
        }
        spots.forEach(this::clearPulse);
        checked = false;
        closing = false;
        return true;
    }

    /** They come out and go in again in their order. What a machine pushed about meanwhile has its turn anew. */
    private void resetLatches(List<Cell> wrong) {
        resets++;
        reset.addAll(wrong);
        dirty.addAll(wrong);
        latchSince.clear();
        pushed.clear();
        rounds = 0;
        lastFailed = Set.of();
        checked = false;
        closing = false;
        version++;
    }

    /**
     * What could not be done while the crew was at work, often because somebody was in the way, is tried once more by itself.
     * When something else fails meanwhile, that has its turn too; the same failing twice is the end.
     */
    private void retry() {
        rounds++;
        lastFailed = Set.copyOf(failed.keySet());
        checked = false;
        closing = false;
        for (Cell cell : failed.keySet()) {
            tries.remove(cell);
            aided.remove(cell);
            ahead.remove(cell);
            digAgain.remove(cell);
            chainAgain.remove(cell);
            forgive(cell);
        }
        dirty.addAll(failed.keySet());
        failed.clear();
        blocked.clear();
        hopeless.clear();
        version++;
    }

    private void flyHome() {
        worker.homeward = worker.body.pose().cell().equals(worker.home);
        if (worker.homeward) {
            return;
        }
        String id = worker.body.id();
        Air air = new Air(world, (from, to) -> traffic.free(id, from, to));
        (wide ? spaces.way(air, Flyer.feet(worker.body), worker.home) : FlyPath.to(air, Flyer.feet(worker.body), worker.home))
                .ifPresent(path -> {
                    worker.homeward = true;
                    leave(path);
                });
    }
}
