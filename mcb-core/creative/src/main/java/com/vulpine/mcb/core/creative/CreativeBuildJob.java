package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.CellLists;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.DoorHinge;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.tend.Halves;
import com.vulpine.mcb.core.tend.HangingVines;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Builds a set of blocks with a creative body: what is in the way goes first, from the top down, then the blocks go in
 * from the bottom up. The body flies to where it can see the next cell and clicks. A cell with nothing beside it gets a
 * chain of filler to place it against, and one that is closed in gets a way dug to it; both are put back afterwards.
 * One body builds; another that joined takes over when it leaves.
 */
public final class CreativeBuildJob implements Job {
    public static final String KIND = "creative_build";

    private static final String SHELF = "minecraft:chiseled_bookshelf";
    /** The cells first looked at for the next stand, and how far that look goes. */
    private static final int NEAR = 24;
    private static final int NEAR_CELLS = 3_000;
    /** A body further than this from the next cell flies up to it before it looks for a stand. */
    private static final int CLOSE = 8;
    /** How many times one cell is worked before the build says it does not stay. */
    private static final int MAX_TRIES = 8;
    /** Changes this far outside the build can open a way to it. */
    private static final int AROUND = 6;
    /** The shape of what {@link #saved} gives. */
    private static final int SAVED = 1;

    private enum Aid { CHAIN, DIG }

    private static final class Worker {
        final Body body;
        final Cell home;
        boolean suspended;
        int placed;
        int broken;

        Worker(Body body, Cell home) {
            this.body = body;
            this.home = home;
        }
    }

    private record Act(Cell cell, Step step, Cell stand, Action action, String before) {
    }

    /** One stuck cell with the blocks changed for it until it is done. */
    private static final class Focus {
        final Cell cell;
        final LinkedHashMap<Cell, String> overlay = new LinkedHashMap<>();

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
    /** The books of each chiseled bookshelf. */
    private final Map<Cell, List<SlotItem>> books;
    /** The bookshelves a body has put their books in. */
    private final Set<Cell> stocked = new HashSet<>();
    private final Box box;
    private final Box near;

    private final Map<String, Worker> workers = new LinkedHashMap<>();
    /** Where bodies of an earlier run of the build started from, for those that join now. */
    private final Deque<Cell> homes = new ArrayDeque<>();
    private Worker worker;
    private Flyer flyer;

    private final Map<Cell, Step> pending = new HashMap<>();
    private final Set<Cell> dirty = new LinkedHashSet<>();
    private final Set<Cell> unloaded = new HashSet<>();
    private final Map<Cell, String> failed = new LinkedHashMap<>();
    /** Cells outside the build to put back as they were. */
    private final Map<Cell, String> restore = new LinkedHashMap<>();
    /** Changed for a while, in the order to put them back; only the first is worked. */
    private final List<Cell> refill = new ArrayList<>();
    private Focus focus;

    private final Set<Cell> shelved = new HashSet<>();
    private final Map<Cell, Set<Cell>> refused = new HashMap<>();
    private final Map<Cell, Set<String>> reasons = new HashMap<>();
    private final Map<Cell, Set<Aid>> aided = new HashMap<>();
    private final Map<Cell, Integer> tries = new HashMap<>();
    private final Map<Cell, Integer> blocked = new HashMap<>();
    private boolean changed;
    private final Lights lights;

    private Act act;
    private boolean flying;
    private Cell destination;
    private Cell aim;
    private boolean homeward;
    private int placed;
    private final int blocks;
    private long ticks;
    private long version;
    private JobStatus status = JobStatus.RUNNING;
    private String reason;

    public CreativeBuildJob(String id, WorldView view, BlockShapes shapes, BlockTable table,
            Map<Cell, String> targets, Map<Cell, List<SlotItem>> books) {
        this.id = id;
        this.view = view;
        this.shapes = shapes;
        this.table = table;
        this.world = new ReachWorld(view, shapes, table);
        this.targets = new LinkedHashMap<>(HangingVines.leaveOut(Halves.mend(targets)));
        this.books = new HashMap<>(books);
        this.lights = new Lights(this.targets, view);
        this.box = Box.around(this.targets.keySet());
        this.near = box.grow(AROUND);
        dirty.addAll(this.targets.keySet());
        this.blocks = (int) this.targets.values().stream().filter(state -> !BlockState.isAir(state)).count();
    }

