package com.vulpine.mcb.gametest;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/** The rules of the game that our devices count on, one at a time: when a device fails, these tell whether the game changed. */
public final class RedstoneBasics {
    private static final String LEVER = "minecraft:lever[face=floor,facing=north,powered=false]";

    private static void expect(GameTestHelper game, Yard yard, Cell cell, String property, String wanted) {
        String is = BlockState.property(yard.state(cell), property);
        game.assertTrue(wanted.equals(is), cell.text() + " " + property + " is " + is + ", not " + wanted);
    }

    private static Yard floored(GameTestHelper game) {
        Yard yard = new Yard(game);
        for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) yard.put(new Cell(x, 0, z), "minecraft:smooth_stone");
        return yard;
    }

    @GameTest
    public void aLeverLightsALamp(GameTestHelper game) {
        Yard yard = floored(game);
        Cell lever = new Cell(1, 1, 1), lamp = new Cell(2, 1, 1);
        yard.put(lamp, "minecraft:redstone_lamp[lit=false]");
        yard.put(lever, LEVER);
        game.pullLever(Yard.pos(lever));
        game.runAfterDelay(1, () -> {
            expect(game, yard, lamp, "lit", "true");
            game.succeed();
        });
    }

    @GameTest
    public void aWireLosesOneForEveryBlock(GameTestHelper game) {
        Yard yard = floored(game);
        Cell lever = new Cell(0, 1, 1);
        for (int x = 1; x < 8; x++) yard.put(new Cell(x, 1, 1), "minecraft:redstone_wire");
        yard.put(lever, LEVER);
        game.pullLever(Yard.pos(lever));
        game.runAfterDelay(1, () -> {
            for (int x = 1; x < 8; x++) expect(game, yard, new Cell(x, 1, 1), "power", String.valueOf(16 - x));
            game.succeed();
        });
    }

    @GameTest
    public void aPoweredPistonPushes(GameTestHelper game) {
        Yard yard = floored(game);
        Cell lever = new Cell(1, 1, 1), piston = new Cell(2, 1, 1);
        yard.put(piston, "minecraft:piston[extended=false,facing=east]");
        yard.put(new Cell(3, 1, 1), "minecraft:gold_block");
        yard.put(lever, LEVER);
        game.pullLever(Yard.pos(lever));
        game.runAfterDelay(5, () -> {
            expect(game, yard, piston, "extended", "true");
            game.assertTrue(yard.state(new Cell(4, 1, 1)).equals("minecraft:gold_block"), "the block was not pushed");
            game.succeed();
        });
    }

    @GameTest(maxTicks = 60)
    public void anObserverPulsesOnce(GameTestHelper game) {
        Yard yard = floored(game);
        Cell observer = new Cell(2, 1, 1);
        yard.put(observer, "minecraft:observer[facing=east,powered=false]");
        int[] pulses = {0};
        boolean[] was = {false};
        // scheduled up front: the game walks its list of callbacks while it runs one, and breaks when that adds another
        game.onEachTick(() -> {
            boolean on = "true".equals(BlockState.property(yard.state(observer), "powered"));
            if (on && !was[0]) pulses[0]++;
            was[0] = on;
        });
        game.runAtTickTime(10, () -> pulses[0] = 0);
        game.runAtTickTime(11, () -> yard.put(new Cell(3, 1, 1), "minecraft:gold_block"));
        game.runAtTickTime(40, () -> {
            game.assertTrue(pulses[0] == 1 && !was[0], pulses[0] + " pulses");
            game.succeed();
        });
    }
}
