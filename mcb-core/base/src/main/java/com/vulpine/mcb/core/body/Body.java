package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

/**
 * A bot body: implemented by mcb-body over a live player and by the simulator. One action at
 * a time; starting one while {@link #busy()} returns an already FAILED handle ({@code busy}).
 * Item ids and states are namespaced ({@code minecraft:stone}).
 */
public interface Body {
    enum ContainerOp { PEEK, WITHDRAW, DEPOSIT }

    String id();

    Pose pose();

    Inventory inventory();

    /** An action is RUNNING. */
    boolean busy();

    Action goTo(Goal goal);

    Action breakBlock(Cell c);

    Action placeBlock(Cell c, String state);

    Action useBlock(Cell c, String item);

    /** {@code items} is what to move (empty for PEEK); the settled action's items() is the contents after. */
    Action container(Cell c, ContainerOp op, Map<String, Integer> items);

    /** {@code table} is the crafting station, or null for the 2x2 inventory grid. */
    Action craft(String recipe, int times, Cell table);

    Action equip(String item);

    Action eat();

    /** Stops the running action, which then reads FAILED with reason {@code cancelled}. */
    void cancel();
}
