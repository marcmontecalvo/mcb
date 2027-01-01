package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Puts up a frame, painting, stand or cart and what belongs in it, one item after the other. */
final class Furnish {
    private Furnish() {}

    static ActionHandle run(SimBody b, Fixture want) {
        SimWorld world = b.sim().world();
        Cell c = want.cell();
        String why = b.reach(want.mount(b.sim().reachWorld().opensToFloor(c)), Goal.Purpose.HANG, want.side());
        if (why != null) return b.refuse(why, "cannot reach where the " + want.type() + " goes at " + c.text());
        Fixture was = world.hung(c).stream().filter(f -> f.type().equals(want.type()) && Objects.equals(f.facing(), want.facing())).findFirst().orElse(null);
        if (was == null) {
            String no = putUp(b, world, want);
            if (no != null) return b.refuse(no, want.type() + " at " + c.text());
        }
        Fixture bare = was != null ? was : want.bare();
        if (was == null && want.variant() != null) bare = new Fixture(want.type(), c, want.facing(), null, 0, b.creative() ? want.variant() : world.picture(), 0, Map.of(), List.of());
        List<String> failures = new ArrayList<>();
        Fixture now = dress(b, want, bare, failures);
        world.hung(was, now);
        ActionHandle action = new ActionHandle();
        String failure = failures.isEmpty() ? null : failures.getFirst();
        if (failure != null) b.sim().metrics().failed(b.id(), failure);
        action.furnished(failure, want.type() + " at " + c.text(), now);
        return action;
    }

    private static String putUp(SimBody b, SimWorld world, Fixture want) {
        if (want.cart() && !BlockState.name(world.state(want.cell())).endsWith("rail")) return SimReasons.NO_EFFECT;
        boolean stand = want.type().equals(Fixture.STAND);
        // on something that reaches the top of its cell it comes to stand in the one above; a trapdoor is opened for it and shut again
        String in = BlockState.name(world.state(want.cell()));
        boolean lid = in.endsWith("_trapdoor") && !in.equals("minecraft:iron_trapdoor");
        if (stand && !lid && !b.sim().reachWorld().opensToFloor(want.cell()) && b.sim().reachWorld().outline(want.cell(), false).stream()
            .anyMatch(o -> o.maxY() >= 1)) return SimReasons.NO_ROOM;
        if (stand && b.sim().bodies().stream().anyMatch(o -> o.feet().equals(want.cell()))) return SimReasons.NO_ROOM;
        return spend(b, want.type(), 1) ? null : SimReasons.MISSING_ITEM;
    }

    private static Fixture dress(SimBody b, Fixture want, Fixture is, List<String> failures) {
        String item = is.item();
        int turns = is.turns();
        if (want.item() != null && (item == null || !ItemKey.serves(item, want.item()))) {
            if (spend(b, want.item(), 1)) {
                if (item != null) b.items().add(item, 1);
                item = want.item();
                turns = 0;
            } else failures.add(SimReasons.MISSING_ITEM);
        }
        if (want.item() != null && failures.isEmpty()) turns = want.turns();
        Map<String, String> worn = new TreeMap<>(is.worn());
        want.worn().forEach((slot, key) -> {
            if (key.equals(worn.get(slot))) return;
            if (spend(b, key, 1)) worn.put(slot, key);
            else failures.add(SimReasons.MISSING_ITEM);
        });
        List<SlotItem> slots = new ArrayList<>(is.slots());
        for (SlotItem s : want.slots()) {
            if (s.in(slots)) continue;
            if (spend(b, s.key(), s.count())) slots.add(s);
            else failures.add(SimReasons.MISSING_ITEM);
        }
        return new Fixture(is.type(), is.cell(), is.facing(), item, turns, is.variant(), is.yaw(), worn, slots);
    }

    /** Uses the items up; a creative body has them anyway. */
    private static boolean spend(SimBody b, String item, int n) {
        return b.creative() || b.items().remove(item, n);
    }
}
