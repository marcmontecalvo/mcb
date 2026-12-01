package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

final class Explore extends WorkTask {
    private final Cell destination;
    private final WalkRules rules;

    Explore(GatherOps ops, Cell destination, WalkRules rules) {
        super(ops);
        this.destination = destination;
        this.rules = rules;
    }

    @Override void advance(long tick) {
        if (!ops.active()) ops.walk(tick, Goal.near(destination, 4, 4), destination, rules);
        else {
            var result = ops.poll(tick);
            if (result == null) return;
            if (result.ok()) done();
            else fail(result.reason());
        }
    }

    static List<Cell> rings(Cell home, int cap) {
        var result = new ArrayList<Cell>();
        for (int radius = Math.min(16, cap); radius > 0; radius = radius == cap ? 0 : Math.min(radius + 16, cap)) {
            for (int angle = 0; angle < 8; angle++) {
                double radians = angle * Math.PI / 4;
                result.add(home.offset((int) Math.round(radius * Math.cos(radians)), 0,
                    (int) Math.round(radius * Math.sin(radians))));
            }
        }
        return List.copyOf(result);
    }

    static Cell surfaceNear(Cell point, ReachWorld reach) {
        for (int distance = 0; distance <= 24; distance++) {
            Cell above = point.offset(0, distance, 0);
            if (reach.standable(above)) return above;
            Cell below = point.offset(0, -distance, 0);
            if (distance > 0 && reach.standable(below)) return below;
        }
        return point;
    }
}
