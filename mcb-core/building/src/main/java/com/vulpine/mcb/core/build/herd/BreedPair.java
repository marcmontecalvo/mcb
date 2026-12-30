package com.vulpine.mcb.core.build.herd;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Livestock;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Feeds two animals that stand in a pen, and waits for their young: it counts like one that was brought. */
final class BreedPair extends PenWork {
    /** They look for each other for thirty seconds. */
    private static final int WAIT = 600;

    private final Livestock stock;
    private final List<Entity> pair;
    private final String food;
    private final Map<String, Integer> take = new LinkedHashMap<>();
    private int fed, missed;
    private Entity young;

    BreedPair(Yard yard, Body body, Pen pen, Livestock stock, Animal want, List<Entity> pair, String food, int treat) {
        super(yard, body, pen, want);
        this.stock = stock;
        this.pair = new ArrayList<>(pair);
        this.food = food;
        take.put(food, 2);
        if (treat > 0) take.put(want.item(), treat);
    }

    List<String> uuids() {
        return pair.stream().map(Entity::uuid).toList();
    }

    @Override
    Step first() {
        return tick -> {
            Boolean got = fetched(take, tick);
            if (got == null) return false;
            if (!got) return leave("missing_item");
            then(later -> {
                if (!foodAway()) return false;
                then(this::goIn);
                return true;
            });
            return true;
        };
    }

    /** Well inside first, and the gate shut: one that stands in the gateway is not fed there, or its young one is born outside. */
    private boolean goIn(long tick) {
        List<Cell> stands = pen.cells().stream().filter(yard.reach().get()::standable).toList();
        List<Cell> deep = stands.stream().filter(c -> pen.gates().stream().noneMatch(g -> g.distanceSquared(c) < 4)).toList();
        if (stands.isEmpty()) return leave("no_room");
        Action walk = once(() -> body.goTo(Goal.standOn(new TreeSet<>(deep.isEmpty() ? stands : deep)), yard.rules().apply(tick)));
        if (walk == null) return false;
        if (walk.status() == Action.Status.FAILED) return leave(walk.reason());
        then(this::shutBehind);
        return true;
    }

    private boolean shutBehind(long tick) {
        Set<Cell> open = open();
        if (!open.isEmpty() && waited(tick) < 40) {
            if (once(() -> body.useBlock(open.iterator().next(), null)) != null) again();
            return false;
        }
        then(upTo(this::next, () -> this::feed));
        return true;
    }

    private Entity next() {
        Optional<Entity> now = yard.now(pair.get(fed));
        now.ifPresent(e -> pair.set(fed, e));
        return now.orElse(null);
    }

    private boolean feed(long tick) {
        Action done = once(() -> body.useEntity(pair.get(fed).uuid(), food));
        if (done == null) return false;
        if (done.status() == Action.Status.FAILED) {
            // it walked off meanwhile, or it bred not long ago
            if ("no_effect".equals(done.reason()) || ++missed >= 5) return leave("no_effect".equals(done.reason()) ? "does_not_breed" : done.reason());
            then(upTo(this::next, () -> this::feed));
            return true;
        }
        if (++fed < 2) then(upTo(this::next, () -> this::feed));
        else then(this::young);
        return true;
    }

    private boolean young(long tick) {
        for (Entity e : yard.entities().near(pair.getFirst().cell(), Livestock.PEN)) {
            if (!e.type().equals(want.type()) || !e.has(Entity.BABY) || stock.counted(e) || !pen.holds(e.cell())) continue;
            young = e;
            then(treat(() -> {
                yard.now(young).ifPresent(now -> young = now);
                return young;
            }, () -> t -> leave("")));
            return true;
        }
        return waited(tick) >= WAIT && leave("does_not_breed");
    }

    @Override
    boolean stays() {
        return yard.now(young).filter(e -> pen.holds(e.cell())).isPresent();
    }

    @Override
    void succeeded() {
        stock.came(want, yard.entities(), young.cell());
    }
}