    /**
     * How far the build is, but for what the world shows: the cells outside it to put back, the bookshelves whose
     * books are in, the fires that were lit (they may have gone out), where the bodies started from and the counts. It is about the build and names no body: another crew can go on with it ({@link #goOn}).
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
        out.put("stocked", CellLists.flat(stocked));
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
        stocked.addAll(CellLists.cells(progress.get("stocked"), "stocked"));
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
        out.put("shelved", shelved.size());
        out.put("restoring", restore.size());
        out.put("focus", focus == null ? null : key(focus.cell));
        Map<String, String> cells = new LinkedHashMap<>();
        failed.forEach((cell, why) -> cells.put(key(cell), why));
        out.put("failed", cells);
        out.put("reason", reason);
        out.put("stop", status == JobStatus.DONE ? "done" : reason);
        out.put("phase", status.terminal() ? "done" : "building");
        out.put("elapsed_ticks", ticks);
        progress(out);
        Map<String, Object> bodies = new LinkedHashMap<>();
        workers.forEach((bodyId, w) -> bodies.put(bodyId, Map.of("state", doing(w), "placed", w.placed,
                "broken", w.broken)));
        out.put("bodies", bodies);
        return out;
    }

    /** What is right so far: {@code done} of {@code total} blocks, and how many cells are not as they should be. */
    private void progress(Map<String, Object> out) {
        Set<Cell> open = new HashSet<>(dirty);
        open.addAll(pending.keySet());
        open.addAll(failed.keySet());
        open.addAll(unloaded);
        open.retainAll(targets.keySet());
        int wrong = 0;
        int blocksOpen = 0;
        for (Cell cell : open) {
            Step step = pending.get(cell);
            if (step != null && step.kind() == Step.Kind.BREAK) {
                wrong++;
            }
            if (!BlockState.isAir(targets.get(cell))) {
                blocksOpen++;
            }
        }
        long unknown = open.stream().filter(unloaded::contains).count();
        out.put("done", blocks - blocksOpen);
        out.put("total", blocks);
        out.put("counts", Map.of("correct", targets.size() - open.size(), "wrong", wrong, "unknown", (int) unknown,
                "missing", open.size() - wrong - (int) unknown));
    }

