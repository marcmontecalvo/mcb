package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HumanBuildTest {
    @Test
    void theBoardAcceptsCorrectEditsAndRepairsWrongAndPreviouslyFinishedCells() {
        var world = BuildSimTest.floor();
        // the row and its margin reach x=20, past the hut's floor: a site over nothing is blocked, and rightly
        world.fill(Box.of(new Cell(19, 64, -12), new Cell(24, 64, 18)), "minecraft:stone");
        var cells = new LinkedHashMap<Cell, String>();
        for (int x = 0; x < 20; x++) cells.put(new Cell(x, 65, 0), BuildSimTest.PLANKS);
        Cell already = new Cell(0, 65, 0), correct = new Cell(4, 65, 0), wrong = new Cell(6, 65, 0);
        world.set(already, BuildSimTest.PLANKS);
        SimBuild build = new SimBuild(world, BuildRig.template(cells), BuildOptions.defaults(), List.of(BuildSimTest.CHEST));
        build.add("builder", new Cell(-3, 65, 2), Map.of("minecraft:iron_pickaxe", 1));
        SimHuman human = SimHuman.scripted("helper", new Cell(1, 65, 3));
        human.at(1).place(correct, BuildSimTest.PLANKS).place(wrong, "minecraft:stone");
        human.at(25).breakBlock(already);
        build.sim.addHuman(human);
        build.start();

        build.run(1000);

        assertEquals(JobStatus.DONE, build.job.status(), String.valueOf(build.job.snapshot()));
        cells.forEach((cell, state) -> assertEquals(state, world.state(cell), cell.text()));
        assertEquals(3, human.log().size());
        assertEquals(0, build.job.stats().get("builder").stalls);
        assertEquals(cells.size() - 1, build.job.stats().get("builder").placed);
    }

    @Test
    void anOccupiedDoorwayIsADeclaredWaitAndOpensWhenThePersonLeaves() {
        var world = BuildSimTest.floor();
        Cell door = new Cell(3, 65, 0);
        String state = "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]";
        SimBuild build = new SimBuild(world, BuildRig.template(Map.of(door, state)), BuildOptions.defaults(), List.of());
        SimHuman human = SimHuman.scripted("guest", door);
        human.at(140).moveTo(new Cell(3, 65, -3));
        build.sim.addHuman(human);
        build.add("builder", new Cell(2, 65, 2), Map.of("minecraft:oak_door", 1));
        build.start();

        build.run(1000);

        assertEquals(JobStatus.DONE, build.job.status(), String.valueOf(build.job.snapshot()));
        assertTrue(String.valueOf(build.job.snapshot()).contains("waiting_for_body"));
        assertEquals(0, build.job.stats().get("builder").stalls);
    }
}
