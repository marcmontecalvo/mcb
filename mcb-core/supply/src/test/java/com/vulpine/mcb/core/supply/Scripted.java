package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.sim.SimInventory;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * For the tests that need to say exactly how an action ends (a walk that cannot arrive, a
 * deposit that moves part of the stack and then fails like the live body's does): base's
 * {@link ScriptedBody} plus the answers. Walks end DONE after {@link #walkTicks} unless the goal
 * is {@link #unreachable}; container requests are answered by {@link #container}, by default
 * moving exactly what was asked between the rig's chest and the body, with no limits; anything
 * placements end DONE and crafts end DONE with the product in hand; anything else fails {@code unsupported}.
 */
final class Scripted {
    private static final int SLOTS = 36;

    /** Answers one RUNNING container request by settling its handle (and changing the body's items). */
    interface ContainerAnswer {
        void answer(ScriptedBody.Call call, ContainerOp op, Cell chest, Map<String, Integer> asked);
    }

    final ScriptedBody body;
    final Set<Cell> unreachable = new TreeSet<>();
    /** A walk to the chest fails {@link Action#OTHERS_CELLS} naming these owned cells. */
    final Map<Cell, Set<Cell>> behindOthers = new TreeMap<>();
    /** A walk to the chest ends once with this reason (another body in the way, cells taken, ...); the next walk goes through. */
    final Map<Cell, String> hindered = new TreeMap<>();
    int walkTicks = 1;
    /** Each container request is refused with the next of these reasons before any is answered. */
    final java.util.ArrayDeque<String> refusals = new java.util.ArrayDeque<>();
    /** A walk to a reach goal ends beside the target, on a cell the goal does not avoid, as a real body's does. */
    boolean standsAside;
    ContainerAnswer container = this::moveAsked;
    private final Rig rig;
    private final Map<String, Integer> items = new TreeMap<>();
    private final Map<ScriptedBody.Call, Long> madeAt = new IdentityHashMap<>();

    Scripted(Rig rig, String id) {
        this.rig = rig;
        this.body = new ScriptedBody(id);
        publish();
    }

    int count(String item) {
        return items.getOrDefault(item, 0);
    }

    /** The body now carries {@code n} more; it reports the free slots the stacks leave. */
    Scripted give(String item, int n) {
        items.merge(item, n, Integer::sum);
        items.values().removeIf(v -> v <= 0);
        publish();
        return this;
    }

    /** Replaces what the body reports it carries, with a free-slot count of the test's choosing. */
    Scripted reporting(Map<String, Integer> carried, int freeSlots) {
        items.clear();
        items.putAll(carried);
        body.inventory(new Inventory(items, freeSlots));
        return this;
    }

    private void publish() {
        body.inventory(new Inventory(items, Math.max(0, SLOTS - rig.facts.slots(items))));
    }

    /** Settles what is due this tick; call once per tick after the tasks ticked. */
    void step(long tick) {
        for (ScriptedBody.Call c : List.copyOf(body.calls())) {
            if (c.handle().status() != Action.Status.RUNNING) continue;
            long since = madeAt.computeIfAbsent(c, k -> tick);
            switch (c.op()) {
                case "goTo" -> {
                    Cell target = Rig.target((Goal) c.args().getFirst());
                    if (behindOthers.containsKey(target)) {
                        c.handle().failOthers(behindOthers.get(target), "owned");
                    } else if (unreachable.contains(target)) {
                        c.handle().fail("unreachable", "no path");
                    } else if (hindered.containsKey(target)) {
                        c.handle().fail(hindered.remove(target), "hindered");
                    } else if (tick - since + 1 >= walkTicks) {
                        if (standsAside && c.args().getFirst() instanceof Goal.Reach r) stand(r);
                        c.handle().done("arrived");
                    }
                }
                case "container" -> {
                    if (!refusals.isEmpty()) c.handle().fail(refusals.poll(), "refused");
                    else container.answer(c, (ContainerOp) c.args().get(1), (Cell) c.args().getFirst(), asked(c));
                }
                case "breakBlock" -> {
                    Cell at = (Cell) c.args().getFirst();
                    give(BlockState.name(rig.world.state(at)), 1);
                    rig.world.set(at, "minecraft:air");
                    c.handle().done("");
                }
                case "placeBlock" -> {
                    rig.world.set((Cell) c.args().getFirst(), (String) c.args().get(1));
                    give((String) c.args().get(1), -1);
                    c.handle().done("");
                }
                case "craft" -> {
                    // The vanilla recipes are named by what they make; what they use up is not tracked here.
                    give((String) c.args().getFirst(), (Integer) c.args().get(1));
                    c.handle().done("");
                }
                default -> c.handle().fail("unsupported", c.op());
            }
        }
    }

    /** Stands on the first cell beside the target that the goal does not tell it to avoid. */
    private void stand(Goal.Reach goal) {
        Cell t = goal.target();
        for (Cell s : List.of(t.offset(-1, 0, 0), t.offset(1, 0, 0), t.offset(0, 0, -1), t.offset(0, 0, 1))) {
            if (goal.avoid().contains(s)) continue;
            body.pose(new Pose(s.x() + .5, s.y(), s.z() + .5, 0, 0, true));
            return;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Integer> asked(ScriptedBody.Call c) {
        return (Map<String, Integer>) c.args().get(2);
    }

    void moveAsked(ScriptedBody.Call call, ContainerOp op, Cell chest, Map<String, Integer> asked) {
        SimInventory box = rig.world.container(chest).orElseThrow();
        if (op != ContainerOp.PEEK) {
            asked.forEach((item, n) -> {
                if (op == ContainerOp.WITHDRAW) {
                    box.remove(item, n);
                    give(item, n);
                } else {
                    box.add(item, n);
                    give(item, -n);
                }
            });
        }
        call.handle().done("", box.contents());
    }

    /** Settles a container request as the live body does when the box cannot take it all. */
    void depositPart(ScriptedBody.Call call, Cell chest, String item, int moved, String reason) {
        SimInventory box = rig.world.container(chest).orElseThrow();
        box.add(item, moved);
        give(item, -moved);
        call.handle().fail(reason, "moved " + moved + " of the request");
    }

    Ticker ticker() {
        return new Ticker(t -> rig.now = t, this::step);
    }

    /** "WITHDRAW@10,64,0" per container request, in order. */
    List<String> ops() {
        return calls("container").stream()
            .map(c -> c.args().get(1) + "@" + ((Cell) c.args().getFirst()).text()).toList();
    }

    List<ScriptedBody.Call> calls(String op) {
        return body.calls().stream().filter(c -> c.op().equals(op)).toList();
    }
}