    private String doing(Worker w) {
        if (w.suspended) {
            return "suspended";
        }
        if (w != worker) {
            return "waiting";
        }
        return act != null ? act.step.kind().name().toLowerCase(Locale.ROOT) + " " + key(act.cell)
                : flying ? "flying to " + key(destination) : "looking";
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

    /** To be told of every block change in the world while the job runs. */
    public WorldChanges changes() {
        return (cell, before, after) -> {
            if (!near.contains(cell)) {
                return;
            }
            dirty.add(cell);
            changed = true;
            version++;
            lights.saw(cell, after);
            forgive(cell);
            for (Face face : Face.values()) {
                forgive(face.step(cell));
            }
        };
    }

    private void forgive(Cell cell) {
        shelved.remove(cell);
        refused.remove(cell);
        reasons.remove(cell);
    }

    @Override
    public void join(Body body) {
        if (!workers.containsKey(body.id())) {
            workers.put(body.id(), new Worker(body, homes.isEmpty() ? body.pose().cell() : homes.poll()));
        }
    }

    @Override
    public void leave(String bodyId) {
        Worker gone = workers.remove(bodyId);
        if (gone != null && gone == worker) {
            release();
        }
    }

    @Override
    public void suspend(String bodyId, String why) {
        Worker held = workers.get(bodyId);
        if (held != null) {
            held.suspended = true;
            if (held == worker) {
                release();
            }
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

    /** Lets go of the body: what it was doing is dropped, and looked at again by whoever is next. */
    private void release() {
        if (worker != null && (act != null || flying)) {
            worker.body.cancel();
        }
        if (act != null) {
            dirty.add(act.cell);
        }
        act = null;
        flying = false;
        aim = null;
        homeward = false;
        worker = null;
        shelved.clear();
        refused.clear();
        blocked.clear();
    }

    private void finish(JobStatus end, String why) {
        release();
        status = end;
        reason = why;
    }

    @Override
    public void tick(long now) {
        if (status.terminal()) {
            return;
        }
        ticks++;
        if (worker == null) {
            worker = workers.values().stream().filter(w -> !w.suspended).findFirst().orElse(null);
            if (worker == null) {
                return;
            }
            flyer = new Flyer(worker.body);
        }
        world = new ReachWorld(view, shapes, table);
        if (!worker.body.creative()) {
            finish(JobStatus.FAILED, "not_creative");
            return;
        }
        if (act != null) {
            if (act.action.status() == Action.Status.RUNNING) {
                return;
            }
            settle();
        }
        refresh();
        if (flying) {
            advance();
            if (flying) {
                return;
            }
        } else if (worker.body.busy()) {
            return;
        }
        choose();
    }

    private void settle() {
        Act done = act;
        act = null;
        dirty.add(done.cell);
        if (done.action.status() == Action.Status.DONE) {
            blocked.clear();
            if (done.step.kind() == Step.Kind.USE && !Step.strikes(done.step, done.before) && !done.before.equals(view.state(done.cell))) {
                tries.merge(done.cell, -1, Integer::sum); // a plant that grew, one more candle: getting there
            }
            if (done.step.kind() == Step.Kind.PLACE && targets.containsKey(done.cell)) {
                placed++;
            }
            if (done.step.kind() == Step.Kind.PLACE) {
                worker.placed++;
            } else if (done.step.kind() == Step.Kind.BREAK) {
                worker.broken++;
            } else if (done.step.kind() == Step.Kind.FILL) {
                stocked.add(done.cell);
            }
            return;
        }
        String why = String.valueOf(done.action.reason());
        refused.computeIfAbsent(done.cell, c -> new HashSet<>()).add(done.stand);
        if (!reasons.computeIfAbsent(done.cell, c -> new HashSet<>()).add(why)) {
            giveUp(done.cell, why);
        }
    }

    private void giveUp(Cell cell, String why) {
        failed.put(cell, why);
        pending.remove(cell);
    }

    private String wanted(Cell cell) {
        String want = focus == null ? null : focus.overlay.get(cell);
        if (want == null) {
            want = targets.get(cell);
        }
        return want != null ? want : restore.get(cell);
    }

    /** Works out again what is to be done with the cells that changed. */
    private void refresh() {
        for (Cell cell : dirty) {
            String want = wanted(cell);
            String have = view.state(cell);
            unloaded.remove(cell);
            pending.remove(cell);
            if (have != null && !have.startsWith(SHELF)) {
                stocked.remove(cell); // it comes back empty
            }
            if (want == null) {
                continue;
            }
            if (have == null) {
                unloaded.add(cell);
                continue;
            }
            Step step = lights.burnt(cell, want, have) ? new Step(Step.Kind.DONE, null) : Step.next(want, have, table);
            if (step.kind() == Step.Kind.DONE && lacksBooks(cell, want, have)) {
                step = new Step(Step.Kind.FILL, null);
            }
            switch (step.kind()) {
                case DONE -> {
                    failed.remove(cell);
                    if (focus == null) {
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
        dirty.clear();
    }

    /** Which book a slot holds is not seen from its state, so a shelf nobody filled is filled once whatever it shows. */
    private boolean lacksBooks(Cell cell, String want, String have) {
        List<SlotItem> slots = want.startsWith(SHELF) ? books.getOrDefault(cell, List.of()) : List.of();
        return !slots.isEmpty() && !(stocked.contains(cell) && slots.stream()
                .allMatch(s -> "true".equals(BlockState.property(have, "slot_" + s.slot() + "_occupied"))));
    }

    private void choose() {
        if (focus != null && !pending.containsKey(focus.cell)) {
            endFocus();
        }
        for (List<Cell> group : groups()) {
            if (work(group)) {
                return;
            }
        }
        if (focus == null && !refill.isEmpty()) {
            refill.clear();
            return;
        }
        if (changed && !shelved.isEmpty()) {
            changed = false;
            shelved.clear();
            return;
        }
        if (!pending.isEmpty()) {
            unstick();
            return;
        }
        goHome();
    }

    private void endFocus() {
        dirty.addAll(focus.overlay.keySet());
        dirty.addAll(restore.keySet());
        refill.addAll(0, focus.overlay.keySet());
        shelved.clear();
        focus = null;
        refresh();
    }

    /** The cells to work, the first group before the next. */
    private List<List<Cell>> groups() {
        if (focus != null) {
            return List.of(focusCells());
        }
        refill.removeIf(cell -> !pending.containsKey(cell));
        if (!refill.isEmpty()) {
            return List.of(List.of(refill.get(0)));
        }
        TreeMap<Integer, List<Cell>> layers = new TreeMap<>();
        pending.forEach((cell, step) -> {
            boolean first = step.kind() == Step.Kind.BREAK;
            int at = first ? -100_000 - cell.y() : lights.last(cell) ? Integer.MAX_VALUE : cell.y();
            layers.computeIfAbsent(at, y -> new ArrayList<>()).add(cell);
        });
        return new ArrayList<>(layers.values());
    }

    private List<Cell> focusCells() {
        List<Cell> out = new ArrayList<>(focus.overlay.keySet());
        out.removeIf(cell -> !pending.containsKey(cell) || cell.equals(focus.cell));
        out.add(focus.cell);
        return out;
    }

    /** Works one of the cells or flies to where one can be worked; false when none can be. */
    private boolean work(List<Cell> group) {
        Body body = worker.body;
        Vec eye = ReachCheck.eye(body.pose());
        Cell here = body.pose().cell();
        List<Cell> ready = new ArrayList<>();
        for (Cell cell : group) {
            if (!shelved.contains(cell) && waitsFor(cell) == null) {
                ready.add(cell);
            }
        }
        if (ready.isEmpty()) {
            return false;
        }
        ready.sort(Comparator.<Cell>comparingDouble(c -> Hands.distance(eye, c))
                .thenComparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z));
        Look look = new Look();
        for (Cell cell : ready) {
            if (Hands.distance(eye, cell) > Hands.FAR) {
                break;
            }
            if (!refusedAt(cell, here) && look.from(cell, eye, here)) {
                act(cell, here);
                return true;
            }
        }
        if (aim != null) {
            refused.computeIfAbsent(aim, c -> new HashSet<>()).add(destination);
            aim = null;
        }
        if (approach(ready.get(0), look.air)
                || fly(ready.subList(0, Math.min(NEAR, ready.size())), look, NEAR_CELLS)
                || fly(ready, look, FlyPath.MAX_CELLS)) {
            return true;
        }
        shelved.addAll(ready);
        return false;
    }

    /** From far away the body first comes near the cell; which stand to work it from is looked for there. */
    private boolean approach(Cell cell, Air air) {
        Box close = Box.of(cell, cell).grow(CLOSE);
        if (close.contains(worker.body.pose().cell())) {
            return false;
        }
        Optional<List<Cell>> path = FlyPath.into(air, Flyer.feet(worker.body), close,
                stand -> blocked.getOrDefault(stand, 0) < 2);
        path.ifPresent(this::follow);
        return path.isPresent();
    }

    private boolean refusedAt(Cell cell, Cell stand) {
        return refused.getOrDefault(cell, Set.of()).contains(stand);
    }

    /** Looks at one moment of the world: what can be worked from where, without shutting the body in. */
    private final class Look {
        final Air air = new Air(world);
        final Hands hands = new Hands(world, books);
        final Exits before = new Exits(air, box);
        final Map<Cell, Exits> after = new HashMap<>();

        boolean from(Cell cell, Vec eye, Cell stand) {
            Step step = todo(cell);
            if (step.kind() == Step.Kind.PLACE) {
                if (ReachCheck.crowded(worker.body.pose(), cell)
                        || Step.other(cell, step.what())
                                .filter(o -> ReachCheck.crowded(worker.body.pose(), o)).isPresent()) {
                    return false;
                }
            }
            return !lights.reaches(cell, stand) && hands.can(step, cell, eye) && leavesOut(step, cell, stand);
        }

        boolean at(Cell cell, Cell stand) {
            Step step = todo(cell);
            return !refusedAt(cell, stand) && !lights.reaches(cell, stand) && hands.can(step, cell, stand)
                    && leavesOut(step, cell, stand);
        }

        private boolean leavesOut(Step step, Cell cell, Cell stand) {
            if (step.kind() != Step.Kind.PLACE) {
                return true;
            }
            Exits then = after.computeIfAbsent(cell,
                    c -> new Exits(new Air(world.with(Map.of(c, step.what()))), box));
            return then.open(stand) || !before.open(stand);
        }
    }

    private boolean fly(List<Cell> cells, Look look, int limit) {
        Cell[] found = new Cell[1];
        FlyPath.Search search = FlyPath.search(look.air, Flyer.feet(worker.body), stand -> {
            if (blocked.getOrDefault(stand, 0) >= 2) {
                return false;
            }
            Vec eye = ReachCheck.eyeAt(stand);
            for (Cell cell : cells) {
                if (Hands.distance(eye, cell) <= Hands.FAR && look.at(cell, stand)) {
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
        if (search.path().isEmpty()) {
            return false;
        }
        aim = found[0];
        follow(search.path().get());
        return true;
    }

    private void follow(List<Cell> path) {
        destination = path.get(path.size() - 1);
        flyer.follow(path);
        flying = true;
        advance();
    }

    private void advance() {
        switch (flyer.tick(new Air(world))) {
            case FLYING -> { }
            case ARRIVED -> flying = false;
            case BLOCKED -> {
                flying = false;
                aim = null;
                blocked.merge(destination, 1, Integer::sum);
            }
        }
    }

    private void act(Cell cell, Cell stand) {
        aim = null;
        homeward = false;
        if (tries.merge(cell, 1, Integer::sum) > MAX_TRIES) {
            giveUp(cell, "will_not_stay");
            return;
        }
        Step step = todo(cell);
        String before = view.state(cell);
        Body body = worker.body;
        Action action = switch (step.kind()) {
            case BREAK -> body.breakBlock(cell);
            case USE -> body.useBlock(cell, step.what());
            case FILL -> body.fill(cell, books.get(cell));
            default -> body.placeBlock(cell, step.what());
        };
        act = new Act(cell, step, stand, action, before);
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

    /** Why a cell cannot be worked yet wherever the body is; null when it can. */
    private String waitsFor(Cell cell) {
        Step step = todo(cell);
        if (step.kind() == Step.Kind.WAIT) {
            return lights.last(cell) ? "portal_not_open" : "other_half";
        }
        if (Step.strikes(step, view.state(cell))) {
            return lights.waitsFor(cell, pending.keySet());
        }
        if (step.kind() != Step.Kind.PLACE) {
            return null;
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

    private boolean stands(Cell cell) {
        String state = view.state(cell);
        Step step = pending.get(cell);
        return state != null && !table.replaceable(state) && (step == null || step.kind() == Step.Kind.USE || step.kind() == Step.Kind.FILL);
    }

    /** Nothing can be worked as things are: opens a way to one cell, or says why not. */
    private void unstick() {
        List<Cell> cells = focus != null ? focusCells() : new ArrayList<>(pending.keySet());
        Vec eye = ReachCheck.eye(worker.body.pose());
        cells.sort(Comparator.<Cell>comparingDouble(c -> Hands.distance(eye, c)));
        Cell closed = null;
        for (Cell cell : cells) {
            String waits = waitsFor(cell);
            if (waits != null && !waits.equals("nothing_beside")) {
                continue;
            }
            Aid aid = waits == null ? Aid.DIG : Aid.CHAIN;
            if (aided.computeIfAbsent(cell, c -> new HashSet<>()).add(aid)) {
                Optional<Detour> way = aid == Aid.CHAIN
                        ? Detour.chain(world, cell, todo(cell).what())
                        : Detour.dig(world, worker.body.pose().cell(), cell, todo(cell), books);
                if (way.isPresent()) {
                    take(cell, way.get());
                    return;
                }
            }
            closed = closed == null ? cell : closed;
        }
        if (focus != null) {
            giveUp(focus.cell, "unreachable");
        } else if (closed != null) {
            giveUp(closed, waitsFor(closed) == null ? "unreachable" : "nothing_beside");
        } else {
            // What is lit last waits for all these, so it still has its turn after them.
            boolean others = pending.keySet().stream().anyMatch(cell -> !lights.last(cell));
            for (Cell cell : List.copyOf(pending.keySet())) {
                if (others && lights.last(cell)) {
                    continue;
                }
                giveUp(cell, waitsFor(cell));
            }
        }
    }

    private void take(Cell cell, Detour way) {
        if (focus == null) {
            focus = new Focus(cell);
        }
        LinkedHashMap<Cell, String> all = new LinkedHashMap<>(way.cells());
        way.cells().keySet().forEach(this::keep);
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
        dirty.addAll(focus.overlay.keySet());
        shelved.clear();
        refresh();
    }

    private void keep(Cell cell) {
        if (!targets.containsKey(cell)) {
            restore.putIfAbsent(cell, view.state(cell));
        }
    }

    /** Back to where the body started, then one look over everything before the build is called done. */
    private void goHome() {
        if (!homeward) {
            homeward = true;
            Cell home = worker.home;
            Optional<List<Cell>> path = worker.body.pose().cell().equals(home)
                    ? Optional.empty()
                    : FlyPath.to(new Air(world), Flyer.feet(worker.body), home);
            if (path.isPresent()) {
                follow(path.get());
                return;
            }
        }
        dirty.addAll(targets.keySet());
        dirty.addAll(restore.keySet());
        refresh();
        if (!pending.isEmpty()) {
            homeward = false;
            return;
        }
        unloaded.forEach(cell -> failed.put(cell, "unloaded"));
        if (failed.isEmpty()) {
            finish(JobStatus.DONE, null);
        } else {
            finish(JobStatus.FAILED, "cells_failed");
        }
    }
}
