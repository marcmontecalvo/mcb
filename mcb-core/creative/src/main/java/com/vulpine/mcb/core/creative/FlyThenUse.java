package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A creative body flies through open air to where it gets at a block, and does something to it there. It opens the wooden
 * doors, gates and hatches on its way and shuts each one behind it; it breaks nothing.
 */
public final class FlyThenUse implements Task {
    /** Cells a search looks at in a tick, and in all: the way into a tall building is long. */
    private static final int SLICE = 1_500, MOST = 150_000;
    /** Cells it looks at itself before it asks for the ways through the building. */
    private static final int NEAR = 20_000;
    /** Ways that turned out closed, and doors on one trip, before it gives up. */
    private static final int BLOCKED = 3, DOORS = 16;

    private enum Stage { SEARCHING, FLYING, OPENING, PASSING, SHUTTING, ACTING }

    private final Body body;
    private final Cell target;
    private final Supplier<ReachWorld> worlds;
    private final Function<Body, Action> act;
    private final Flyer flyer;
    /** Nobody ends a flight in these. */
    private Set<Cell> clear = Set.of();
    /** It only has to get over the target and see down into it, for what it lets fall there. */
    private boolean over;
    /** It has to get at what is on top of the target, too. */
    private boolean near;
    /** It only has to come so close; 0 when it has to get at the target. */
    private int within;
    /** The ways through a big building; null where nobody keeps them. */
    private Airways airways;
    /** It asks for those now. */
    private boolean asking;
    /** Some search ended before it had seen everything. */
    private boolean capped;
    /** What was read of the building before that is not good enough. */
    private long since = Long.MIN_VALUE;
    private Stage stage = Stage.SEARCHING;
    private FlyPath.Searching search;
    /** The search takes doors for open. */
    private boolean doors;
    private List<Cell> path = List.of();
    /** The door before which the flight stops, and the first cell of the path behind it. */
    private Cell door;
    private int behind;
    private int blocked, passed;
    private Action hand;
    private Status status = Status.RUNNING;
    private String reason = "";

    /** @param worlds the blocks as they are now, read anew each time */
    public FlyThenUse(Body body, Cell target, Supplier<ReachWorld> worlds, Function<Body, Action> act) {
        this.body = body;
        this.target = target;
        this.worlds = worlds;
        this.act = act;
        this.flyer = new Flyer(body);
    }

    /** It does not stand in {@code cells}, neither with its feet nor with its head: something moves there. */
    public FlyThenUse clearOf(Set<Cell> cells) {
        clear = cells;
        return this;
    }

    /** It goes over the target, which may be water, instead of to where it could click it. */
    public FlyThenUse over() {
        over = true;
        return this;
    }

    /** It goes close to the target's top, for something that stands or rides on it: that is not reached from as far as a block. */
    public FlyThenUse near() {
        near = true;
        return this;
    }

    /** It goes no nearer than it has to: anywhere within {@code blocks} of the target will do, seen or not. */
    public FlyThenUse within(int blocks) {
        within = blocks;
        return this;
    }

    /** Where the way is longer than it can look for by itself, it is found by these. */
    public FlyThenUse by(Airways airways) {
        this.airways = airways;
        return this;
    }

