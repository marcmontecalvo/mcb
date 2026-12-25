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
    private static final int REST = 60, AGAIN = 45;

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
                if (!there) game.fail(id + (closing ? " does not shut" : " does not open") + yard.drawn(origin, origin.offset(40, 20, 40)));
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

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 200)
    public void pistonDoor8x8(GameTestHelper game) {
        takes(game, "piston_door_8x8", 25, 30);
    }

    /** Uses the lever again and again, sooner than a player would: a door that is a tick from jamming does so here. */
    private static void doesNotJam(GameTestHelper game, String id, int rotation) {
        Device device = Devices.get(id, Map.of());
        Cell origin = new Cell(4, 1, 6);
        Yard yard = new Yard(game);
        yard.build(DeviceTests.drawn(device, origin, rotation));
        var at = device.at(origin, rotation, false);
        List<Cell> doorway = device.parts().keySet().stream().filter(p -> p.startsWith("door_")).map(at).toList();
        game.onEachTick(() -> {
            int tick = (int) game.getTick();
            if (tick % AGAIN != 0 || tick == 0) return;
            boolean shut = tick / AGAIN % 2 == 0;
            for (Cell c : doorway) {
                String is = yard.state(c);
                if (BlockState.isAir(is) == shut || is.contains("moving_piston")) game.fail(id + " jams at " + c.text() + " after " + tick + " ticks: " + is);
            }
            if (tick == 20 * AGAIN) game.succeed();
            game.useBlock(Yard.pos(at.apply("switch")));
        });
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 21 * AGAIN)
    public void aDoorOf3DoesNotJam(GameTestHelper game) {
        doesNotJam(game, "piston_door_3x3", 90);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 21 * AGAIN)
    public void aDoorOf5DoesNotJam(GameTestHelper game) {
        doesNotJam(game, "piston_door_5x5", 180);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 21 * AGAIN)
    public void aDoorOf6DoesNotJam(GameTestHelper game) {
        doesNotJam(game, "piston_door_6x6", 270);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 21 * AGAIN)
    public void aDoorOf8DoesNotJam(GameTestHelper game) {
        doesNotJam(game, "piston_door_8x8", 90);
    }
}
