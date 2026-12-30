package com.vulpine.mcb.core.build.herd;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.supply.Fetch;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * One body's errand in a pen, one step after the other. However it ends, the body goes out and shuts the gates behind it
 * that the build has shut: whoever is in the pen already stays there.
 */
abstract class PenWork implements Task {
    /** From where a body reaches an animal: three blocks from the eye to its box. */
    static final double TOUCH = 2.4;
    /** Where its eyes are, of its height. */
    private static final double EYES = .85;
    /** It got out again past the body: that one may be fetched once more. */
    static final String SLIPPED_OUT = "slipped_out";
    /** Uses of an item on one animal; each takes a tick, and one bone in three tames. */
    private static final int MOST_GIVEN = 40;
    /** The longest errand: five minutes. It is told as {@code took_too_long}. */
    private static final long LONGEST = 6000;

    /** One step: called every tick until it says it is over. */
    interface Step {
        boolean over(long tick);
    }

    final Yard yard;
    final Body body;
    final Pen pen;
    final Animal want;
    private Action act;
    private Fetch fetch;
    private Step step;
    private long since = -1;
    private long began = -1;
    private boolean leaving;
    private int given;
    private boolean worked;
    private Status status = Status.RUNNING;
    private String reason = "";

    PenWork(Yard yard, Body body, Pen pen, Animal want) {
        this.yard = yard;
        this.body = body;
        this.pen = pen;
        this.want = want;
    }

    /** The first step. */
    abstract Step first();

    /** With the body out and the gates shut the animal is in the pen still. */
    abstract boolean stays();

    /** What the errand was for has come about, and the body is out of the pen. */
    abstract void succeeded();

