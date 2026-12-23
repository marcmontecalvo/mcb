package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

final class Explore extends WorkTask {
    static final int PER_RING = 8;

    private final Cell place;
    private final Cell destination;
    private final WalkRules rules;
    private boolean arrived;

    /** To a place to look from, as near as one can stand to it. */
    Explore(GatherOps ops, Cell place, Cell destination, WalkRules rules) {
        super(ops);
        this.place = place;
        this.destination = destination;
        this.rules = rules;
    }

    Cell place() { return place; }

    /** It came to the place: what it does not see from there is not there to see. */
    boolean arrived() { return arrived; }

    /**
     * Nothing is begun on the way to a place to look from: the walk stops where it is. It looked at nothing, so it is
     * no step done and no place is searched ({@link #arrived} stays false).
     */
    @Override void wrapUp() {
        ops.cancel();
        stopShort();
    }

    /** The last pickaxe for the way broke: the walk ends here, and is asked again once another is made. */
    void pickaxeGone() {
        ops.cancel();
        defer("pickaxe_worn_out");
    }

    @Override void advance(long tick) {
        if (!ops.active()) ops.walk(tick, Goal.near(destination, 4, 4), destination, rules.withPurpose(WalkPurpose.EXPLORE));
        else {
            var result = ops.poll(tick);
            if (result == null) return;
            arrived = result.ok();
            if (arrived) done();
            else failUnlessHindered(result.reason());
        }
    }

    static List<Cell> rings(Cell home, int cap) { return rings(home, cap, 16); }

    /** Eight places in each of the rings round {@code home}, no more than {@code apart} from one ring to the next, the last at the cap. */
    static List<Cell> rings(Cell home, int cap, int apart) {
        var result = new ArrayList<Cell>();
        for (int radius = Math.min(apart, cap); radius > 0; radius = radius == cap ? 0 : Math.min(radius + apart, cap)) {
            for (int angle = 0; angle < PER_RING; angle++) {
                double radians = angle * 2 * Math.PI / PER_RING;
                result.add(home.offset((int) Math.round(radius * Math.cos(radians)), 0,
                    (int) Math.round(radius * Math.sin(radians))));
            }
        }
        return List.copyOf(result);
    }
}
