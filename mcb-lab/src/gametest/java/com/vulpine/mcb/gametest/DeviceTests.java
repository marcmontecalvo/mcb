package com.vulpine.mcb.gametest;

import com.google.gson.Gson;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.redstone.Device;
import com.vulpine.mcb.core.redstone.Devices;
import com.vulpine.mcb.core.redstone.Trial;
import com.vulpine.mcb.core.world.Cell;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * Builds every device the bots know, turned all four ways, and runs its trial: the same one a bot runs on what it built
 * (mcb-core/redstone). A device with no test here fails {@link #everyDeviceHasATest}.
 */
public final class DeviceTests {
    private static final int APART = 16, TICKS = 1_200;

    private static void works(GameTestHelper game, String id) {
        Device device = Devices.get(id);
        Yard yard = new Yard(game);
        List<Trial> trials = new ArrayList<>();
        for (int turn = 0; turn < 4; turn++) {
            Cell origin = new Cell(1 + turn % 2 * APART, 1, 1 + turn / 2 * APART);
            yard.build(Template.parse(new Gson().toJson(device.build()).getBytes(StandardCharsets.UTF_8), origin, 90 * turn, false));
            trials.add(new Trial(device, device.at(origin, 90 * turn, false), yard, yard));
        }
        game.onEachTick(() -> {
            for (Trial trial : trials) {
                if (trial.turn() != null) {
                    game.useBlock(Yard.pos(trial.turn()));
                    trial.used();
                }
                trial.tick();
            }
            for (int turn = 0; turn < 4; turn++) {
                String why = trials.get(turn).why();
                if (why.isEmpty()) continue;
                System.out.println(id + " turned " + 90 * turn + ": " + why + yard.drawn(new Cell(turn % 2 * APART, 1, turn / 2 * APART),
                        new Cell(turn % 2 * APART + APART - 1, 11, turn / 2 * APART + APART - 1)));
                game.fail(id + " turned " + 90 * turn + ": " + why);
            }
            if (trials.stream().allMatch(Trial::works)) game.succeed();
        });
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void repeaterClock(GameTestHelper game) {
        works(game, "repeater_clock");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void buttonDispenser(GameTestHelper game) {
        works(game, "button_dispenser");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void ironDoor(GameTestHelper game) {
        works(game, "iron_door");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void pistonDoor(GameTestHelper game) {
        works(game, "piston_door");
    }

    @GameTest
    public void everyDeviceHasATest(GameTestHelper game) {
        for (String id : Devices.ids()) {
            StringBuilder name = new StringBuilder();
            for (String word : id.split("_")) name.append(name.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1));
            try {
                DeviceTests.class.getMethod(name.toString(), GameTestHelper.class);
            } catch (NoSuchMethodException e) {
                game.fail("no test of " + id);
            }
        }
        game.succeed();
    }
}
