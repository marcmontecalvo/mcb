package com.vulpine.mcb.core.build.herd;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Livestock;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.reach.WideWay;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.Entity;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Brings one animal home as a player does: on a lead, or behind food it likes in the hand. The body waits for one that falls
 * behind, stands in the pen until it is in too, takes the lead off and gives it what the build has on it (a sheep's dye).
 */
final class BringAnimal extends PenWork {
    /** A lead snaps at 12 blocks and pulls from 6; an animal follows food for 10. */
    private static final double BEHIND = 6, CAUGHT_UP = 3.5;
    /** How far past the gate the body stands: it still reaches the gate, and an animal stops two blocks from it. */
    private static final double DEEP = 3.8;
    /** Close enough behind the body to follow it through a gate in one go, and how often it is fetched there again. */
    private static final double AT_HEEL = 3.2;
    private static final int ENTRIES = 4;
    /** How long the body may take to get back to one it gives up, for the lead. */
    private static final int UNTIE = 300;
    /** How far into a pen it is taken, and how long that may take. */
    private static final int DEEPEST = 8, FAR_END = 100;
    /** How long it may take to catch up, and how often it may fall behind. */
    private static final int WAIT = 160, STOPS = 40, BACK = 4;
    /** How far ahead of it the body goes at a time, so that it comes the same way, and how often. */
    private static final int LEG = 5, LEGS = 60;

    private final Livestock stock;
    private final String tool;
    private final Map<String, Integer> take = new LinkedHashMap<>();
    private Entity animal;
    private int stops, back, caught, entries, legs;
    private Cell leg;
    private boolean gateOpened;

    /** @param tool {@link Animal#LEAD}, or the food it follows; the crew has it, and what is used on the animal when {@code treat} */
    BringAnimal(Yard yard, Body body, Pen pen, Livestock stock, Animal want, Entity animal, String tool, int treat) {
        super(yard, body, pen, want);
        this.stock = stock;
        this.animal = animal;
        this.tool = tool;
        take.put(tool, 1);
        if (treat > 0) take.put(want.item(), treat);
    }

    /** Which living one it is after. */
    String uuid() {
        return animal.uuid();
    }

    private boolean leads() {
        return tool.equals(Animal.LEAD);
    }

    /** The animal as it is now; null when it is gone. */
    private Entity seen() {
        Optional<Entity> now = yard.now(animal);
        now.ifPresent(e -> animal = e);
        return now.orElse(null);
    }

    @Override
    Step first() {
        return tick -> {
            Boolean got = fetched(take, tick);
            if (got == null) return false;
            if (!got) return leave("missing_item");
            then(upTo(this::seen, () -> this::take));
            return true;
        };
    }

    /** The lead goes on, or the food into the hand. */
    private boolean take(long tick) {
        Action done = once(() -> leads() ? body.useEntity(animal.uuid(), tool) : body.equip(tool));
        if (done == null) return false;
        if (done.status() == Action.Status.DONE) {
            then(this::home);
            return true;
        }
        if (++caught >= 5) return leave(done.reason());
        then(upTo(this::seen, () -> this::take));
        return true;
    }

    private boolean lost(Entity e) {
        return leads() && !e.has(Entity.LEASHED);
    }

    private boolean home(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        if (lost(e) && waited(tick) > 2) return catchAgain();
        // inside, the body goes on to where it can work the gate, which it has shut behind it
        if (acting() && distance(e) > BEHIND && !pen.holds(body.pose().cell())) {
            again();
            if (++stops > STOPS) return leave("does_not_follow");
            then(this::waitForIt);
            return true;
        }
        Set<Cell> front = gateOpened || pen.holds(body.pose().cell()) ? Set.of() : front(e);
        if (!front.isEmpty()) {
            if (fresh()) leg = leg(e, front);
            if (leg != null) {
                Action walk = once(() -> body.goTo(Goal.standOn(Set.of(leg)), yard.rules().apply(tick)));
                if (walk == null) return false;
                if (walk.status() == Action.Status.FAILED) return leave(walk.reason());
                if (++legs > LEGS) return leave("does_not_follow");
                then(this::waitForIt);
                return true;
            }
            Action walk = once(() -> body.goTo(Goal.standOn(front), yard.rules().apply(tick)));
            if (walk == null) return false;
            if (walk.status() == Action.Status.FAILED) return leave(walk.reason());
            then(this::atTheGate);
            return true;
        }
        Optional<Cell> inside = inside(e);
        if (inside.isEmpty()) return leave("no_room");
        Action walk = once(() -> body.goTo(Goal.standOn(inside.get()), yard.rules().apply(tick)));
        if (walk == null) return false;
        if (walk.status() == Action.Status.FAILED) return leave(walk.reason());
        then(this::comesIn);
        return true;
    }

    /**
     * It is led by a way that is its own, a few blocks at a time: one does not fit through every gap a body takes, and what is led in at one gate of another
     * pen stays behind there when the body leaves by the next (farm in the simulator, January 1). Null for the last bit, or without a way.
     */
    private Cell leg(Entity e, Set<Cell> front) {
        List<Cell> way = WideWay.path(yard.reach().get(), e.cell(), front, e.width() > 1);
        return way.size() <= LEG ? null : way.get(LEG - 1);
    }

    /** Far enough past the gate that the animal has room, and near enough to work the gate from there. */
    private Optional<Cell> inside(Entity e) {
        List<Cell> stands = pen.cells().stream().filter(yard.reach().get()::standable).toList();
        Optional<Cell> gate = gate(e);
        if (gate.isEmpty()) return stands.stream().findFirst();
        // straight behind the gate: an animal takes a body two blocks off for near enough, a wall between them or not
        return stands.stream().min(Comparator.comparingDouble(c -> Math.abs(Math.sqrt(c.distanceSquared(gate.get())) - DEEP)
            + Math.min(Math.abs(c.x() - gate.get().x()), Math.abs(c.z() - gate.get().z()))));
    }

    /** Right before the gate, outside: there the body waits until the animal is at its heels. */
    private Set<Cell> front(Entity e) {
        Set<Cell> out = new TreeSet<>();
        Optional<Cell> gate = gate(e);
        if (gate.isEmpty()) return out;
        for (Face f : Face.values()) {
            Cell beside = f.step(gate.get());
            if (f.horizontal() && !pen.holds(beside) && yard.reach().get().standable(beside)) out.add(beside);
        }
        return out;
    }

    /** With the animal close by, the gate is opened by hand: one that is opened walking through is shut again behind the body. */
    private boolean atTheGate(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        if (lost(e)) return catchAgain();
        if (distance(e) > AT_HEEL && waited(tick) < WAIT) return false;
        Optional<Cell> gate = shutGate(e);
        if (gate.isPresent() && waited(tick) < 2 * WAIT) {
            if (once(() -> body.useBlock(gate.get(), null)) != null) again();
            return false;
        }
        gateOpened = true;
        then(this::home);
        return true;
    }

    /** The gate it is to come in by: the one nearest to where it stands. */
    private Optional<Cell> gate(Entity e) {
        return pen.gates().stream().min(Comparator.comparingLong(c -> c.distanceSquared(e.cell())));
    }

    private boolean waitForIt(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        if (lost(e)) return catchAgain();
        if (distance(e) <= CAUGHT_UP || waited(tick) >= WAIT / 4 && distance(e) <= BEHIND) {
            then(this::home);
            return true;
        }
        if (waited(tick) < WAIT) return false;
        if (++back > BACK) return leave("does_not_follow");
        then(upTo(this::seen, () -> this::home)); // something is in its way: from where it stands it finds another
        return true;
    }

    /** The lead came off on the way: it lies there, and the crew may have another. */
    private boolean catchAgain() {
        again();
        if (++caught >= 5) return leave("lead_snaps");
        then(tick -> {
            pickUp(tick);
            if (acting() && waited(tick) < 100) return false;
            again();
            if (body.inventory().count(tool) == 0) return waited(tick) >= 40 && leave("missing_item");
            then(upTo(this::seen, () -> this::take));
            return true;
        });
        return true;
    }

    private boolean comesIn(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        if (lost(e)) return catchAgain();
        if (pen.holds(e.cell())) {
            then(this::shutIn);
            return true;
        }
        // the body shut the gate behind it as it came in, as it always does
        Optional<Cell> gate = shutGate(e);
        if (gate.isPresent()) {
            if (once(() -> body.useBlock(gate.get(), null)) != null) again();
        }
        if (waited(tick) < WAIT) return false;
        // it stands at the fence beside the gate: out again, and in with it at the heels
        if (++entries >= ENTRIES || gate(e).isEmpty()) return leave("does_not_come_in");
        again();
        then(this::backOut);
        return true;
    }

    private boolean backOut(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        Action walk = once(() -> body.goTo(Goal.standOn(front(e)), yard.rules().apply(tick)));
        if (walk == null) return false;
        if (walk.status() == Action.Status.FAILED) return leave(walk.reason());
        gateOpened = false;
        then(this::atTheGate);
        return true;
    }

    /** The lead comes off first and is picked up: it is for the next animal, which may come more readily. */
    @Override
    boolean leave(String why) {
        Entity e = seen();
        if (why.isEmpty() || givingUp || !leads() || e == null || lost(e)) return super.leave(why);
        givingUp = true;
        again();
        then(tick -> {
            Entity now = seen();
            if (now != null && !lost(now) && waited(tick) < UNTIE) {
                if (distance(now) > TOUCH) {
                    if (once(() -> body.goTo(Goal.near(now.cell(), 2, 2), yard.rules().apply(tick))) != null) again();
                } else if (once(() -> body.useEntity(now.uuid(), null)) != null) again();
                return false;
            }
            again();
            then(later -> {
                pickUp(later);
                return waited(later) >= 60 && super.leave(why);
            });
            return true;
        });
        return true;
    }

    private boolean givingUp;

    /** A gate on its way in that is shut: both halves of a double one for an animal that is too wide for one. */
    private Optional<Cell> shutGate(Entity e) {
        Optional<Cell> gate = gate(e);
        if (gate.isEmpty() || shut(gate.get()) || e.width() <= 1) return gate.filter(this::shut);
        return pen.gates().stream().filter(c -> c.distanceSquared(gate.get()) == 1 && shut(c)).findFirst();
    }

    private boolean shut(Cell gate) {
        String state = yard.reach().get().state(gate);
        return state != null && "false".equals(BlockState.property(state, "open"));
    }

    /** The gate goes shut before the lead comes off. */
    private boolean shutIn(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        if (!pen.holds(e.cell())) {
            then(this::comesIn);
            return true;
        }
        Set<Cell> open = open();
        if (!open.isEmpty() && waited(tick) < 40) {
            if (once(() -> body.useBlock(open.iterator().next(), null)) != null) again();
            return false;
        }
        then(this::deeper);
        return true;
    }

    /** On to the far end with it: right behind the gate it would stand in the way out, and be pushed through. */
    private boolean deeper(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        Optional<Cell> gate = gate(e);
        if (gate.isPresent() && waited(tick) < FAR_END) {
            Optional<Cell> end = pen.cells().stream().filter(yard.reach().get()::standable).filter(c -> c.distanceSquared(gate.get()) <= DEEPEST * DEEPEST)
                .max(Comparator.comparingLong((Cell c) -> c.distanceSquared(gate.get())).thenComparing(Comparator.reverseOrder()));
            if (end.isPresent() && once(() -> body.goTo(Goal.standOn(end.get()), yard.rules().apply(tick))) == null) return false;
            if (distance(e) > AT_HEEL) return false;
        }
        if (leads()) then(upTo(this::seen, () -> this::untie));
        else then(treat(this::seen, () -> this::finish));
        return true;
    }

    private boolean untie(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        if (lost(e)) {
            then(treat(this::seen, () -> this::finish));
            return true;
        }
        Action done = once(() -> body.useEntity(e.uuid(), null));
        if (done == null) return false;
        again();
        return waited(tick) > WAIT && leave("lead_stays_on");
    }

    /** The lead is for the next one. */
    private boolean finish(long tick) {
        if (leads()) {
            pickUp(tick);
            if (waited(tick) < 60 && (acting() || waited(tick) < 15 || lies().isPresent())) return false;
        }
        return leave("");
    }

    private Optional<Drop> lies() {
        return yard.drops().near(body.pose().x(), body.pose().y(), body.pose().z(), 8).stream().filter(d -> d.item().equals(Animal.LEAD))
            .min(Comparator.comparing(Drop::uuid));
    }

    private void pickUp(long tick) {
        Optional<Drop> lead = lies();
        if (lead.isEmpty()) return;
        Cell at = new Cell((int) Math.floor(lead.get().x()), (int) Math.floor(lead.get().y() + .1), (int) Math.floor(lead.get().z()));
        if (once(() -> body.goTo(Goal.near(at, 0, 1), yard.rules().apply(tick))) != null) again();
    }

    @Override
    boolean stays() {
        Entity e = seen();
        return e != null && pen.holds(e.cell());
    }

    @Override
    void succeeded() {
        stock.came(want, yard.entities(), animal.cell());
    }
}
