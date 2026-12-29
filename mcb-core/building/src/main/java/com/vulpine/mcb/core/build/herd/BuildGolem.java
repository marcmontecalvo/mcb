package com.vulpine.mcb.core.build.herd;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Livestock;
import com.vulpine.mcb.core.reach.Pen;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Lays a golem's blocks out where it is to live, the pumpkin last: that wakes it. */
final class BuildGolem extends PenWork {
    private final Livestock stock;
    private final List<Map.Entry<Cell, String>> blocks;
    private static final int REFUSED = 6;
    private int next, refused;

    BuildGolem(Yard yard, Body body, Pen pen, Livestock stock, Animal want, Map<Cell, String> layout) {
        super(yard, body, pen, want);
        this.stock = stock;
        this.blocks = new ArrayList<>(layout.entrySet());
    }

    /** The items it takes. */
    static Map<String, Integer> items(Animal want) {
        Map<String, Integer> out = new LinkedHashMap<>();
        want.blocks(want.cell(), 1, 0).values().forEach(state -> out.merge(BlockState.name(state), 1, Integer::sum));
        return out;
    }

    @Override
    Step first() {
        return tick -> {
            Boolean got = fetched(items(want), tick);
            if (got == null) return false;
            if (!got) return leave("missing_item");
            then(this::go);
            return true;
        };
    }

    private boolean go(long tick) {
        Map.Entry<Cell, String> block = blocks.get(next);
        Set<Cell> free = blocks.stream().map(Map.Entry::getKey).collect(Collectors.toSet());
        Action walk = once(() -> body.goTo(new Goal.Reach(block.getKey(), Goal.Purpose.PLACE, block.getValue(), free), yard.rules().apply(tick)));
        if (walk == null) return false;
        if (walk.status() == Action.Status.FAILED) return leave(walk.reason());
        then(this::place);
        return true;
    }

    private boolean place(long tick) {
        Map.Entry<Cell, String> block = blocks.get(next);
        Action done = once(() -> body.placeBlock(block.getKey(), block.getValue()));
        if (done == null) return false;
        boolean last = next == blocks.size() - 1;
        // the last block is gone the moment it stands, and the body may call that a failure
        if (done.status() == Action.Status.FAILED && !last) {
            if (++refused >= REFUSED) return leave(done.reason());
            // somebody walks through there: in a moment it is free again
            then(t -> {
                if (waited(t) < 20) return false;
                then(this::go);
                return true;
            });
            return true;
        }
        if (done.status() == Action.Status.DONE) next++;
        if (last) then(this::wakes);
        else then(this::go);
        return true;
    }

    private boolean wakes(long tick) {
        if (yard.entities().near(blocks.getFirst().getKey(), 4).stream().anyMatch(e -> want.like(e) && !stock.counted(e))) return leave("");
        return waited(tick) >= 20 && leave("golem_does_not_wake");
    }

    @Override
    boolean stays() {
        return true;
    }

    @Override
    void succeeded() {
        stock.came(want, yard.entities(), blocks.getFirst().getKey());
    }
}