    @Override
    public Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        switch (stage) {
            case SEARCHING -> {
                if (asking) ask(tick);
                else search(tick);
            }
            case FLYING, PASSING -> fly();
            case OPENING, SHUTTING, ACTING -> hand();
        }
        return status;
    }

    private void search(long tick) {
        ReachWorld world = worlds.get();
        if (search == null) {
            // from the target to the body: a room that is closed is soon looked through, and the open air round it is not
            Air air = new Air(doors ? opened(world) : world);
            Set<Cell> here = Set.copyOf(FlyPath.starts(new Air(world), Flyer.feet(body)));
            Cell feet = Flyer.feet(body).cell();
            search = new FlyPath.Searching(air, stands(world, air), cell -> 0, here::contains,
                cell -> Math.max(0, Math.abs(cell.x() - feet.x()) + Math.abs(cell.y() - feet.y()) + Math.abs(cell.z() - feet.z()) - 3), airways == null ? MOST : NEAR);
        }
        FlyPath.Search found = search.on(SLICE);
        if (found == null) return;
        search = null;
        capped |= found.capped();
        if (found.path().isPresent()) {
            follow(found.path().get().reversed(), new Air(world));
        } else if (found.capped() && airways != null) {
            asking = true;
        } else {
            none(tick);
        }
    }

    private void ask(long tick) {
        if (!airways.known(doors, since, tick)) return;
        asking = false;
        ReachWorld world = worlds.get();
        Air air = new Air(doors ? opened(world) : world);
        var way = airways.way(doors, air, Flyer.feet(body), stands(world, air));
        if (way.isPresent()) follow(way.get(), new Air(world));
        else none(tick);
    }

    /** No way like that: then through doors, and then by the building as it is by now. */
    private void none(long tick) {
        if (!doors) {
            doors = true;
        } else if (!capped) {
            end("unreachable");
        } else if (airways == null) {
            end("too_far");
        } else if (since == Long.MIN_VALUE) {
            since = tick;
            again();
        } else {
            end("unreachable");
        }
    }

    /** Where a body can use the target from, other than in a doorway that has to be shut again. */
    private List<Cell> stands(ReachWorld world, Air air) {
        if (within > 0) {
            Goal.Near close = Goal.near(target, within, within);
            List<Cell> out = new ArrayList<>();
            for (Cell cell : Box.of(target, target).grow(within)) if (close.contains(cell) && air.fits(cell)) out.add(cell);
            return out;
        }
        if (over) {
            List<Cell> out = new ArrayList<>();
            for (Cell cell : Box.of(target.offset(-1, 1, -1), target.offset(1, 2, 1))) {
                if ((cell.x() == target.x() || cell.z() == target.z()) && air.fits(cell) && world.sees(ReachCheck.eyeAt(cell), new Vec(target.x() + .5, target.y() + .5, target.z() + .5))) out.add(cell);
            }
            return out;
        }
        ReachCheck check = new ReachCheck(world);
        List<Cell> out = new ArrayList<>();
        int far = (int) Math.ceil(ReachCheck.REACH) + 1;
        for (Cell cell : Box.of(target.offset(-far, -far - 2, -far), target.offset(far, far, far))) {
            if (shut(world.state(cell)) || shut(world.state(cell.offset(0, 1, 0)))) continue;
            if (clear.contains(cell) || clear.contains(cell.offset(0, 1, 0))) continue;
            Vec eye = ReachCheck.eyeAt(cell);
            if (Hands.distance(eye, target) <= ReachCheck.REACH + 1 && air.fits(cell) && gets(check, eye)) out.add(cell);
        }
        return out;
    }

    private boolean gets(ReachCheck check, Vec eye) {
        if (!near) return check.useFrom(eye, target).ok();
        return check.check(eye, new Goal.Reach(target.offset(0, 1, 0), Goal.Purpose.HANG, "up", Set.of()), Set.of()).ok();
    }

    /** As far as the first door that is shut, or all the way. */
    private void follow(List<Cell> way, Air air) {
        path = way;
        door = null;
        stage = Stage.FLYING;
        for (int i = 1; doors && i < way.size(); i++) {
            if (air.clear(Air.centre(way.get(i - 1)), Air.centre(way.get(i)))) continue;
            door = shut(air.world(), way.get(i - 1), way.get(i));
            if (door == null || ++passed > DOORS) {
                end("unreachable");
                return;
            }
            behind = i;
            way = way.subList(0, i);
        }
        flyer.follow(way);
    }

    private static Cell shut(ReachWorld world, Cell from, Cell to) {
        for (Cell feet : List.of(to, from)) {
            for (int dy = 0; dy <= 1; dy++) {
                Cell cell = feet.offset(0, dy, 0);
                if (shut(world.state(cell))) return cell;
            }
        }
        return null;
    }

    private void fly() {
        switch (flyer.tick(new Air(worlds.get()))) {
            case FLYING -> { }
            case BLOCKED -> {
                if (++blocked > BLOCKED) end(flyer.reason());
                else again();
            }
            case ARRIVED -> {
                if (stage == Stage.PASSING) shutBehind();
                else if (door != null) use(Stage.OPENING, door);
                else {
                    stage = Stage.ACTING;
                    hand = act.apply(body);
                    hand();
                }
            }
        }
    }

    private void use(Stage next, Cell cell) {
        stage = next;
        hand = body.useBlock(cell, null);
    }

    /** The door stays open when it cannot be got at from there. */
    private void shutBehind() {
        ReachWorld world = worlds.get();
        String state = world.state(door);
        boolean open = state != null && "true".equals(BlockState.property(state, "open"));
        if (open && new ReachCheck(world).useFrom(eye(), door).ok()) use(Stage.SHUTTING, door);
        else again();
    }

    private Vec eye() {
        return ReachCheck.eye(body.pose());
    }

    private void hand() {
        switch (hand.status()) {
            case RUNNING -> { }
            case FAILED -> end(hand.reason());
            case DONE -> {
                switch (stage) {
                    case OPENING -> {
                        stage = Stage.PASSING;
                        // out of the doorway, or the door would shut on the body
                        flyer.follow(path.subList(behind, Math.min(path.size(), behind + 2)));
                    }
                    case SHUTTING -> again();
                    default -> status = Status.DONE;
                }
            }
        }
    }

    /** From where it is now, first without any more doors. */
    private void again() {
        stage = Stage.SEARCHING;
        search = null;
        asking = false;
        doors = false;
        capped = false;
    }

    private static boolean shut(String state) {
        if (state == null || !"false".equals(BlockState.property(state, "open"))) return false;
        String name = BlockState.name(state);
        return !name.startsWith("minecraft:iron_") && (name.endsWith("_door") || name.endsWith("_fence_gate") || name.endsWith("_trapdoor"));
    }

    /** The same blocks with every door open that a hand opens. */
    static ReachWorld opened(ReachWorld world) {
        return new ReachWorld(cell -> {
            String state = world.state(cell);
            return shut(state) ? BlockState.parse(state).with("open", "true").toString() : state;
        }, world.shapes(), world.blocks());
    }

    @Override public String reason() { return reason; }

    /** What was done to the block, once the body got there; null before that. */
    public Action act() {
        return stage == Stage.ACTING ? hand : null;
    }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        body.cancel();
        end("cancelled");
    }

    private void end(String why) {
        status = Status.FAILED;
        reason = why;
    }
}
