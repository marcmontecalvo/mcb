package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;

/**
 * Sows again where ripe crops were cut, as a player does who will want to eat again: nearest first, as far as the seed
 * goes. A spot that cannot be sown is left; it is asked for once.
 */
final class Sow extends WorkTask {
    private static final String FARMLAND = "minecraft:farmland";
    private final WorldView world;
    private final WalkRules rules;
    /** The crop to sow in each cell; a cell leaves when it is tried. */
    private final Map<Cell, String> left;
    private Cell cell;
    private String crop;
    private boolean placing;

    Sow(GatherOps ops, WorldView world, Map<Cell, String> cut, WalkRules rules) {
        super(ops);
        this.world = world;
        this.left = new TreeMap<>(cut);
        this.rules = rules;
    }

    @Override void advance(long tick) {
        if (!ops.active()) {
            next(tick);
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (!placing && result.ok()) {
            placing = true;
            ops.start(tick, "sow", cell, () -> ops.body.placeBlock(cell, sown(crop)));
            return;
        }
        ops.board.release(ClaimKey.cell(cell));
        next(tick);
    }

    private void next(long tick) {
        placing = false;
        var here = ops.body.pose();
        var open = left.keySet().stream().filter(c -> bare(c) && ops.body.inventory().has(seed(left.get(c)), 1))
            .sorted(Comparator.comparingDouble(here::distanceTo)).toList();
        for (Cell c : open) {
            String what = left.remove(c);
            if (!ops.board.take(ClaimKey.cell(c), tick)) continue;
            cell = c;
            crop = what;
            ops.walk(tick, Goal.reachToPlace(c, sown(what)), c, rules.withPurpose(WalkPurpose.GATHER));
            return;
        }
        done();
    }

    private boolean bare(Cell c) {
        String at = world.state(c), under = world.state(c.offset(0, -1, 0));
        return at != null && BlockState.isAir(at) && under != null && BlockState.name(under).equals(FARMLAND);
    }

    private static String sown(String crop) { return crop + "[age=0]"; }

    private static String seed(String crop) { return BlockFacts.vanilla().of(crop).item(); }
}
