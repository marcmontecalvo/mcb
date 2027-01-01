package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.Map;

/**
 * Plays a {@link ScriptedBody}'s newest action the way a real body would succeed at it: a place sets
 * the cell (a door's upper half with it, as the game does) and uses one item, a break clears the cell,
 * a walk puts the feet on the goal. Tests settle the cases they want to fail by hand.
 */
public final class Puppet {
    private Puppet() {}

    /** Settles the newest call if it is still running; false when there was nothing to play. */
    public static boolean play(ScriptedBody b, MemoryWorld w) {
        if (b.calls().isEmpty() || b.last().status() != Action.Status.RUNNING) return false;
        ScriptedBody.Call call = b.calls().getLast();
        switch (call.op()) {
            case "placeBlock" -> {
                Cell c = (Cell) call.args().get(0);
                String state = (String) call.args().get(1);
                w.set(c, state);
                if ("lower".equals(BlockState.property(state, "half")) && BlockState.name(state).endsWith("_door")) {
                    w.set(c.offset(0, 1, 0), state.replace("half=lower", "half=upper"));
                }
                take(b, BlockState.name(state));
            }
            case "breakBlock" -> w.set((Cell) call.args().get(0), BlockState.AIR);
            case "goTo" -> {
                Cell to = call.args().get(0) instanceof Goal.Near leg ? leg.centre() : ((Goal.StandOn) call.args().get(0)).cells().first();
                b.pose(new Pose(to.x() + 0.5, to.y(), to.z() + 0.5, 0, 0, true));
            }
            default -> { }
        }
        b.last().done("played");
        return true;
    }

    public static Inventory items(Object... kv) {
        Map<String, Integer> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return new Inventory(m, 36 - m.size());
    }

    public static Pose at(Cell feet) {
        return new Pose(feet.x() + 0.5, feet.y(), feet.z() + 0.5, 0, 0, true);
    }

    private static void take(ScriptedBody b, String item) {
        Map<String, Integer> m = new HashMap<>(b.inventory().counts());
        m.computeIfPresent(item, (k, n) -> n > 1 ? n - 1 : null);
        b.inventory(new Inventory(m, b.inventory().freeSlots()));
    }
}
