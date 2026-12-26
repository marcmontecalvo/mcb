package com.vulpine.mcb.gametest;

import com.vulpine.mcb.core.redstone.Device;
import com.vulpine.mcb.core.redstone.Devices;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/** How many ticks the big piston doors take from the click until the whole doorway is shut, or open: 20 to a second. */
public final class DoorSpeed {
    private static final int REST = 60, AGAIN = 45, QUIET = 30, HASTE = 1_200;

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
            if (tick % REST == 0 && tick / REST >= 1 && tick / REST <= 2) game.useBlock(Yard.pos(at.apply(device.controls().switches().getFirst())));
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

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 200)
    public void floorDoor6x14(GameTestHelper game) {
        takes(game, "floor_door_6x14", 14, 14);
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
            // each switch twice in a row, so that every one follows itself and every other
            List<String> switches = device.controls().switches();
            game.useBlock(Yard.pos(at.apply(switches.get(tick / AGAIN / 2 % switches.size()))));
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

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 21 * AGAIN)
    public void aDoorInTheFloorDoesNotJam(GameTestHelper game) {
        doesNotJam(game, "floor_door_6x14", 90);
    }

    /**
     * Four doors in the floor, turned all four ways, whose buttons are pressed in any order and in any haste, also while the door moves.
     * Whenever one has been left alone for a while, it stands as its memory says.
     */
    private static void inHaste(GameTestHelper game, int seed) {
        Device device = Devices.get("floor_door_6x14", Map.of());
        Random dice = new Random(seed);
        Yard yard = new Yard(game);
        List<String> doorway = device.parts().keySet().stream().filter(p -> p.startsWith("door_")).toList();
        List<Function<String, Cell>> doors = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Cell origin = new Cell(i % 2 * 32 + dice.nextInt(6), 1 + dice.nextInt(8), i / 2 * 32 + dice.nextInt(6));
            yard.build(DeviceTests.drawn(device, origin, i * 90));
            doors.add(device.at(origin, i * 90, false));
        }
        int[] next = {20, 20, 20, 20}, turns = {0, 0, 0, 0}, last = {0, 0, 0, 0};
        boolean[] was = new boolean[4];
        game.onEachTick(() -> {
            int tick = (int) game.getTick();
            for (int i = 0; i < 4; i++) {
                var at = doors.get(i);
                boolean lit = yard.state(at.apply("memory")).contains("lit=true");
                if (lit != was[i]) {
                    turns[i]++;
                    last[i] = tick;
                }
                was[i] = lit;
                if (tick != next[i]) continue;
                if (tick - last[i] >= QUIET) for (String cell : doorway) {
                    String is = yard.state(at.apply(cell));
                    if (BlockState.isAir(is) == lit || is.contains("moving_piston")) {
                        game.fail("seed " + seed + ", turned " + i * 90 + ", at " + game.absolutePos(Yard.pos(at.apply(cell))) + ": " + is + " though " + (lit ? "shut" : "open") + " after " + turns[i] + " turns");
                    }
                }
                game.useBlock(Yard.pos(at.apply(dice.nextBoolean() ? "button_above" : "button_below")));
                next[i] = tick + (dice.nextInt(3) == 0 ? QUIET + 25 : 1 + dice.nextInt(35));
            }
            if (tick == HASTE - 1) {
                for (int i = 0; i < 4; i++) game.assertTrue(turns[i] > 15, "it turned only " + turns[i] + " times");
                game.succeed();
            }
        });
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = HASTE + 20)
    public void aDoorInTheFloorInHaste1(GameTestHelper game) {
        inHaste(game, 1);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = HASTE + 20)
    public void aDoorInTheFloorInHaste2(GameTestHelper game) {
        inHaste(game, 2);
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = HASTE + 20)
    public void aDoorInTheFloorInHaste3(GameTestHelper game) {
        inHaste(game, 3);
    }
}
