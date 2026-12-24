package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

final class Explore extends WorkTask {
    static final int PER_RING = 8;
    /** How deep a stage of the way down goes, and how far round its place it may end: past a lake of lava under the body. */
    private static final int STAGE = 24, SHAFT_RADIUS = 8, SHAFT_HEIGHT = 4;

    private final Cell place;
    private final Cell destination;
    private final WalkRules rules;
    private boolean arrived;
    /** The walk under way goes a stage down; and no stage is tried any more, one having failed. */
    private boolean sinking, straight;
    private boolean onTheWay;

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

    /** It came a stage down towards the place and looks from there, as a player keeps an eye on the walls of his shaft. */
    boolean onTheWay() { return onTheWay; }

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
        if (!ops.active()) {
            var goal = goal(ops.body.pose().cell());
            ops.walk(tick, goal, goal.centre(), rules.withPurpose(WalkPurpose.EXPLORE));
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (sinking) {
            // No way down here: it is for the walk to the place itself to say whether there is one elsewhere.
            sinking = false;
            if (result.ok()) {
                onTheWay = true;
                done();
                return;
            }
            straight = !Action.hindered(result.reason());
            if (straight) return;
        }
        arrived = result.ok();
        if (arrived) done();
        else failUnlessHindered(result.reason());
    }

    /**
     * To a place far below the way is a shaft and then a tunnel, as a player digs (Python's {@code Digger.descend}): down
     * a stage at a time close to where the body is. One search for all of a slant through solid rock runs out of nodes,
     * and what it has by then may lead anywhere.
     */
    private Goal.Near goal(Cell here) {
        sinking = !straight && here.y() - destination.y() > SHAFT_HEIGHT + 4;
        if (!sinking) return Goal.near(destination, 4, 4);
        return Goal.near(new Cell(here.x(), Math.max(destination.y(), here.y() - STAGE), here.z()), SHAFT_RADIUS, SHAFT_HEIGHT);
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
