package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Makes room in a full bag for the stack a {@link TakeStop} stands on, as a player does: it throws away the stack of what
 * the job has no use for that costs the fewest items to lose, away from the stack it is about to take, until the stack
 * fits. Python's refill put the junk back in a chest before it took a load; a hand-off passes no chest, so it is thrown.
 *
 * <p>What is owed is never thrown, whatever the job calls junk. A body with nothing to throw has no room, and says so.
 */
final class RoomMaker {
    /** A throw that failed this many times in a row (the item was not there, the body could not) ends the stop. */
    static final int FAILED_THROWS = 2;
    /** How far from its feet the junk is thrown, blocks. */
    static final int AWAY = 4;

    private final Spare spare;
    private Action toss;
    private Map<String, Integer> tossing;
    private Cell toward;
    private int failures;

    RoomMaker(Spare spare) {
        this.spare = spare;
    }

    /**
     * One step with the receiver standing at {@code mine}.
     *
     * @param owed the items of the hand-off
     * @return null while it is making room or the stack fits; else why there is no room, which ends the hand-off
     */
    String step(Body receiver, Drop mine, Set<String> owed, long tick) {
        if (toss != null) {
            switch (toss.status()) {
                case RUNNING -> {
                    return null;
                }
                case DONE -> {
                    failures = 0;
                    spare.thrown().away(toward, tossing.keySet(), tick);
                }
                case FAILED -> {
                    String why = toss.reason();
                    toss = null;
                    if (++failures >= FAILED_THROWS) return why;
                }
            }
            toss = null;
        }
        if (receiver.busy() || fits(receiver, mine)) return null;
        Map<String, Integer> out = cheapest(receiver, mine, owed);
        if (out == null) return "no_room";
        toward = awayFrom(receiver, mine);
        tossing = out;
        toss = receiver.drop(out, toward);
        spare.thrown().away(toward, out.keySet(), tick); // told before it lies: nobody may take it for the job's
        return null;
    }

    /** The stack, all of it, goes into what the bag holds: free slots, and what is left of the stacks of its kind. */
    private boolean fits(Body receiver, Drop stack) {
        int size = spare.facts().stackSize(stack.item());
        int held = receiver.inventory().count(stack.item());
        int partial = held % size == 0 ? 0 : size - held % size;
        return stack.count() <= receiver.inventory().freeSlots() * size + partial;
    }

    /** The junk stack that frees a slot for the fewest items: a part-filled one, else a full one. Null when there is none. */
    private Map<String, Integer> cheapest(Body receiver, Drop stack, Set<String> owed) {
        Map<String, Integer> junk = new TreeMap<>(spare.junk().apply(receiver));
        junk.keySet().removeAll(owed);
        junk.remove(stack.item());
        String best = null;
        int fewest = Integer.MAX_VALUE;
        for (var e : junk.entrySet()) {
            int held = Math.min(e.getValue(), receiver.inventory().count(e.getKey()));
            if (held <= 0) continue;
            int size = spare.facts().stackSize(e.getKey());
            int one = held % size == 0 ? size : held % size;
            if (one < fewest) {
                fewest = one;
                best = e.getKey();
            }
        }
        return best == null ? null : Map.of(best, fewest);
    }

    /** A few blocks off, on the far side of the body from the stack, so that neither is in the way of the other. */
    private static Cell awayFrom(Body receiver, Drop stack) {
        var p = receiver.pose();
        double dx = p.x() - stack.x(), dz = p.z() - stack.z();
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) {
            dx = 1;
            dz = 0;
            len = 1;
        }
        Cell feet = p.cell();
        return feet.offset((int) Math.round(dx / len * AWAY), 0, (int) Math.round(dz / len * AWAY));
    }
}
