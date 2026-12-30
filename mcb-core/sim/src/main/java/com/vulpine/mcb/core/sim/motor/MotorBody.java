package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.GlideMotor;
import com.vulpine.mcb.body.LeapMotor;
import com.vulpine.mcb.body.TideMotor;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.nav.Condition;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/** The body a set of motors drives: what they read of it, and what they make its hands do. */
public interface MotorBody extends LeapMotor.Hands, GlideMotor.Hands, TideMotor.Hands {
    PlayerPhysics physics();

    /** Degrees, positive looking down. */
    double pitch();

    Condition condition();

    Inventory inventory();

    /** Where the other bodies near this one stand (x, y, z). */
    default List<double[]> others() {
        return List.of();
    }

    /** One tick of digging with this item in hand (null = bare hand); true on the tick the block breaks. */
    boolean dig(Cell cell, String tool);

    /** Puts one carried block of this kind into the cell; false when a body stands in it. */
    boolean put(Cell cell, String item);

    /** Opens or shuts the door or gate in this cell, or uses the button or lever there. */
    void toggle(Cell door);

    /** One hit at the animal with this id, beside whatever the motors do: "" when it landed, else why not. */
    String strike(String id);
}
