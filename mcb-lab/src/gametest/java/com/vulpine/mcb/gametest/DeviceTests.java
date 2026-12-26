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
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * Builds every device the bots know, turned all four ways and in four places each, and runs its trial: the same one a bot runs on
 * what it built (mcb-core/redstone). The places matter: in which order dust tells its neighbours of a change depends on where it lies. A device with no test here fails {@link #everyDeviceHasATest}.
 */
public final class DeviceTests {
    private static final int YARD = 64, SMALL = 16, TICKS = 1_200;

    private static Cell corner(int i, int apart) {
        return new Cell(i % (YARD / apart) * apart, 0, i / (YARD / apart) * apart);
    }

    private static int turned(int i) {
        return i % 4 * 90;
    }

    /** The ticks in which a plant may grow come far apart in the game; here every piece of a plant has one each tick. */
    private static void grow(GameTestHelper game, Yard yard, Device device, Cell origin, int rotation) {
        for (String part : device.parts().keySet()) {
            if (!part.startsWith("plant")) continue;
            for (int y = 0; y < 3; y++) {
                Cell plant = device.at(origin, rotation, false).apply(part).offset(0, y, 0);
                if (yard.state(plant).contains("sugar_cane") || yard.state(plant).contains("kelp")) game.randomTick(Yard.pos(plant));
            }
        }
    }

    static Template drawn(Device device, Cell origin, int rotation) {
        return Template.parse(new Gson().toJson(device.build()).getBytes(StandardCharsets.UTF_8), origin, rotation, false);
    }

    private static void works(GameTestHelper game, String id) {
        works(game, id, Map.of());
    }

    private static void works(GameTestHelper game, String id, Map<String, String> with) {
        Device device = Devices.get(id, with);
        Yard yard = new Yard(game);
        List<Trial> trials = new ArrayList<>();
        // a big one has room for each way it may be turned, and the biggest for one
        int wide = drawn(device, new Cell(0, 0, 0), 0).blocks().stream().mapToInt(c -> 2 + Math.max(c.x(), c.z())).max().orElse(0);
        int apart = wide <= SMALL ? SMALL : wide <= YARD / 2 ? YARD / 2 : YARD;
        for (int i = 0; i < YARD / apart * (YARD / apart); i++) {
            Cell origin = corner(i, apart).offset(1, 1, 1);
            yard.build(drawn(device, origin, turned(i)));
            trials.add(new Trial(device, device.at(origin, turned(i), false), yard, yard));
        }
        game.onEachTick(() -> {
            for (int i = 0; i < trials.size(); i++) if (trials.get(i).slow()) grow(game, yard, device, corner(i, apart).offset(1, 1, 1), turned(i));
            for (Trial trial : trials) {
                Trial.Turn turn = trial.turn();
                if (turn != null) {
                    if (turn.act() == Trial.Act.USE) game.useBlock(Yard.pos(turn.cell()));
                    if (turn.act() == Trial.Act.PUT) yard.fill(turn.cell(), turn.slots());
                    trial.done(turn.act() == Trial.Act.LOOK ? yard.inside(turn.cell()) : Map.of());
                }
                trial.tick();
            }
            for (int i = 0; i < trials.size(); i++) {
                String why = trials.get(i).why();
                if (why.isEmpty()) continue;
                System.out.println(id + " turned " + turned(i) + ": " + why + yard.drawn(corner(i, apart), corner(i, apart).offset(apart - 1, 20, apart - 1)));
                game.fail(id + " turned " + turned(i) + ": " + why);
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

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void itemSorter(GameTestHelper game) {
        works(game, "item_sorter");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void itemSorterForAnotherItem(GameTestHelper game) {
        works(game, "item_sorter", Map.of("item", "minecraft:wheat_seeds"));
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void sortingSystem(GameTestHelper game) {
        works(game, "sorting_system");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void sugarCaneFarm(GameTestHelper game) {
        works(game, "sugar_cane_farm");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void kelpFarm(GameTestHelper game) {
        works(game, "kelp_farm");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void smelter(GameTestHelper game) {
        works(game, "smelter");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void combinationLock(GameTestHelper game) {
        works(game, "combination_lock");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void pushButtonDoor(GameTestHelper game) {
        works(game, "push_button_door");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void itemElevator(GameTestHelper game) {
        works(game, "item_elevator");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void pistonDoor3x3(GameTestHelper game) {
        works(game, "piston_door_3x3");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void pistonDoor5x5(GameTestHelper game) {
        works(game, "piston_door_5x5");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void pistonDoor6x6(GameTestHelper game) {
        works(game, "piston_door_6x6");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void pistonDoor8x8(GameTestHelper game) {
        works(game, "piston_door_8x8");
    }

    @GameTest(structure = "mcb-gametest:yard", maxTicks = TICKS)
    public void floorDoor6x14(GameTestHelper game) {
        works(game, "floor_door_6x14");
    }

    @GameTest(structure = "mcb-gametest:tower", maxTicks = TICKS)
    public void railgun(GameTestHelper game) {
        works(game, "railgun");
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
