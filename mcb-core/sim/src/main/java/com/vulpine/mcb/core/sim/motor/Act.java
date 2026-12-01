package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.world.Cell;

/**
 * What an edit wants of the body this tick, exactly one of: a failure code, controls to hold (walking into
 * position), or a click.
 */
record Act(String failure, Controls move, Click click) {
    /**
     * Look at {@code aim}; the ray must meet {@code expected} (by {@code face} when given; {@code replace}: or the
     * edited cell itself) with this item in hand. {@code sneak}: while aiming; {@code stack}: on the click only.
     */
    record Click(Vec aim, Cell expected, Face face, boolean replace, boolean sneak, boolean stack, String item) { }

    static Act fail(String code) { return new Act(code, null, null); }

    static Act move(Controls controls) { return new Act("", controls, null); }

    static Act click(Click click) { return new Act("", null, click); }
}
