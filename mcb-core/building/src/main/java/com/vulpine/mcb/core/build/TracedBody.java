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
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** A job's view of a body: every walk it starts is handed on, so the job knows the ground its walks dug out. */
final class TracedBody implements Body {
    private final Body inner;
    private final Consumer<Action> walks;

    TracedBody(Body inner, Consumer<Action> walks) {
        this.inner = Objects.requireNonNull(inner);
        this.walks = Objects.requireNonNull(walks);
    }

    @Override public String id() { return inner.id(); }
    @Override public Pose pose() { return inner.pose(); }
    @Override public boolean inWater() { return inner.inWater(); }
    @Override public boolean winged() { return inner.winged(); }
    @Override public int fallProtection() { return inner.fallProtection(); }
    @Override public Inventory inventory() { return inner.inventory(); }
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
    @Override public Action useBlock(Cell c, String item) { return inner.useBlock(c, item); }
    @Override public Action container(Cell c, ContainerOp op, Map<String, Integer> items) { return inner.container(c, op, items); }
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
    @Override public void cancel() { inner.cancel(); }

    @Override
    public String toString() { return inner.toString(); }
}
