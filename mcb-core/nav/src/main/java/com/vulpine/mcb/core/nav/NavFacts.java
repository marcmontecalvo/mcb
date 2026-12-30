package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.HandOpened;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.SwitchedDoor;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.DoorSwitches;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.tend.PortalFrame;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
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
    /** A portal cell the walk goes into. */
    private static final Map<String, Object> THROUGH = Map.of("block", "minecraft:air", "state", "minecraft:air", "fluid", "minecraft:empty",
        "replaceable", true, "properties", Map.of(), "collision_boxes", List.of());

    private NavFacts() { }

    /**
     * A reader over a fresh {@code ReachWorld}: it caches what it reads, so make one per tick.
     * StepMotor reads {@code replaceable} to tell ground cover it places straight into from a plant it must punch first.
     */
    public static RouteGeometry.Reader reader(NavTerrain terrain, Set<Cell> keepShut) {
        return reader(new ReachWorld(terrain.world(), terrain.shapes(), terrain.blocks()), keepShut);
    }

    /** The same under a walk's rules: the portals it may step into read as air. */
    public static RouteGeometry.Reader reader(NavTerrain terrain, WalkRules rules) {
        return reader(new ReachWorld(terrain.world(), terrain.shapes(), terrain.blocks()), rules);
    }

    static RouteGeometry.Reader reader(ReachWorld world, WalkRules rules) {
        var cells = reader(world, rules.keepShut());
        if (rules.portals().isEmpty()) return cells;
        FixedCells portals = FixedCells.copyOf(rules.portals());
        return (x, y, z) -> {
            Map<String, Object> facts = cells.cell(x, y, z);
            return facts != null && portals.contains(x, y, z) && PortalFrame.PORTAL.equals(facts.get("block")) ? THROUGH : facts;
        };
    }

    static RouteGeometry.Reader reader(ReachWorld world, Set<Cell> keepShut) {
        return (x, y, z) -> {
            Cell c = new Cell(x, y, z);
            Map<String, Object> facts = world.routeFacts(c);
            if (facts == null) return null;
            if (HandOpened.trapdoor(String.valueOf(facts.get("block"))) && !keepShut.contains(c) && DoorSwitches.overLadder(world, c)) return hatch(world, facts, c);
            return "minecraft:iron_door".equals(facts.get("block")) ? switched(world, facts, c, keepShut) : openable(facts, c, keepShut);
        };
    }

    /** A trapdoor over a ladder is climbed through, an iron one that is shut only from where a switch for it is in reach. */
    private static Map<String, Object> hatch(ReachWorld world, Map<String, Object> facts, Cell c) {
        String state = world.state(c);
        if (!DoorSwitches.iron(state) || !DoorSwitches.hatch(world, c)) return HandOpened.rung(facts);
        List<Cell> switches = DoorSwitches.of(world, c);
        if (switches.isEmpty()) return facts;
        return SwitchedDoor.hatch(facts, (x, y, z) -> y < c.y() ? fromLadder(world, switches, c) : DoorSwitches.openedFrom(world, switches, new Cell(x, y, z)));
    }

    /**
     * Whether a body that comes up the ladder gets at a switch. At the last rung its eyes are in the ceiling, and under a lid
     * at the bottom of its cell it does not get that far: the hands use the switch on the way ({@link IronDoors}).
     */
    private static boolean fromLadder(ReachWorld world, List<Cell> switches, Cell hatch) {
        int last = "bottom".equals(BlockState.property(world.state(hatch), "half")) ? 2 : 1;
        for (int down = 1; down <= last + 1; down++) {
            Cell rung = hatch.offset(0, -down, 0);
            String state = world.state(rung);
            if (state == null || !BlockState.name(state).equals("minecraft:ladder")) return false;
            if (down >= last && DoorSwitches.openedFrom(world, switches, rung)) return true;
        }
        return false;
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
