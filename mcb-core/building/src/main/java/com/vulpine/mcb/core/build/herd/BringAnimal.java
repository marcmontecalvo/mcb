package com.vulpine.mcb.core.build.herd;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Livestock;
import com.vulpine.mcb.core.reach.Pen;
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

/**
 * Brings one animal home as a player does: on a lead, or behind food it likes in the hand. The body waits for one that falls
 * behind, stands in the pen until it is in too, takes the lead off and gives it what the build has on it (a sheep's dye).
 */
final class BringAnimal extends PenWork {
    /** A lead snaps at 12 blocks and pulls from 6; an animal follows food for 10. */
    private static final double BEHIND = 6, CAUGHT_UP = 3.5;
    /** How far past the gate the body stands: it still reaches the gate, and an animal stops two blocks from it. */
    private static final double DEEP = 3.5;
    /** How long it may take to catch up, and how often it may fall behind. */
    private static final int WAIT = 160, STOPS = 40;

    private final Livestock stock;
    private final String tool;
    private final Map<String, Integer> take = new LinkedHashMap<>();
    private Entity animal;
    private int stops, caught, given;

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
        Optional<Cell> inside = inside(e);
        if (inside.isEmpty()) return leave("no_room");
        Action walk = once(() -> body.goTo(Goal.standOn(inside.get()), yard.rules().apply(tick)));
        if (walk == null) return false;
        if (walk.status() == Action.Status.FAILED) return leave(walk.reason());
        then(this::comesIn);
        return true;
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
        return waited(tick) >= WAIT && leave("does_not_follow");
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
        Optional<Cell> gate = gate(e);
        if (gate.isPresent() && shut(gate.get())) {
            if (once(() -> body.useBlock(gate.get(), null)) != null) again();
        }
        return waited(tick) >= WAIT && leave("does_not_come_in");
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
        if (leads()) then(upTo(this::seen, () -> this::untie));
        else then(this::treat);
        return true;
    }

    private boolean untie(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        if (lost(e)) {
            then(this::treat);
            return true;
        }
        Action done = once(() -> body.useEntity(e.uuid(), null));
        if (done == null) return false;
        again();
        return waited(tick) > WAIT && leave("lead_stays_on");
    }

    private boolean treat(long tick) {
        Entity e = seen();
        if (e == null) return leave("animal_gone");
        if (!want.treat(e) || body.inventory().count(want.item()) == 0 || given > 40) {
            then(this::finish);
            return true;
        }
        if (distance(e) > TOUCH) {
            then(upTo(this::seen, () -> this::treat));
            return true;
        }
        if (once(() -> body.useEntity(e.uuid(), want.item())) == null) return false;
        given++;
        again();
        return false;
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
    void succeeded() {
        stock.came(want, yard.entities(), animal.cell());
    }
}
