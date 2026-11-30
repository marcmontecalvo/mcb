package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import org.junit.jupiter.api.Test;

class EditCheckTest {
    private final MemoryWorld world = new MemoryWorld();
    private final Cell wall = new Cell(1, 64, 0), floor = new Cell(0, 63, 0), scaffold = new Cell(0, 64, 0);
    private final RoutePlanner.Edit planned = new RoutePlanner.Edit(new Node(0, 64, 0), new Node(1, 64, 0),
        List.of(new int[] {1, 64, 0}), List.of(new int[] {0, 63, 0}, new int[] {0, 64, 0}), "step", List.of(new int[] {0, 64, 0, 1}));

    private static MotorStatus status(List<Cell> placed, List<Cell> broken) {
        return new MotorStatus(MotorStatus.Kind.STEP, "s", MotorStatus.State.EDITS_READY, "", 0, placed, broken);
    }

    private String confirm(List<Cell> placed, List<Cell> broken) {
        return EditCheck.confirm(planned, status(placed, broken), TestFacts.of(world));
    }

    @Test
    void aStepThatDidWhatWasPlannedIsConfirmed() {
        world.set(floor, "minecraft:dirt").set(scaffold, "minecraft:scaffolding");
        assertEquals("", confirm(List.of(floor, scaffold), List.of(wall)));
    }

    @Test
    void aMotorThatEditedACellOutsideThePlanIsAMotorBug() {
        world.set(floor, "minecraft:dirt").set(scaffold, "minecraft:scaffolding");
        assertEquals("edit_beyond_plan", confirm(List.of(floor, scaffold, new Cell(5, 5, 5)), List.of(wall)));
        assertEquals("edit_beyond_plan", confirm(List.of(floor, scaffold), List.of(wall, new Cell(9, 9, 9))));
    }

    @Test
    void aPlacedCellReportedAsBrokenIsAlsoBeyondThePlan() {
        world.set(floor, "minecraft:dirt").set(scaffold, "minecraft:scaffolding");
        assertEquals("edit_beyond_plan", confirm(List.of(floor, scaffold), List.of(floor)));
    }

    @Test
    void aPlannedBreakThatStillHasABlockIsNotConfirmed() {
        world.set(wall, "minecraft:stone").set(floor, "minecraft:dirt").set(scaffold, "minecraft:scaffolding");
        assertEquals("edit_not_confirmed", confirm(List.of(floor, scaffold), List.of(wall)));
    }

    @Test
    void aPlannedPlaceThatIsStillAirIsNotConfirmed() {
        world.set(scaffold, "minecraft:scaffolding");
        assertEquals("edit_not_confirmed", confirm(List.of(floor, scaffold), List.of(wall)));
    }

    @Test
    void aBreakFilledByWaterStillHasNoCollisionAndCounts() {
        world.set(wall, "minecraft:water").set(floor, "minecraft:dirt").set(scaffold, "minecraft:scaffolding");
        assertEquals("", confirm(List.of(floor, scaffold), List.of(wall)));
    }

    @Test
    void anUnloadedCellIsNotConfirmed() {
        world.set(floor, "minecraft:dirt").set(scaffold, "minecraft:scaffolding").unload(wall);
        assertEquals("edit_not_confirmed", confirm(List.of(floor, scaffold), List.of(wall)));
    }

    @Test
    void aMotorThatReportsNothingButDidTheWorkIsStillConfirmedByTheWorld() {
        // The world is the truth: an unreported edit that is in place needs no excuse.
        world.set(floor, "minecraft:dirt").set(scaffold, "minecraft:scaffolding");
        assertEquals("", confirm(List.of(), List.of()));
    }

    @Test
    void scaffoldingCountsAsPlacedEvenThoughItHasNoCollisionBoxes() {
        world.set(floor, "minecraft:dirt").set(scaffold, "minecraft:scaffolding");
        assertEquals("", confirm(List.of(floor, scaffold), List.of(wall)));
        world.set(scaffold, "minecraft:white_carpet");
        assertEquals("", confirm(List.of(floor, scaffold), List.of(wall)));
        world.set(scaffold, "minecraft:short_grass");
        assertEquals("edit_not_confirmed", confirm(List.of(floor, scaffold), List.of(wall)));
    }
}
