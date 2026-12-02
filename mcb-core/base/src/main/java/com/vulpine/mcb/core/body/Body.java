package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

/**
 * A bot body: implemented by mcb-body over a live player and by the simulator. One action at
 * a time; starting one while {@link #busy()} returns an already FAILED handle ({@code busy}).
 * Item ids and states are namespaced ({@code minecraft:stone}).
 *
 * <p>A shorter form of an action leaves a choice to the body; it never means something else.
 */
public interface Body {
    enum ContainerOp { PEEK, WITHDRAW, DEPOSIT }

    String id();

    Pose pose();

    Inventory inventory();

    /** Health and hunger now. */
    Vitals vitals();

    /** An action is RUNNING. */
    boolean busy();

    /** Walks with every ability on, keeping to {@code rules}. */
    Action goTo(Goal goal, WalkRules rules);

    default Action goTo(Goal goal) {
        return goTo(goal, WalkRules.OPEN);
    }

    /**
     * Sends the running walk to another place without ending it: what it learned of the way, a block half broken and the
     * stuck clock all carry over. It takes effect at the next point the body can turn (after a jump or an edit). False,
     * and nothing changes, unless the body walks to a {@link Goal.Near}.
     */
    default boolean redirect(Goal.Near goal) {
        return false;
    }

    /** As a {@link #breakBlock} tool: dig with an empty hand, whatever the body carries, so that no tool wears. */
    String BARE_HAND = "hand";

    /**
     * Breaks with {@code tool} (an item id the body carries, or {@link #BARE_HAND}), or with the best tool it carries
     * when null.
     */
    Action breakBlock(Cell c, String tool);

    default Action breakBlock(Cell c) {
        return breakBlock(c, null);
    }

    Action placeBlock(Cell c, String state);

    Action useBlock(Cell c, String item);

    /** {@code items} is what to move (empty for PEEK); the settled action's items() is the contents after. */
    Action container(Cell c, ContainerOp op, Map<String, Integer> items);

    /** One visit to a furnace-like block; the settled action's furnace() is what it holds after. */
    Action furnace(Cell c, FurnaceOrder order);

    /** {@code table} is the crafting station, or null for the 2x2 inventory grid. */
    Action craft(String recipe, int times, Cell table);

    Action equip(String item);

    /** Fights until the order's end; the settled action's fight() is how it went. */
    Action fight(FightOrder order);

    /** Uses an entity in reach (shears on a sheep, a bucket on a cow) with {@code item}, or with an empty hand when null. */
    Action useEntity(String entity, String item);

    /** Throws these items out of the inventory toward a cell; fails without throwing any when one is missing. */
    Action drop(Map<String, Integer> items, Cell toward);

    /** Eats one {@code item}, or the food the body judges best when null. */
    Action eat(String item);

    default Action eat() {
        return eat(null);
    }

    /** Stops the running action, which then reads FAILED with reason {@code cancelled}. */
    void cancel();
}
