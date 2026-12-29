package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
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
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * The body as a route sees it (D8): reads pass through; while a stop holds the body, an action the route starts fails
 * {@value BodyAgenda#BODY_ON_STOP} at once and is reported, and a cancel (or redirect) from the route does nothing, so a
 * route that has not noticed it was yielded can neither fight the stop for the body nor kill what it does.
 */
final class GuardedBody implements Body {
    private final Supplier<Body> plain;
    private final Supplier<StopTicket> holder;
    private final BiConsumer<StopTicket, String> conflict;

    GuardedBody(Supplier<Body> plain, Supplier<StopTicket> holder, BiConsumer<StopTicket, String> conflict) {
        this.plain = Objects.requireNonNull(plain);
        this.holder = Objects.requireNonNull(holder);
        this.conflict = Objects.requireNonNull(conflict);
    }

    /** The action is refused when a stop holds the body: the failed handle, else null. */
    private Action refused(String action) {
        StopTicket stop = holder.get();
        if (stop == null) return null;
        conflict.accept(stop, action);
        return ActionHandle.failed(BodyAgenda.BODY_ON_STOP, action + " while " + stop.request().kind() + " has the body");
    }

    @Override public String id() { return plain.get().id(); }
    @Override public Pose pose() { return plain.get().pose(); }
    @Override public boolean inWater() { return plain.get().inWater(); }
    @Override public boolean wet() { return plain.get().wet(); }
    @Override public boolean aloft() { return plain.get().aloft(); }
    @Override public boolean winged() { return plain.get().winged(); }
    @Override public boolean creative() { return plain.get().creative(); }
    @Override public int fallProtection() { return plain.get().fallProtection(); }
    @Override public com.vulpine.mcb.core.world.Armor armor() { return plain.get().armor(); }
    @Override public boolean footedToBreak() { return plain.get().footedToBreak(); }
    @Override public Inventory inventory() { return plain.get().inventory(); }
    @Override public Vitals vitals() { return plain.get().vitals(); }
    @Override public boolean busy() { return plain.get().busy(); }
    @Override public boolean handsFree() { return plain.get().handsFree(); }

    @Override
    public Action goTo(Goal goal, WalkRules rules) {
        Action no = refused("goTo");
        return no != null ? no : plain.get().goTo(goal, rules);
    }

    @Override
    public boolean redirect(Goal.Near goal) {
        return holder.get() == null && plain.get().redirect(goal);
    }

    @Override
    public Action breakBlock(Cell c, String tool) {
        Action no = refused("breakBlock");
        return no != null ? no : plain.get().breakBlock(c, tool);
    }

    @Override
    public Action placeBlock(Cell c, String state) {
        Action no = refused("placeBlock");
        return no != null ? no : plain.get().placeBlock(c, state);
    }

    @Override
    public Action placeBlock(Cell c, String state, String item) {
        Action no = refused("placeBlock");
        return no != null ? no : plain.get().placeBlock(c, state, item);
    }

    @Override
    public Action useBlock(Cell c, String item) {
        Action no = refused("useBlock");
        return no != null ? no : plain.get().useBlock(c, item);
    }

    @Override
    public Action container(Cell c, ContainerOp op, Map<String, Integer> items) {
        Action no = refused("container");
        return no != null ? no : plain.get().container(c, op, items);
    }

    @Override
    public Action fill(Cell c, List<SlotItem> slots) {
        Action no = refused("fill");
        return no != null ? no : plain.get().fill(c, slots);
    }

    @Override
    public Action write(Cell c, boolean front, SignText text) {
        Action no = refused("write");
        return no != null ? no : plain.get().write(c, front, text);
    }

    @Override
    public Action furnish(Fixture want) {
        Action no = refused("furnish");
        return no != null ? no : plain.get().furnish(want);
    }

    @Override
    public Action hatch(Animal want, Cell spot) {
        Action no = refused("hatch");
        return no != null ? no : plain.get().hatch(want, spot);
    }

    @Override
    public Action furnace(Cell c, FurnaceOrder order) {
        Action no = refused("furnace");
        return no != null ? no : plain.get().furnace(c, order);
    }

    @Override
    public Action craft(String recipe, int times, Cell table) {
        Action no = refused("craft");
        return no != null ? no : plain.get().craft(recipe, times, table);
    }

    @Override
    public Action craft(String recipe, int times, Cell table, Map<String, Integer> uses) {
        Action no = refused("craft");
        return no != null ? no : plain.get().craft(recipe, times, table, uses);
    }

    @Override
    public Action equip(String item) {
        Action no = refused("equip");
        return no != null ? no : plain.get().equip(item);
    }

    @Override
    public Action fight(FightOrder order) {
        Action no = refused("fight");
        return no != null ? no : plain.get().fight(order);
    }

    @Override
    public Action useEntity(String entity, String item) {
        Action no = refused("useEntity");
        return no != null ? no : plain.get().useEntity(entity, item);
    }

    @Override
    public Action drop(Map<String, Integer> items, Cell toward) {
        Action no = refused("drop");
        return no != null ? no : plain.get().drop(items, toward);
    }

    @Override
    public Action eat(String item) {
        Action no = refused("eat");
        return no != null ? no : plain.get().eat(item);
    }

    @Override
    public Action drink(String potion) {
        Action no = refused("drink");
        return no != null ? no : plain.get().drink(potion);
    }

    @Override
    public Action throwPotion(String potion, String item, ThrowAt target) {
        Action no = refused("throwPotion");
        return no != null ? no : plain.get().throwPotion(potion, item, target);
    }

    @Override
    public Action pearlClose(double x, double z) {
        Action no = refused("pearlClose");
        return no != null ? no : plain.get().pearlClose(x, z);
    }

    @Override
    public Action escape(EscapeOrder order) {
        Action no = refused("escape");
        return no != null ? no : plain.get().escape(order);
    }

    @Override
    public Action sleep(Cell head) {
        Action no = refused("sleep");
        return no != null ? no : plain.get().sleep(head);
    }

    @Override
    public Action wear() {
        Action no = refused("wear");
        return no != null ? no : plain.get().wear();
    }

    @Override
    public void cancel() {
        if (holder.get() == null) plain.get().cancel();
    }

    @Override
    public String toString() { return plain.get().toString(); }
}
