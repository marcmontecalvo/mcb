package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.Vec;

/**
 * The navigator's one door to the facts the planner and motors read. Called once at the start
 * of every tick: the reader it returns is valid for that tick only (it may cache), so nothing
 * keeps it across ticks. Doors the rules keep shut are reported closed; every other openable door reads
 * as an open passage because the motor opens it on the way, and a portal the rules let the walk into as air.
 */
interface Sight {
    RouteGeometry.Reader facts(WalkRules rules);

    /** Whether nothing solid lies between two points, in the world {@link #facts} last read. */
    default boolean sees(Vec from, Vec to) {
        return true;
    }
}
