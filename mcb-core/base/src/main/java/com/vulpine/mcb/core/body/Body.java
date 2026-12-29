package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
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

    /** Its box is in water: swimming or wading, where {@link Pose#onGround} comes and goes as it bobs. */
    boolean inWater();

    /** In water or in the rain, which a Riptide throw needs; the water alone where the body cannot tell rain. */
    default boolean wet() {
        return inWater();
    }

    /**
     * A walk has the body in the air, in a leap or a flight, and past breaking off: it lands before it does anything else.
     * Whoever wants to take the body (the guard, an urgent stop) waits for that.
     */
    default boolean aloft() {
        return false;
    }

    /** An elytra is worn or carried: the worn one is in no main inventory slot, so {@link #inventory} cannot say. */
    default boolean winged() {
        return false;
    }

    /**
     * The body is in creative mode and builds as a creative player does: it flies, takes any block from the creative
     * inventory without spending it, and breaks any block at once with bare hands. Placing and breaking still need
     * the real reach and a neighbour face, as in the game.
     */
    default boolean creative() {
        return false;
    }

    /** The worn armor's enchantment points against a fall (Feather Falling 3 a level, Protection 1): worn armor is in no main inventory slot. */
    default int fallProtection() {
        return 0;
    }

    /** What the body wears against a mob's blow; {@link com.vulpine.mcb.core.world.Armor#NONE} when not known. */
    default com.vulpine.mcb.core.world.Armor armor() {
        return com.vulpine.mcb.core.world.Armor.NONE;
    }

    /**
     * Held well enough to break or use from where it is: on ground, or in water. The walk's arrival asks the same, so
     * a walk that ends afloat is never one the work then refuses to start from. Placing still needs ground.
     */
    default boolean footedToBreak() {
        return pose().onGround() || inWater();
    }

    Inventory inventory();

    /** Health and hunger now. */
    Vitals vitals();

    /** An action is RUNNING. */
    boolean busy();

    /**
     * {@link #placeBlock} may be called now. A {@link #creative} body that flies can place blocks on the way, as a player
     * does: it settles at once and the flight goes on.
     */
    default boolean handsFree() {
        return !busy();
    }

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

    /** The same from one exact item (an {@link com.vulpine.mcb.core.item.ItemKey}: a patterned banner); null for the block's own. */
    default Action placeBlock(Cell c, String state, String item) {
        return placeBlock(c, state);
    }

    Action useBlock(Cell c, String item);

    /** {@code items} is what to move (empty for PEEK); the settled action's items() is the contents after, by item key. */
    Action container(Cell c, ContainerOp op, Map<String, Integer> items);

    /**
     * Puts each of these into its own slot of the block, topping up what is there already and taking out what does not
     * belong in one of them. Any block a hand puts items into: a chest, hopper or furnace by its menu, a chiseled
     * bookshelf, lectern or jukebox by a click. With no slots it only looks. The settled action's
     * {@link Action#inside()} is what the block holds after, also when it failed part way.
     */
    default Action fill(Cell c, List<SlotItem> slots) {
        return ActionHandle.failed("not_supported", "this body fills no slots");
    }

    /**
     * Makes one side of the sign say what {@code text} has for it, words, dye and glow, and waxes the sign when
     * {@code text} wants that and has no more to change. The body stands on that side. With a null text it only
     * looks. The settled action's {@link Action#sign()} is what the sign says after, also when it failed part way.
     */
    default Action write(Cell c, boolean front, SignText text) {
        return ActionHandle.failed("not_supported", "this body writes no signs");
    }

    /**
     * Puts up an item frame, a painting, an armor stand or a minecart where {@code want} has it, when it is not there yet,
     * and what belongs in it or on it: a frame's item turned as asked, a stand's armor, a cart's load. The settled action's {@link Action#fixture()} is what is there after, also when it failed part
     * way; which picture a painting shows is the game's choice.
     */
    default Action furnish(Fixture want) {
        return ActionHandle.failed("not_supported", "this body puts up no frames or stands");
    }

    /**
     * Hatches an animal from its spawn egg on the floor of {@code spot}, as a creative player does, and uses
     * {@link Animal#item} on it: a sheep's dye, the bone it is tamed with. Fails {@code no_effect} when none came.
     */
    default Action hatch(Animal want, Cell spot) {
        return ActionHandle.failed("not_supported", "this body hatches no animals");
    }

    /** One visit to a furnace-like block; the settled action's furnace() is what it holds after. */
    Action furnace(Cell c, FurnaceOrder order);

    /** {@code table} is the crafting station, or null for the 2x2 inventory grid. */
    Action craft(String recipe, int times, Cell table);

    /** {@code uses} bounds how many of each item may be spent across the batch (empty: any matching). */
    default Action craft(String recipe, int times, Cell table, Map<String, Integer> uses) {
        return craft(recipe, times, table);
    }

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

    /** Drinks the first potion held of this id (namespaced), or milk for {@code milk}; fails when it has none. */
    Action drink(String potion);

    /** The splash potion item {@link #throwPotion(String, String, ThrowAt)} throws unless told otherwise. */
    String SPLASH_POTION = "minecraft:splash_potion";

    /** Throws a splash or lingering potion ({@code item}) of this potion id at {@code target}; fails when it has none. */
    Action throwPotion(String potion, String item, ThrowAt target);

    default Action throwPotion(String potion, ThrowAt target) {
        return throwPotion(potion, SPLASH_POTION, target);
    }

    /** Runs from every hostile in reach until none is near; fails {@code cornered} with nowhere to go. */
    Action escape(EscapeOrder order);

    /**
     * Throws an ender pearl across the gap to a foe at ({@code x}, {@code z}) and lands near it; fails {@code no_pearl},
     * {@code cooldown}, {@code low_health}, {@code too_close}, {@code too_far} or {@code no_landing} before throwing. A body
     * that cannot pearl refuses {@code not_simulated}.
     */
    default Action pearlClose(double x, double z) {
        return ActionHandle.failed("not_simulated", "this body cannot throw a pearl");
    }

    /**
     * Lies down in the bed whose head is at {@code head}, within reach, and sleeps until the morning or the skipped night; DONE
     * once awake by day. Fails without lying down where the game says no: {@code occupied}, {@code not_safe} (monsters
     * near), {@code too_far}, {@code obstructed}, {@code not_dark}, {@code would_explode} (no beds in this dimension);
     * {@code woken} when something got it up at night. {@link #cancel} gets it up.
     */
    default Action sleep(Cell head) {
        return ActionHandle.failed("not_supported", "this body does not sleep");
    }

    /** Puts on the best armor it carries, into every free slot; done even when there was nothing to put on. */
    Action wear();

    /** Stops the running action, which then reads FAILED with reason {@code cancelled}. */
    void cancel();
}
