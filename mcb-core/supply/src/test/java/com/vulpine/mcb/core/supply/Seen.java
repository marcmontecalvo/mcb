package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * A simulator body that writes down every request (and the tick it was made on) before handing
 * it on unchanged: the simulator does the walking, the reaching and the container rules.
 */
final class Seen implements Body {
    /** One request: the tick it was made on, its name, its arguments in call order, what came back. */
    record Call(long tick, String op, List<Object> args, Action result) {}

    private final SimBody inner;
    private final LongSupplier clock;
    private final List<Call> calls = new ArrayList<>();
    private Consumer<Cell> beforeContainer = c -> {};

    Seen(SimBody inner, LongSupplier clock) {
        this.inner = inner;
        this.clock = clock;
    }

    Seen give(String item, int n) {
        if (inner.items().add(item, n) != n) throw new IllegalArgumentException("no room for " + n + " " + item);
        return this;
    }

    int count(String item) {
        return inner.items().count(item);
    }

    /** Runs just before every container op is admitted (to look at claims at that moment). */
    Seen beforeContainer(Consumer<Cell> hook) {
        beforeContainer = hook;
        return this;
    }

    List<Call> calls() {
        return Collections.unmodifiableList(calls);
    }

    List<Call> calls(String op) {
        return calls.stream().filter(c -> c.op().equals(op)).toList();
    }

    /** "WITHDRAW@10,64,0" per container op, in order. */
    List<String> ops() {
        return calls("container").stream().map(c -> c.args().get(1) + "@" + ((Cell) c.args().get(0)).text()).toList();
    }

    private Action log(String op, Action result, Object... args) {
        calls.add(new Call(clock.getAsLong(), op, Collections.unmodifiableList(Arrays.asList(args)), result));
        return result;
    }

    @Override public String id() { return inner.id(); }
    @Override public Pose pose() { return inner.pose(); }
    @Override public boolean inWater() { return inner.inWater(); }
    @Override public Inventory inventory() { return inner.inventory(); }
    @Override public boolean busy() { return inner.busy(); }
    @Override public void cancel() { inner.cancel(); }

    @Override public Vitals vitals() { return inner.vitals(); }

    @Override public Action goTo(Goal goal, WalkRules rules) { return log("goTo", inner.goTo(goal, rules), goal, rules); }
    @Override public Action breakBlock(Cell c, String tool) { return log("breakBlock", inner.breakBlock(c, tool), c, tool); }
    @Override public Action placeBlock(Cell c, String state) { return log("placeBlock", inner.placeBlock(c, state), c, state); }
    @Override public Action useBlock(Cell c, String item) { return log("useBlock", inner.useBlock(c, item), c, item); }

    @Override
    public Action container(Cell c, ContainerOp op, Map<String, Integer> items) {
        Map<String, Integer> asked = new TreeMap<>(items);
        beforeContainer.accept(c);
        return log("container", inner.container(c, op, items), c, op, asked);
    }

    @Override public Action craft(String recipe, int times, Cell table) { return log("craft", inner.craft(recipe, times, table), recipe, times, table); }
    @Override public Action craft(String recipe, int times, Cell table, Map<String, Integer> uses) { return log("craft", inner.craft(recipe, times, table, uses), recipe, times, table); }
    @Override public Action equip(String item) { return log("equip", inner.equip(item), item); }
    @Override public Action furnace(Cell c, FurnaceOrder order) { return log("furnace", inner.furnace(c, order), c, order); }
    @Override public Action fight(FightOrder order) { return log("fight", inner.fight(order), order); }
    @Override public Action useEntity(String entity, String item) { return log("useEntity", inner.useEntity(entity, item), entity, item); }
    @Override public Action drop(Map<String, Integer> items, Cell toward) { return log("drop", inner.drop(items, toward), items, toward); }
    @Override public Action eat(String item) { return log("eat", inner.eat(item), item); }
    @Override public Action drink(String potion) { return log("drink", inner.drink(potion), potion); }
    @Override public Action throwPotion(String potion, String item, com.vulpine.mcb.core.body.ThrowAt target) { return log("throwPotion", inner.throwPotion(potion, item, target), potion); }
    @Override public Action escape(com.vulpine.mcb.core.body.EscapeOrder order) { return log("escape", inner.escape(order), order); }
    @Override public Action wear() { return log("wear", inner.wear()); }
}
