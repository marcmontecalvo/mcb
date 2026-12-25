package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.HandOpened;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.SwitchedDoor;
import com.vulpine.mcb.core.reach.DoorSwitches;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The cells a walk reads, for the planner and the motors alike: {@code ReachWorld.routeFacts}
 * over the terrain, with the doors and gates the motor opens on the way reading as open.
 * The motors must read exactly what the planner read, or the planner's route meets a closed
 * door the motor's geometry refuses and every replan ends the same way.
 */
public final class NavFacts {
    private NavFacts() { }

    /**
     * A reader over a fresh {@code ReachWorld}: it caches what it reads, so make one per tick.
     * StepMotor reads {@code replaceable} to tell ground cover it places straight into from a plant it must punch first.
     */
    public static RouteGeometry.Reader reader(NavTerrain terrain, Set<Cell> keepShut) {
        return reader(new ReachWorld(terrain.world(), terrain.shapes(), terrain.blocks()), keepShut);
    }

    static RouteGeometry.Reader reader(ReachWorld world, Set<Cell> keepShut) {
        return (x, y, z) -> {
            Cell c = new Cell(x, y, z);
            Map<String, Object> facts = world.routeFacts(c);
            return facts != null && "minecraft:iron_door".equals(facts.get("block")) ? switched(world, facts, c, keepShut) : openable(facts, c, keepShut);
        };
    }

    /** An iron door reads as open where a switch opens it ({@link IronDoors} uses that on the way), and where it stands open. */
    private static Map<String, Object> switched(ReachWorld world, Map<String, Object> facts, Cell c, Set<Cell> keepShut) {
        String half = BlockState.property(world.state(c), "half");
        if (keepShut.contains(c) || keepShut.contains(c.offset(0, "upper".equals(half) ? -1 : 1, 0))) return facts;
        if (!DoorSwitches.shut(world.state(c))) return SwitchedDoor.opened(facts, (x, y, z) -> true);
        List<Cell> switches = DoorSwitches.of(world, c);
        return switches.isEmpty() ? facts : SwitchedDoor.opened(facts, (x, y, z) -> DoorSwitches.openedFrom(world, switches, new Cell(x, y, z)));
    }

    /** Doors, gates and trapdoors the motor can open read as open passages, except the ones the owner keeps shut. */
    public static Map<String, Object> openable(Map<String, Object> facts, Cell c, Set<Cell> keepShut) {
        return keepShut.contains(c) ? facts : HandOpened.opened(facts);
    }

    /** Wooden doors, fence gates and trapdoors: what a hand opens. Iron needs a switch. */
    public static boolean opensByHand(String block) {
        return HandOpened.opensByHand(block);
    }
}