    @Override
    public final Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        if (began < 0) {
            began = tick;
            then(first());
        }
        if (tick - began > LONGEST && !leaving) leave("took_too_long");
        // a step that is over names the next one: several may pass in one tick
        for (int i = 0; i < 8 && status == Status.RUNNING; i++) {
            Step now = step;
            if (since < 0) since = tick;
            if (!now.over(tick) && step == now) break;
            if (step == now) throw new IllegalStateException("a step ended without a next one");
        }
        return status;
    }

    final boolean running() {
        return status == Status.RUNNING;
    }

    final void then(Step next) {
        step = next;
        since = -1;
        act = null;
    }

    /** Ticks since the step began. */
    final long waited(long tick) {
        return since < 0 ? 0 : tick - since;
    }

    // ---- what a step is made of

    /** The step's one action: started when there is none, and its outcome once it has settled; null while it runs. */
    final Action once(Supplier<Action> start) {
        if (act == null) act = start.get();
        return act.status() == Action.Status.RUNNING ? null : act;
    }

    /** The step has not started an action yet. */
    final boolean fresh() {
        return act == null;
    }

    final boolean acting() {
        return act != null && act.status() == Action.Status.RUNNING;
    }

    /** Lets the step start another action. */
    final void again() {
        if (acting()) body.cancel();
        act = null;
    }

    /** The items are in the pack, from the crew's chests or crafted out of what is in them; null while the body is on it. */
    final Boolean fetched(Map<String, Integer> want, long tick) {
        if (want.entrySet().stream().allMatch(e -> body.inventory().count(e.getKey()) >= e.getValue())) {
            fetch = null;
            return true;
        }
        if (fetch == null) fetch = yard.ledger().fetch(body, want);
        if (fetch.tick(tick) == Status.RUNNING) return null;
        fetch = null;
        return want.entrySet().stream().allMatch(e -> body.inventory().count(e.getKey()) >= e.getValue());
    }

    final double distance(Entity e) {
        Pose p = body.pose();
        double dx = e.x() - p.x(), dy = e.y() - p.y(), dz = e.z() - p.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Goes up to an animal that may walk on meanwhile, and then does {@code next}; {@code gone} when it cannot. */
    final Step upTo(Supplier<Entity> animal, Supplier<Step> next) {
        int[] goes = {0};
        return tick -> {
            Entity e = animal.get();
            if (e == null) return leave("animal_gone");
            if (distance(e) <= TOUCH && sees(e)) {
                again();
                then(next.get());
                return true;
            }
            Action walk = once(() -> body.goTo(beside(e), yard.rules().apply(tick)));
            if (walk == null) return false;
            again();
            if (++goes[0] <= 12) return false;
            return leave(walk.status() == Action.Status.FAILED ? walk.reason() : "out_of_reach");
        };
    }

    /** Uses {@link Animal#item} on it until that has done its work or is used up, and then does {@code next}. */
    final Step treat(Supplier<Entity> animal, Supplier<Step> next) {
        return tick -> {
            Entity e = animal.get();
            if (e == null) return leave("animal_gone");
            if (!want.treat(e) || body.inventory().count(want.item()) == 0 || given > MOST_GIVEN) {
                then(next.get());
                return true;
            }
            if (distance(e) > TOUCH || !sees(e)) {
                then(upTo(animal, () -> treat(animal, next)));
                return true;
            }
            if (once(() -> body.useEntity(e.uuid(), want.item())) == null) return false;
            given++;
            again();
            return false;
        };
    }

    private boolean sees(Entity e) {
        return yard.reach().get().sees(ReachCheck.eye(body.pose()), new Vec(e.x(), e.y() + e.height() * EYES, e.z()));
    }

    /**
     * Next to it, where it is within reach and in sight wherever in the cell the body stops: not behind a wall or a fence it
     * would have to be worked through, and inside the pen for one that is in it.
     */
    private Goal beside(Entity e) {
        ReachWorld world = yard.reach().get();
        boolean within = pen.holds(e.cell());
        Vec head = new Vec(e.x(), e.y() + e.height() * EYES, e.z());
        Set<Cell> stands = new TreeSet<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    Cell c = e.cell().offset(dx, dy, dz);
                    double x = c.x() + .5, z = c.z() + .5;
                    if (Math.hypot(Math.hypot(x - e.x(), z - e.z()), c.y() - e.y()) > TOUCH - .5 || within != pen.holds(c) || !world.standable(c)) continue;
                    if (world.sees(ReachCheck.eyeAt(c), head)) stands.add(c);
                }
            }
        }
        return stands.isEmpty() ? Goal.near(e.cell(), 2, 2) : Goal.standOn(stands);
    }

    /** Something else than food goes into the hand: they all come to the gate for it, and out as the body goes in. True once it is so. */
    final boolean foodAway() {
        Map<String, Integer> has = body.inventory().counts();
        Optional<String> other = has.keySet().stream().filter(i -> !want.feed().contains(i)).findFirst();
        return other.isEmpty() || has.keySet().stream().noneMatch(want.feed()::contains) || once(() -> body.equip(other.get())) != null;
    }

    // ---- the way out

    /** The errand is done, or failed for {@code why}: out of the pen, and its gates shut. */
    boolean leave(String why) {
        again();
        if (fetch != null) fetch.cancel();
        fetch = null;
        if (why.isEmpty()) worked = true;
        else reason = why;
        leaving = true;
        then(this::putFoodAway);
        return true;
    }

    /** With food in the hand they would all follow the body out. */
    private boolean putFoodAway(long tick) {
        if (!foodAway()) return false;
        then(this::out);
        return true;
    }

    /** The gates that stand open and are drawn shut. */
    final Set<Cell> open() {
        Set<Cell> out = new TreeSet<>();
        for (Cell gate : pen.gates()) {
            String want = yard.target().apply(gate), now = yard.reach().get().state(gate);
            if (want != null && now != null && "false".equals(BlockState.property(want, "open")) && "true".equals(BlockState.property(now, "open"))) out.add(gate);
        }
        return out;
    }

    private boolean out(long tick) {
        Set<Cell> open = open();
        if (open.isEmpty()) return end();
        if (pen.holds(body.pose().cell()) || open.contains(body.pose().cell())) {
            Set<Cell> outside = new TreeSet<>();
            for (Cell gate : open) {
                for (Face f : Face.values()) {
                    Cell beside = f.step(gate);
                    if (f.horizontal() && !pen.holds(beside) && yard.reach().get().standable(beside)) outside.add(beside);
                }
            }
            if (!outside.isEmpty()) {
                Action walk = once(() -> body.goTo(Goal.standOn(outside), yard.rules().apply(tick)));
                if (walk == null) return false;
            }
        }
        then(this::shut);
        return true;
    }

    private boolean shut(long tick) {
        Set<Cell> open = open();
        if (open.isEmpty() || waited(tick) > 100) return end();
        Cell gate = open.iterator().next();
        if (once(() -> body.useBlock(gate, null)) != null) again();
        return false;
    }

    private boolean end() {
        if (worked && !stays()) {
            worked = false;
            reason = SLIPPED_OUT;
        }
        if (worked) succeeded();
        status = worked ? Status.DONE : Status.FAILED;
        then(t -> false);
        return true;
    }

    @Override
    public final String reason() {
        return status == Status.FAILED ? reason : "";
    }

    @Override
    public final void cancel() {
        if (status != Status.RUNNING) return;
        again();
        if (fetch != null) fetch.cancel();
        // what came about before the body was called away stays so
        if (worked) succeeded();
        status = worked ? Status.DONE : Status.FAILED;
        reason = "cancelled";
    }
}
