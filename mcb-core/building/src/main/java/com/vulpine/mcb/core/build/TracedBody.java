package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.EscapeOrder;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/** A job's view of a body: every walk it starts is handed on, so the job knows the ground its walks dug out. */
final class TracedBody implements Body {
    private final Body inner;
    private final Consumer<Action> walks;

    /** How much of each item a creative body is shown holding: more than any build places. */
    static final int CREATIVE_STACK = 1_000_000;

    private final Set<String> free;
    /** The exact items the job has a place for, counted apart from their ids. */
    private final Set<String> exact;

    TracedBody(Body inner, Consumer<Action> walks) {
        this(inner, walks, Set.of(), Set.of());
    }

    /**
     * {@code free}: the items a creative body places without carrying them (a survival body ignores it).
     * {@code exact}: the {@link com.vulpine.mcb.core.item.ItemKey}s the job places or puts away as they are.
     */
    TracedBody(Body inner, Consumer<Action> walks, Set<String> free, Set<String> exact) {
        this.inner = Objects.requireNonNull(inner);
        this.walks = Objects.requireNonNull(walks);
        this.free = Set.copyOf(free);
        this.exact = Set.copyOf(exact);
    }

    @Override public String id() { return inner.id(); }
    @Override public Pose pose() { return inner.pose(); }
    @Override public boolean inWater() { return inner.inWater(); }
    @Override public boolean aloft() { return inner.aloft(); }
    @Override public boolean winged() { return inner.winged(); }
    @Override public boolean creative() { return inner.creative(); }
    @Override public int fallProtection() { return inner.fallProtection(); }
    @Override
    public Inventory inventory() {
        Inventory real = inner.inventory().keyed(exact);
        if (!inner.creative()) return real;
        // a creative player's block palette: every item the build places, and nothing taking a slot
        Map<String, Integer> counts = new java.util.HashMap<>(real.counts());
        for (String item : free) counts.put(item, CREATIVE_STACK);
        return new Inventory(counts, Math.max(real.freeSlots(), 1), real.uses(), real.stacks(), real.offhand());
    }
    @Override public Vitals vitals() { return inner.vitals(); }
    @Override public boolean busy() { return inner.busy(); }

    @Override
    public Action goTo(Goal goal, WalkRules rules) {
        Action walk = inner.goTo(goal, rules);
        walks.accept(walk);
        return walk;
    }

    @Override public boolean redirect(Goal.Near goal) { return inner.redirect(goal); }
    @Override public Action breakBlock(Cell c, String tool) { return inner.breakBlock(c, tool); }
    @Override public Action placeBlock(Cell c, String state) { return inner.placeBlock(c, state); }
    @Override public Action placeBlock(Cell c, String state, String item) { return inner.placeBlock(c, state, item); }
    @Override public Action useBlock(Cell c, String item) { return inner.useBlock(c, item); }
    @Override public Action container(Cell c, ContainerOp op, Map<String, Integer> items) { return inner.container(c, op, items); }
    @Override public Action fill(Cell c, List<SlotItem> slots) { return inner.fill(c, slots); }
    @Override public Action hatch(Animal want, Cell spot) { return inner.hatch(want, spot); }
    @Override public Action furnish(Fixture want) { return inner.furnish(want); }
    @Override public Action write(Cell c, boolean front, SignText text) { return inner.write(c, front, text); }
    @Override public Action furnace(Cell c, FurnaceOrder order) { return inner.furnace(c, order); }
    @Override public Action craft(String recipe, int times, Cell table) { return inner.craft(recipe, times, table); }
    @Override public Action craft(String recipe, int times, Cell table, Map<String, Integer> uses) { return inner.craft(recipe, times, table, uses); }
    @Override public Action equip(String item) { return inner.equip(item); }
    @Override public Action fight(FightOrder order) { return inner.fight(order); }
    @Override public Action useEntity(String entity, String item) { return inner.useEntity(entity, item); }
    @Override public Action drop(Map<String, Integer> items, Cell toward) { return inner.drop(items, toward); }
    @Override public Action eat(String item) { return inner.eat(item); }
    @Override public Action drink(String potion) { return inner.drink(potion); }
    @Override public Action throwPotion(String potion, String item, ThrowAt target) { return inner.throwPotion(potion, item, target); }
    @Override public Action escape(EscapeOrder order) { return inner.escape(order); }
    @Override public Action pearlClose(double x, double z) { return inner.pearlClose(x, z); }
    @Override public Action wear() { return inner.wear(); }
    @Override public Action sleep(Cell head) { return inner.sleep(head); }
    @Override public void cancel() { inner.cancel(); }

    @Override
    public String toString() { return inner.toString(); }
}
