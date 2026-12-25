package com.vulpine.mcb.gametest;

import com.vulpine.mcb.core.redstone.Device;
import com.vulpine.mcb.core.redstone.Devices;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/** How many ticks the big piston doors take from the click until the whole doorway is shut, or open: 20 to a second. */
public final class DoorSpeed {
    private static final int REST = 60;

    private static void takes(GameTestHelper game, String id, int shut, int open) {
        Device device = Devices.get(id, Map.of());
        Cell origin = new Cell(1, 1, 1);
        Yard yard = new Yard(game);
        yard.build(DeviceTests.drawn(device, origin, 0));
        var at = device.at(origin, 0, false);
        List<Cell> doorway = device.parts().keySet().stream().filter(p -> p.startsWith("door_")).map(at).toList();
        int[] last = {-1}, took = {0, 0};
        boolean[] was = {false};
        game.onEachTick(() -> {
            int tick = (int) game.getTick();
            if (tick % REST == 0 && tick / REST >= 1 && tick / REST <= 2) game.useBlock(Yard.pos(at.apply("switch")));
            // what moves is in nobody's way when it is gone, and shuts nothing until it stands
            boolean closing = tick / REST == 1;
            boolean there = doorway.stream().map(yard::state).allMatch(s -> closing ? !BlockState.isAir(s) && !s.contains("moving_piston") : BlockState.isAir(s));
            if (there && !was[0]) last[0] = tick;
            was[0] = there;
            if (tick % REST == REST - 1 && tick / REST >= 1) {
                if (!there) game.fail(id + (closing ? " does not shut" : " does not open") + yard.drawn(origin, origin.offset(30, 14, 14)));
                took[tick / REST - 1] = last[0] % REST;
            }
            if (tick == 3 * REST) {
                System.out.println("DOOR " + id + " shuts in " + took[0] + " ticks, opens in " + took[1]);
                game.assertTrue(took[0] <= shut && took[1] <= open, id + " shuts in " + took[0] + " ticks and opens in " + took[1] + ", not in " + shut + " and " + open);
                game.succeed();
            }
        });
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 200)
    public void pistonDoor3x3(GameTestHelper game) {
        takes(game, "piston_door_3x3", 6, 4);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 200)
    public void pistonDoor5x5(GameTestHelper game) {
        takes(game, "piston_door_5x5", 11, 10);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 200)
    public void pistonDoor6x6(GameTestHelper game) {
        takes(game, "piston_door_6x6", 13, 14);
    }
}
